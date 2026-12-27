package com.otium.lab.scanner

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.otium.lab.R
import com.otium.lab.library.DocumentStore
import com.otium.lab.scanner.model.PageEditOp
import com.otium.lab.scanner.model.PageEditStack
import com.otium.lab.scanner.model.ScanFilter
import com.otium.lab.scanner.store.ScanDraftStorage
import com.otium.lab.scanner.store.ScanPreferences
import com.otium.lab.scanner.util.BookSplitProcessor
import com.otium.lab.scanner.util.ImageProcessingUtils
import com.otium.lab.scanner.util.ScanPageProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Lean Compose session orchestrator for multi-page scanning.
 * Delegates durable draft persistence to [ScanDraftStorage] and
 * image processing to [ScanPageProcessor].
 */
@Stable
class ScanSessionState(
    private val context: Context,
    private val scope: CoroutineScope,
    private val documentStore: DocumentStore,
    private val draftStorage: ScanDraftStorage = ScanDraftStorage(context),
    private val scanPreferences: ScanPreferences = ScanPreferences(context),
    private val onMessage: ((message: String, isLong: Boolean) -> Unit)? = null
) {
    var capturedImageBytes by mutableStateOf<ByteArray?>(null)
    val accumulatedPageFiles = mutableStateListOf<File>()
    var isExportingPdf by mutableStateOf(false)
        private set
    var isStagingPage by mutableStateOf(false)
        private set
    var isReviewingBatch by mutableStateOf(false)
        private set
    var editingPageIndex by mutableStateOf<Int?>(null)
        private set
    var hasRecoverableDraft by mutableStateOf(false)
        private set
    var recoverableDraftCount by mutableStateOf(0)
        private set

    private var sessionGeneration = 0
    private val rawOriginals = mutableMapOf<String, File>()
    private val editStacks = mutableStateMapOf<String, PageEditStack>()

    fun canUndoPage(index: Int): Boolean {
        val file = accumulatedPageFiles.getOrNull(index) ?: return false
        return editStacks[file.absolutePath]?.canUndo == true
    }

    fun canRedoPage(index: Int): Boolean {
        val file = accumulatedPageFiles.getOrNull(index) ?: return false
        return editStacks[file.absolutePath]?.canRedo == true
    }

    init {
        checkForRecoverableDraft()
    }

    private fun checkForRecoverableDraft() {
        scope.launch(Dispatchers.IO) {
            val snapshot = draftStorage.loadManifest()
            withContext(Dispatchers.Main) {
                if (snapshot != null && accumulatedPageFiles.isEmpty()) {
                    val activePaths = buildSet {
                        snapshot.pages.forEach { add(it.absolutePath) }
                        snapshot.rawOriginals.values.forEach { add(it.absolutePath) }
                    }
                    draftStorage.purgeOrphanFiles(activePaths)
                    hasRecoverableDraft = true
                    recoverableDraftCount = snapshot.pages.size
                } else {
                    if (snapshot == null && accumulatedPageFiles.isEmpty()) {
                        draftStorage.purgeOrphanFiles(emptySet())
                    }
                    hasRecoverableDraft = false
                    recoverableDraftCount = 0
                }
            }
        }
    }

    fun restoreDraft(onRestored: () -> Unit = {}) {
        if (isStagingPage || isExportingPdf) return
        scope.launch {
            val snapshot = withContext(Dispatchers.IO) { draftStorage.loadManifest() }
            if (snapshot != null && snapshot.pages.isNotEmpty()) {
                sessionGeneration++
                accumulatedPageFiles.clear()
                rawOriginals.clear()
                editStacks.clear()
                rawOriginals.putAll(snapshot.rawOriginals)
                editStacks.putAll(snapshot.editStacks)
                accumulatedPageFiles.addAll(snapshot.pages)
                hasRecoverableDraft = false
                recoverableDraftCount = 0
                isReviewingBatch = true
                onRestored()
            } else {
                hasRecoverableDraft = false
                recoverableDraftCount = 0
            }
        }
    }

    fun discardDraft() {
        hasRecoverableDraft = false
        recoverableDraftCount = 0
        scope.launch(Dispatchers.IO) {
            val snapshot = draftStorage.loadManifest()
            if (snapshot != null) {
                draftStorage.clearFiles(snapshot.pages, snapshot.rawOriginals.values)
            } else {
                draftStorage.deleteManifest()
            }
            draftStorage.purgeOrphanFiles(emptySet())
        }
    }

    private fun persistDraftAsync() {
        val pagesSnapshot = accumulatedPageFiles.toList()
        val rawsSnapshot = rawOriginals.toMap()
        val stacksSnapshot = editStacks.toMap()
        scope.launch(Dispatchers.IO) {
            draftStorage.saveManifest(pagesSnapshot, rawsSnapshot, stacksSnapshot)
        }
    }

    private fun emitMessage(message: String, isLong: Boolean = false) {
        onMessage?.invoke(message, isLong)
    }

    fun clearSession() {
        sessionGeneration++
        val snapshot = accumulatedPageFiles.toList()
        val rawSnapshot = rawOriginals.values.toList()
        accumulatedPageFiles.clear()
        rawOriginals.clear()
        editStacks.clear()
        capturedImageBytes = null
        editingPageIndex = null
        isReviewingBatch = false
        hasRecoverableDraft = false
        recoverableDraftCount = 0
        scope.launch(Dispatchers.IO) {
            draftStorage.clearFiles(snapshot, rawSnapshot)
            draftStorage.purgeOrphanFiles(emptySet())
        }
    }

    private fun replacePageFile(index: Int, nextFile: File, updatedStack: PageEditStack? = null) {
        if (index !in accumulatedPageFiles.indices) return
        val oldFile = accumulatedPageFiles[index]
        rawOriginals.remove(oldFile.absolutePath)?.let { raw ->
            rawOriginals[nextFile.absolutePath] = raw
        }
        val oldStack = editStacks.remove(oldFile.absolutePath)
        val stackToKeep = updatedStack ?: oldStack
        if (stackToKeep != null && (stackToKeep.canUndo || stackToKeep.canRedo)) {
            editStacks[nextFile.absolutePath] = stackToKeep
        }
        accumulatedPageFiles[index] = nextFile
        persistDraftAsync()
        scope.launch(Dispatchers.IO) {
            runCatching { oldFile.delete() }
        }
    }

    private fun ensureRawBaseline(pageFile: File): File? {
        val existing = rawOriginals[pageFile.absolutePath]
        if (existing != null && existing.exists()) return existing
        return runCatching {
            val copy = draftStorage.writePageFile(pageFile.readBytes(), "raw")
            copy
        }.getOrNull()
    }

    private fun replayEditOps(rawBytes: ByteArray, ops: List<PageEditOp>): ByteArray {
        var current = rawBytes
        for (op in ops) {
            current = when (op) {
                is PageEditOp.Rotate -> {
                    var bytes = current
                    val steps = (((op.degrees % 360) + 360) % 360) / 90
                    repeat(steps) {
                        bytes = ImageProcessingUtils.rotateJpegBytes90Cw(bytes) ?: bytes
                    }
                    bytes
                }
                is PageEditOp.Deskew -> ImageProcessingUtils.deskewBytes(current)
                is PageEditOp.Filter -> {
                    val filter = ScanFilter.entries.firstOrNull { it.name == op.filterName } ?: ScanFilter.ORIGINAL
                    ScanPageProcessor.processRawPageBytes(current, filter, detectEdges = false)
                }
                else -> current
            }
        }
        return current
    }

    fun addPageAndContinue(bitmap: Bitmap) {
        if (isStagingPage || isExportingPdf) return
        isStagingPage = true
        val generation = sessionGeneration
        val replaceIdx = editingPageIndex
        scope.launch {
            try {
                val tempFile = withContext(Dispatchers.IO) {
                    val jpegBytes = ScanPageProcessor.compressBitmapToJpeg(bitmap)
                    draftStorage.writePageFile(jpegBytes)
                }
                if (generation == sessionGeneration) {
                    if (replaceIdx != null && replaceIdx in accumulatedPageFiles.indices) {
                        replacePageFile(replaceIdx, tempFile)
                        editingPageIndex = null
                        capturedImageBytes = null
                        isReviewingBatch = true
                    } else {
                        accumulatedPageFiles.add(tempFile)
                        capturedImageBytes = null
                        persistDraftAsync()
                    }
                } else {
                    tempFile.delete()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to stage scanned page", t)
                emitMessage(context.getString(R.string.scan_err_stage_page))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun startReEditPage(index: Int) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val currentFile = accumulatedPageFiles[index]
        val sourceFile = rawOriginals[currentFile.absolutePath]?.takeIf { it.exists() } ?: currentFile
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { sourceFile.readBytes() }.getOrNull() }
            if (bytes != null) {
                editingPageIndex = index
                isReviewingBatch = false
                capturedImageBytes = bytes
            } else {
                emitMessage(context.getString(R.string.scan_err_read_edit))
            }
        }
    }

    fun cancelCropOrEdit() {
        if (isStagingPage) return
        capturedImageBytes = null
        if (editingPageIndex != null) {
            editingPageIndex = null
            if (accumulatedPageFiles.isNotEmpty()) isReviewingBatch = true
        }
    }

    fun importGalleryImages(uris: List<Uri>) {
        if (uris.isEmpty() || isStagingPage || isExportingPdf) return
        if (uris.size == 1) {
            scope.launch(Dispatchers.IO) {
                val processed = ImageProcessingUtils.processUriImage(context, uris.first())
                if (processed != null) withContext(Dispatchers.Main) { capturedImageBytes = processed }
            }
            return
        }
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val staged = withContext(Dispatchers.Default) {
                    uris.mapNotNull { uri ->
                        val raw = ImageProcessingUtils.processUriImage(context, uri) ?: return@mapNotNull null
                        val outBytes = ScanPageProcessor.processRawPageBytes(raw, ScanFilter.MAGIC_COLOR)
                        val pFile = draftStorage.writePageFile(outBytes, "page")
                        val rFile = draftStorage.writePageFile(raw, "raw")
                        pFile to rFile
                    }
                }
                if (generation == sessionGeneration && staged.isNotEmpty()) {
                    staged.forEach { (p, r) ->
                        rawOriginals[p.absolutePath] = r
                        accumulatedPageFiles.add(p)
                    }
                    isReviewingBatch = true
                    persistDraftAsync()
                } else {
                    staged.forEach { (p, r) -> p.delete(); r.delete() }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed multi-gallery import", t)
                emitMessage(context.getString(R.string.scan_err_import_images))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun stitchIdCardAndStage(frontBytes: ByteArray, backBytes: ByteArray) {
        if (isStagingPage || isExportingPdf) return
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val stagedFile = withContext(Dispatchers.Default) {
                    val jpeg = ScanPageProcessor.stitchIdCard(frontBytes, backBytes) ?: return@withContext null
                    draftStorage.writePageFile(jpeg, "idcard")
                }
                if (stagedFile != null && generation == sessionGeneration) {
                    accumulatedPageFiles.add(stagedFile)
                    isReviewingBatch = true
                    persistDraftAsync()
                } else {
                    stagedFile?.delete()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to stitch ID card", t)
                emitMessage(context.getString(R.string.scan_err_stitch_id))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun saveWithLastPage(
        bitmap: Bitmap,
        title: String,
        quality: PdfExportQuality = PdfExportQuality.BALANCED,
        pageSize: PdfPageSize = PdfPageSize.A4,
        onExported: (Uri, String) -> Unit
    ) {
        if (isExportingPdf || isStagingPage) return
        isExportingPdf = true
        scope.launch {
            var tempFile: File? = null
            var addedToBatch = false
            try {
                val created = withContext(Dispatchers.IO) {
                    val jpegBytes = ScanPageProcessor.compressBitmapToJpeg(bitmap)
                    draftStorage.writePageFile(jpegBytes)
                }
                tempFile = created
                accumulatedPageFiles.add(created)
                addedToBatch = true
                exportAccumulatedInternal(title, quality, pageSize, onExported)
                capturedImageBytes = null
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to export scanned PDF", t)
                if (addedToBatch && tempFile != null) {
                    accumulatedPageFiles.remove(tempFile)
                }
                val toDelete = tempFile
                if (toDelete != null) {
                    scope.launch(Dispatchers.IO) { runCatching { toDelete.delete() } }
                }
                isExportingPdf = false
                emitMessage(context.getString(R.string.scan_err_create_pdf, t.localizedMessage ?: ""), isLong = true)
            }
        }
    }

    fun quickProcessAndStagePage(rawBytes: ByteArray, defaultFilter: ScanFilter = scanPreferences.defaultFilter) {
        if (isStagingPage || isExportingPdf) return
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val (processedFile, rawFile) = withContext(Dispatchers.Default) {
                    val processedBytes = ScanPageProcessor.processRawPageBytes(rawBytes, defaultFilter)
                    withContext(Dispatchers.IO) {
                        val pFile = draftStorage.writePageFile(processedBytes, "page")
                        val rFile = draftStorage.writePageFile(rawBytes, "raw")
                        pFile to rFile
                    }
                }
                if (generation == sessionGeneration) {
                    rawOriginals[processedFile.absolutePath] = rawFile
                    accumulatedPageFiles.add(processedFile)
                    persistDraftAsync()
                } else {
                    processedFile.delete()
                    rawFile.delete()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to quick-process page", t)
                emitMessage(context.getString(R.string.scan_err_process_page))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun applyFilterToAllPages(filter: ScanFilter) {
        if (accumulatedPageFiles.isEmpty() || isStagingPage || isExportingPdf) return
        val generation = sessionGeneration
        isStagingPage = true
        val snapshot = accumulatedPageFiles.toList()
        scope.launch {
            try {
                val updated = withContext(Dispatchers.Default) {
                    snapshot.map { currentFile ->
                        val rawFile = rawOriginals[currentFile.absolutePath]?.takeIf { it.exists() }
                        val sourceFile = rawFile ?: currentFile
                        val sourceBytes = sourceFile.readBytes()
                        val outBytes = ScanPageProcessor.processRawPageBytes(
                            rawBytes = sourceBytes,
                            filter = filter,
                            detectEdges = rawFile != null
                        )
                        val nextFile = draftStorage.writePageFile(outBytes, "page")
                        Triple(currentFile, nextFile, rawFile)
                    }
                }
                if (generation == sessionGeneration) {
                    accumulatedPageFiles.clear()
                    updated.forEach { (oldFile, newFile, rawFile) ->
                        if (rawFile != null) {
                            rawOriginals.remove(oldFile.absolutePath)
                            rawOriginals[newFile.absolutePath] = rawFile
                        }
                        oldFile.delete()
                        accumulatedPageFiles.add(newFile)
                    }
                    persistDraftAsync()
                } else {
                    updated.forEach { (_, newFile, _) -> newFile.delete() }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to apply filter to batch", t)
                emitMessage(context.getString(R.string.scan_err_apply_filter))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun reviewBatch() {
        if (!isStagingPage && !isExportingPdf && accumulatedPageFiles.isNotEmpty()) {
            isReviewingBatch = true
        }
    }

    fun importProcessedPages(pageUris: List<Uri>, onFailure: () -> Unit) {
        if (pageUris.isEmpty() || isStagingPage || isExportingPdf) return
        isStagingPage = true
        val generation = sessionGeneration
        scope.launch {
            val staged = mutableListOf<File>()
            try {
                withContext(Dispatchers.IO) {
                    val dir = draftStorage.ensureDir()
                    for (uri in pageUris) {
                        val file = File(dir, "page_${java.util.UUID.randomUUID()}.jpg")
                        staged.add(file)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(file).use { output -> input.copyTo(output) }
                        } ?: throw IOException(context.getString(R.string.scan_err_read_page))
                    }
                }
                if (generation == sessionGeneration) {
                    accumulatedPageFiles.addAll(staged)
                    isReviewingBatch = true
                    persistDraftAsync()
                } else {
                    staged.forEach { it.delete() }
                }
            } catch (t: Throwable) {
                withContext(Dispatchers.IO) { staged.forEach { it.delete() } }
                Log.e(TAG, "Failed to import scanned pages", t)
                emitMessage(context.getString(R.string.scan_err_import_pages, t.localizedMessage ?: ""), isLong = true)
                onFailure()
            } finally {
                isStagingPage = false
            }
        }
    }

    fun closeReview() { isReviewingBatch = false }

    fun movePage(from: Int, to: Int) {
        if (from !in accumulatedPageFiles.indices || to !in accumulatedPageFiles.indices) return
        accumulatedPageFiles.add(to, accumulatedPageFiles.removeAt(from))
        persistDraftAsync()
    }

    fun rotatePage(index: Int) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        val generation = sessionGeneration
        val currentStack = editStacks[file.absolutePath] ?: PageEditStack()
        val hasRaw = rawOriginals[file.absolutePath]?.exists() == true
        isStagingPage = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val baselineRaw = if (!hasRaw) ensureRawBaseline(file) else null
                    val raw = file.readBytes()
                    val rotatedBytes = ImageProcessingUtils.rotateJpegBytes90Cw(raw) ?: return@withContext null
                    val nextFile = draftStorage.writePageFile(rotatedBytes)
                    nextFile to baselineRaw
                }
                if (result != null) {
                    val (rotatedFile, baselineRaw) = result
                    if (generation == sessionGeneration && index in accumulatedPageFiles.indices) {
                        if (baselineRaw != null) {
                            rawOriginals[file.absolutePath] = baselineRaw
                        }
                        replacePageFile(index, rotatedFile, currentStack.push(PageEditOp.Rotate(90)))
                    } else {
                        withContext(Dispatchers.IO) {
                            runCatching { rotatedFile.delete() }
                            runCatching { baselineRaw?.delete() }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to rotate page", t)
                emitMessage(context.getString(R.string.scan_err_rotate_page))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun deskewPage(index: Int) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        val generation = sessionGeneration
        val currentStack = editStacks[file.absolutePath] ?: PageEditStack()
        val hasRaw = rawOriginals[file.absolutePath]?.exists() == true
        isStagingPage = true
        scope.launch {
            try {
                val (updatedFile, baselineRaw) = withContext(Dispatchers.Default) {
                    val rawBaseline = if (!hasRaw) withContext(Dispatchers.IO) { ensureRawBaseline(file) } else null
                    val raw = file.readBytes()
                    val processed = ImageProcessingUtils.deskewBytes(raw)
                    val outFile = withContext(Dispatchers.IO) { draftStorage.writePageFile(processed) }
                    outFile to rawBaseline
                }
                if (generation == sessionGeneration && index in accumulatedPageFiles.indices) {
                    if (baselineRaw != null) {
                        rawOriginals[file.absolutePath] = baselineRaw
                    }
                    replacePageFile(index, updatedFile, currentStack.push(PageEditOp.Deskew))
                    emitMessage(context.getString(R.string.scan_msg_deskew_done))
                } else {
                    withContext(Dispatchers.IO) {
                        runCatching { updatedFile.delete() }
                        runCatching { baselineRaw?.delete() }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to deskew page", t)
                emitMessage(context.getString(R.string.scan_err_deskew_failed))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun undoPageEdit(index: Int) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        val stack = editStacks[file.absolutePath] ?: return
        val nextStack = stack.undo() ?: return
        val rawFile = rawOriginals[file.absolutePath]?.takeIf { it.exists() } ?: return
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val rebuiltFile = withContext(Dispatchers.Default) {
                    val rebuiltBytes = replayEditOps(rawFile.readBytes(), nextStack.undoOps)
                    withContext(Dispatchers.IO) { draftStorage.writePageFile(rebuiltBytes, "page") }
                }
                if (generation == sessionGeneration && index in accumulatedPageFiles.indices) {
                    replacePageFile(index, rebuiltFile, nextStack)
                } else {
                    withContext(Dispatchers.IO) { runCatching { rebuiltFile.delete() } }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to undo page edit", t)
                emitMessage(context.getString(R.string.scan_err_process_page))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun redoPageEdit(index: Int) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        val stack = editStacks[file.absolutePath] ?: return
        val nextStack = stack.redo() ?: return
        val rawFile = rawOriginals[file.absolutePath]?.takeIf { it.exists() } ?: return
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val rebuiltFile = withContext(Dispatchers.Default) {
                    val rebuiltBytes = replayEditOps(rawFile.readBytes(), nextStack.undoOps)
                    withContext(Dispatchers.IO) { draftStorage.writePageFile(rebuiltBytes, "page") }
                }
                if (generation == sessionGeneration && index in accumulatedPageFiles.indices) {
                    replacePageFile(index, rebuiltFile, nextStack)
                } else {
                    withContext(Dispatchers.IO) { runCatching { rebuiltFile.delete() } }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to redo page edit", t)
                emitMessage(context.getString(R.string.scan_err_process_page))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun splitBookPage(index: Int, applyDewarp: Boolean = true) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val pair = withContext(Dispatchers.Default) {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2600) sample *= 2
                    val opts = android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val src = android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@withContext null
                    try {
                        val split = BookSplitProcessor.splitBookSpread(src, applyDewarp = applyDewarp)
                        try {
                            val leftBytes = ScanPageProcessor.compressBitmapToJpeg(split.leftPage)
                            val rightBytes = ScanPageProcessor.compressBitmapToJpeg(split.rightPage)
                            withContext(Dispatchers.IO) {
                                val leftFile = draftStorage.writePageFile(leftBytes, "bookL")
                                val rightFile = draftStorage.writePageFile(rightBytes, "bookR")
                                leftFile to rightFile
                            }
                        } finally {
                            split.leftPage.recycle()
                            split.rightPage.recycle()
                        }
                    } finally {
                        src.recycle()
                    }
                }
                if (pair != null) {
                    val (leftFile, rightFile) = pair
                    if (generation == sessionGeneration && index in accumulatedPageFiles.indices) {
                        val oldFile = accumulatedPageFiles[index]
                        val oldRaw = rawOriginals.remove(oldFile.absolutePath)
                        editStacks.remove(oldFile.absolutePath)
                        accumulatedPageFiles[index] = leftFile
                        accumulatedPageFiles.add(index + 1, rightFile)
                        persistDraftAsync()
                        withContext(Dispatchers.IO) {
                            runCatching { oldFile.delete() }
                            runCatching { oldRaw?.delete() }
                        }
                        emitMessage("تم تقسيم صفحة الكتاب إلى صفحتين")
                    } else {
                        withContext(Dispatchers.IO) {
                            runCatching { leftFile.delete() }
                            runCatching { rightFile.delete() }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to split book page", t)
                emitMessage("تعذر تقسيم صفحة الكتاب")
            } finally {
                isStagingPage = false
            }
        }
    }

    fun stampSignatureOnPage(
        index: Int,
        signatureBitmap: Bitmap,
        normX: Float = 0.64f,
        normY: Float = 0.80f,
        normW: Float = 0.28f,
        rotationDeg: Float = 0f
    ) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val updatedFile = withContext(Dispatchers.Default) {
                    val bytes = ScanPageProcessor.stampSignature(file.absolutePath, signatureBitmap, normX, normY, normW, rotationDeg)
                        ?: return@withContext null
                    withContext(Dispatchers.IO) { draftStorage.writePageFile(bytes) }
                }
                if (updatedFile != null) {
                    if (generation == sessionGeneration && index in accumulatedPageFiles.indices) {
                        replacePageFile(index, updatedFile)
                        emitMessage(context.getString(R.string.scan_msg_signature_added))
                    } else {
                        withContext(Dispatchers.IO) { runCatching { updatedFile.delete() } }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to stamp signature", t)
                emitMessage(context.getString(R.string.scan_err_signature_failed))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun updatePageWithBitmap(index: Int, bitmap: Bitmap) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val updatedFile = withContext(Dispatchers.Default) {
                    val bytes = ScanPageProcessor.compressBitmapToJpeg(bitmap)
                    withContext(Dispatchers.IO) { draftStorage.writePageFile(bytes) }
                }
                if (generation == sessionGeneration && index in accumulatedPageFiles.indices) {
                    replacePageFile(index, updatedFile)
                } else {
                    withContext(Dispatchers.IO) { runCatching { updatedFile.delete() } }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to update edited page", t)
                emitMessage(context.getString(R.string.scan_err_process_page))
            } finally {
                isStagingPage = false
            }
        }
    }

    fun removePage(index: Int) {
        if (index !in accumulatedPageFiles.indices || isExportingPdf) return
        val file = accumulatedPageFiles.removeAt(index)
        val rawFile = rawOriginals.remove(file.absolutePath)
        scope.launch(Dispatchers.IO) {
            runCatching { file.delete() }
            runCatching { rawFile?.delete() }
        }
        persistDraftAsync()
        if (accumulatedPageFiles.isEmpty()) isReviewingBatch = false
    }

    fun saveBatch(
        title: String,
        quality: PdfExportQuality = PdfExportQuality.BALANCED,
        pageSize: PdfPageSize = PdfPageSize.A4,
        onExported: (Uri, String) -> Unit
    ) {
        if (isExportingPdf || isStagingPage || accumulatedPageFiles.isEmpty()) return
        isExportingPdf = true
        scope.launch {
            try {
                exportAccumulatedInternal(title, quality, pageSize, onExported)
                isReviewingBatch = false
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to export batch PDF", t)
                isExportingPdf = false
                emitMessage(context.getString(R.string.scan_err_export_batch, t.localizedMessage ?: ""), isLong = true)
            }
        }
    }

    private suspend fun exportAccumulatedInternal(
        customTitle: String?,
        quality: PdfExportQuality = PdfExportQuality.BALANCED,
        pageSize: PdfPageSize = PdfPageSize.A4,
        onExported: (Uri, String) -> Unit
    ) {
        val filesSnapshot = accumulatedPageFiles.toList()
        val rawSnapshot = rawOriginals.values.toList()
        val (file, uri) = withContext(Dispatchers.IO) {
            val exported = PdfExporter.exportImageFilesToPdf(
                context = context,
                pageFiles = filesSnapshot,
                customTitle = customTitle,
                quality = quality,
                pageSize = pageSize
            )
            val fileUri = Uri.fromFile(exported)
            documentStore.addOrUpdateDocument(
                uri = fileUri,
                title = exported.nameWithoutExtension,
                isScanned = true,
                total = filesSnapshot.size
            )
            draftStorage.clearFiles(filesSnapshot, rawSnapshot)
            exported to fileUri
        }
        rawOriginals.clear()
        accumulatedPageFiles.clear()
        hasRecoverableDraft = false
        recoverableDraftCount = 0
        isExportingPdf = false
        onExported(uri, file.nameWithoutExtension)
    }

    companion object {
        private const val TAG = "ScanSession"
    }
}
