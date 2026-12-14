package com.otium.lab.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.*
import com.otium.lab.library.DocumentStore
import com.otium.lab.scanner.model.ScanFilter
import com.otium.lab.scanner.util.DocumentEdgeDetector
import com.otium.lab.scanner.util.ImageProcessingUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

@Stable
class ScanSessionState(
    private val context: Context,
    private val scope: CoroutineScope,
    private val documentStore: DocumentStore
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
    private var sessionGeneration = 0
    private val rawOriginals = mutableMapOf<String, File>()

    fun clearSession() {
        sessionGeneration++
        val snapshot = accumulatedPageFiles.toList()
        val rawSnapshot = rawOriginals.values.toList()
        accumulatedPageFiles.clear()
        rawOriginals.clear()
        capturedImageBytes = null
        editingPageIndex = null
        isReviewingBatch = false
        scope.launch(Dispatchers.IO) {
            snapshot.forEach { runCatching { it.delete() } }
            rawSnapshot.forEach { runCatching { it.delete() } }
        }
    }

    private fun showToast(message: String, duration: Int = Toast.LENGTH_SHORT) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(context, message, duration).show()
        } else {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, message, duration).show()
            }
        }
    }

    private fun compressBitmapToBytes(bitmap: Bitmap): ByteArray {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)
        return stream.toByteArray()
    }

    private fun sessionDir(): File =
        File(context.cacheDir, "scan_session").apply { if (!exists()) mkdirs() }

    private fun processRawPageBytes(rawBytes: ByteArray, filter: ScanFilter, detectEdges: Boolean = true): ByteArray {
        val detection = if (detectEdges) DocumentEdgeDetector.detectBytes(rawBytes) else null
        return if (detection != null) {
            ImageProcessingUtils.warpAndFilter(rawBytes, detection.quad, filter)
        } else {
            ImageProcessingUtils.applyFilter(rawBytes, filter)
        }
    }

    private fun replacePageFile(index: Int, nextFile: File) {
        if (index !in accumulatedPageFiles.indices) return
        val oldFile = accumulatedPageFiles[index]
        rawOriginals.remove(oldFile.absolutePath)?.let { raw ->
            rawOriginals[nextFile.absolutePath] = raw
        }
        oldFile.delete()
        accumulatedPageFiles[index] = nextFile
    }

    fun addPageAndContinue(bitmap: Bitmap) {
        if (isStagingPage || isExportingPdf) return
        isStagingPage = true
        val generation = sessionGeneration
        val replaceIdx = editingPageIndex
        scope.launch {
            try {
                val tempFile = withContext(Dispatchers.IO) {
                    val jpegBytes = compressBitmapToBytes(bitmap)
                    File(sessionDir(), "page_${UUID.randomUUID()}.jpg").also { file ->
                        FileOutputStream(file).use { out -> out.write(jpegBytes) }
                    }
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
                    }
                } else {
                    tempFile.delete()
                }
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to stage scanned page", t)
                showToast("تعذر حفظ الصفحة المؤقتة")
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
                showToast("تعذر قراءة الصفحة للتعديل")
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
                    val tempDir = sessionDir()
                    uris.mapNotNull { uri ->
                        val raw = ImageProcessingUtils.processUriImage(context, uri) ?: return@mapNotNull null
                        val outBytes = processRawPageBytes(raw, ScanFilter.MAGIC_COLOR)
                        val pFile = File(tempDir, "page_${UUID.randomUUID()}.jpg").also { f ->
                            FileOutputStream(f).use { it.write(outBytes) }
                        }
                        val rFile = File(tempDir, "raw_${UUID.randomUUID()}.jpg").also { f ->
                            FileOutputStream(f).use { it.write(raw) }
                        }
                        pFile to rFile
                    }
                }
                if (generation == sessionGeneration && staged.isNotEmpty()) {
                    staged.forEach { (p, r) ->
                        rawOriginals[p.absolutePath] = r
                        accumulatedPageFiles.add(p)
                    }
                    isReviewingBatch = true
                } else {
                    staged.forEach { (p, r) -> p.delete(); r.delete() }
                }
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed multi-gallery import", t)
                showToast("تعذر استيراد الصور")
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
                    fun processSide(raw: ByteArray): Bitmap? {
                        val processed = processRawPageBytes(raw, ScanFilter.MAGIC_COLOR)
                        return BitmapFactory.decodeByteArray(processed, 0, processed.size)
                    }

                    val frontBmp = processSide(frontBytes) ?: return@withContext null
                    val backBmp = processSide(backBytes) ?: run { frontBmp.recycle(); return@withContext null }

                    val pageW = 1654
                    val pageH = 2339
                    val canvasBmp = Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(canvasBmp)
                    canvas.drawColor(Color.WHITE)

                    fun drawCentered(bmp: Bitmap, topY: Int, slotH: Int) {
                        val maxW = (pageW * 0.78f).toInt()
                        val maxH = (slotH * 0.84f).toInt()
                        val scale = minOf(maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height)
                        val dw = (bmp.width * scale).toInt().coerceAtLeast(1)
                        val dh = (bmp.height * scale).toInt().coerceAtLeast(1)
                        val left = (pageW - dw) / 2
                        val top = topY + (slotH - dh) / 2
                        canvas.drawBitmap(bmp, null, Rect(left, top, left + dw, top + dh), null)
                    }

                    drawCentered(frontBmp, 80, 1060)
                    drawCentered(backBmp, 1180, 1060)
                    frontBmp.recycle()
                    backBmp.recycle()

                    val jpeg = compressBitmapToBytes(canvasBmp)
                    canvasBmp.recycle()

                    File(sessionDir(), "idcard_${UUID.randomUUID()}.jpg").also { f ->
                        FileOutputStream(f).use { it.write(jpeg) }
                    }
                }
                if (stagedFile != null && generation == sessionGeneration) {
                    accumulatedPageFiles.add(stagedFile)
                    isReviewingBatch = true
                } else {
                    stagedFile?.delete()
                }
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to stitch ID card", t)
                showToast("تعذر دمج وجهي البطاقة")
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
            try {
                val tempFile = withContext(Dispatchers.IO) {
                    val jpegBytes = compressBitmapToBytes(bitmap)
                    File(sessionDir(), "page_${UUID.randomUUID()}.jpg").also { file ->
                        FileOutputStream(file).use { out -> out.write(jpegBytes) }
                    }
                }
                accumulatedPageFiles.add(tempFile)
                capturedImageBytes = null
                exportAccumulatedInternal(customTitle = title, quality = quality, pageSize = pageSize, onExported = onExported)
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to export scanned PDF", t)
                isExportingPdf = false
                showToast("تعذر إنشاء ملف الـ PDF: ${t.localizedMessage ?: ""}", Toast.LENGTH_LONG)
            }
        }
    }

    fun quickProcessAndStagePage(rawBytes: ByteArray, defaultFilter: ScanFilter = ScanFilter.MAGIC_COLOR) {
        val generation = sessionGeneration
        isStagingPage = true
        scope.launch {
            try {
                val (processedFile, rawFile) = withContext(Dispatchers.Default) {
                    val processedBytes = processRawPageBytes(rawBytes, defaultFilter)
                    withContext(Dispatchers.IO) {
                        val tempDir = sessionDir()
                        val pFile = File(tempDir, "page_${UUID.randomUUID()}.jpg").also { f ->
                            FileOutputStream(f).use { it.write(processedBytes) }
                        }
                        val rFile = File(tempDir, "raw_${UUID.randomUUID()}.jpg").also { f ->
                            FileOutputStream(f).use { it.write(rawBytes) }
                        }
                        pFile to rFile
                    }
                }
                if (generation == sessionGeneration) {
                    rawOriginals[processedFile.absolutePath] = rawFile
                    accumulatedPageFiles.add(processedFile)
                } else {
                    processedFile.delete()
                    rawFile.delete()
                }
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to quick-process page", t)
                showToast("تعذر معالجة الصفحة")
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
                    val tempDir = sessionDir()
                    snapshot.map { currentFile ->
                        val rawFile = rawOriginals[currentFile.absolutePath]?.takeIf { it.exists() }
                        val sourceFile = rawFile ?: currentFile
                        val sourceBytes = sourceFile.readBytes()
                        val outBytes = processRawPageBytes(sourceBytes, filter, detectEdges = rawFile != null)
                        val nextFile = File(tempDir, "page_${UUID.randomUUID()}.jpg")
                        FileOutputStream(nextFile).use { it.write(outBytes) }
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
                } else {
                    updated.forEach { (_, newFile, _) -> newFile.delete() }
                }
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to apply filter to batch", t)
                showToast("تعذر تطبيق الفلتر")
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
                    val tempDir = sessionDir()
                    for (uri in pageUris) {
                        val file = File(tempDir, "page_${UUID.randomUUID()}.jpg")
                        staged.add(file)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(file).use { output -> input.copyTo(output) }
                        } ?: throw IOException("تعذر قراءة إحدى الصفحات")
                    }
                }
                if (generation == sessionGeneration) {
                    accumulatedPageFiles.addAll(staged)
                    isReviewingBatch = true
                } else {
                    staged.forEach { it.delete() }
                }
            } catch (t: Throwable) {
                withContext(Dispatchers.IO) { staged.forEach { it.delete() } }
                Log.e("ScanSession", "Failed to import scanned pages", t)
                showToast("تعذر استيراد الصفحات: ${t.localizedMessage ?: ""}", Toast.LENGTH_LONG)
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
    }

    fun rotatePage(index: Int) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        isStagingPage = true
        scope.launch {
            try {
                val rotatedFile = withContext(Dispatchers.IO) {
                    val raw = file.readBytes()
                    val rotatedBytes = ImageProcessingUtils.rotateJpegBytes90Cw(raw) ?: return@withContext null
                    File(file.parentFile, "page_${UUID.randomUUID()}.jpg").also { nextFile ->
                        FileOutputStream(nextFile).use { it.write(rotatedBytes) }
                    }
                }
                if (rotatedFile != null && index in accumulatedPageFiles.indices) {
                    replacePageFile(index, rotatedFile)
                }
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to rotate page", t)
                showToast("تعذر تدوير الصفحة")
            } finally {
                isStagingPage = false
            }
        }
    }

    fun deskewPage(index: Int) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        isStagingPage = true
        scope.launch {
            try {
                val updatedFile = withContext(Dispatchers.Default) {
                    val raw = file.readBytes()
                    val processed = ImageProcessingUtils.deskewBytes(raw)
                    withContext(Dispatchers.IO) {
                        File(file.parentFile, "page_${UUID.randomUUID()}.jpg").also { nextFile ->
                            FileOutputStream(nextFile).use { it.write(processed) }
                        }
                    }
                }
                if (index in accumulatedPageFiles.indices) {
                    replacePageFile(index, updatedFile)
                }
                showToast("تم تعديل ميلان الصفحة")
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to deskew page", t)
                showToast("تعذر تعديل ميلان الصفحة")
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
        normW: Float = 0.28f
    ) {
        if (index !in accumulatedPageFiles.indices || isStagingPage || isExportingPdf) return
        val file = accumulatedPageFiles[index]
        isStagingPage = true
        scope.launch {
            try {
                val updatedFile = withContext(Dispatchers.Default) {
                    val pageBmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
                    val mutable = pageBmp.copy(Bitmap.Config.ARGB_8888, true)
                    pageBmp.recycle()
                    val canvas = Canvas(mutable)
                    val sigW = (mutable.width * normW.coerceIn(0.10f, 0.70f)).toInt().coerceAtLeast(60)
                    val sigH = (sigW * (signatureBitmap.height.toFloat() / signatureBitmap.width.coerceAtLeast(1))).toInt().coerceAtLeast(25)
                    val left = (mutable.width * normX).toInt().coerceIn(0, (mutable.width - sigW).coerceAtLeast(0))
                    val top = (mutable.height * normY).toInt().coerceIn(0, (mutable.height - sigH).coerceAtLeast(0))
                    canvas.drawBitmap(signatureBitmap, null, Rect(left, top, left + sigW, top + sigH), null)
                    val bytes = compressBitmapToBytes(mutable)
                    mutable.recycle()
                    withContext(Dispatchers.IO) {
                        File(file.parentFile, "page_${UUID.randomUUID()}.jpg").also { nextFile ->
                            FileOutputStream(nextFile).use { it.write(bytes) }
                        }
                    }
                }
                if (updatedFile != null && index in accumulatedPageFiles.indices) {
                    replacePageFile(index, updatedFile)
                    showToast("تم إدراج التوقيع")
                }
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to stamp signature", t)
                showToast("تعذر إدراج التوقيع")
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
                exportAccumulatedInternal(customTitle = title, quality = quality, pageSize = pageSize, onExported = onExported)
                isReviewingBatch = false
            } catch (t: Throwable) {
                Log.e("ScanSession", "Failed to export batch PDF", t)
                isExportingPdf = false
                showToast("تعذر تصدير المستند: ${t.localizedMessage ?: ""}", Toast.LENGTH_LONG)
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
        rawOriginals.clear()
        val (file, uri) = withContext(Dispatchers.IO) {
            val exported = PdfExporter.exportImageFilesToPdf(context, filesSnapshot, customTitle = customTitle, quality = quality, pageSize = pageSize)
            val fileUri = Uri.fromFile(exported)
            documentStore.addOrUpdateDocument(
                uri = fileUri,
                title = exported.nameWithoutExtension,
                isScanned = true,
                total = filesSnapshot.size
            )
            filesSnapshot.forEach { runCatching { it.delete() } }
            rawSnapshot.forEach { runCatching { it.delete() } }
            exported to fileUri
        }
        accumulatedPageFiles.clear()
        isExportingPdf = false
        onExported(uri, file.nameWithoutExtension)
    }
}
