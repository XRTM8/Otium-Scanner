package com.otium.lab.scanner.store

import android.content.Context
import com.otium.lab.scanner.model.PageEditStack
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Durable on-disk storage for in-progress scan drafts.
 * Lives under [Context.getFilesDir]/scan_draft instead of volatile cacheDir
 * so pages survive Android cache eviction and process death.
 */
class ScanDraftStorage(private val rootDir: File) {

    constructor(context: Context) : this(File(context.filesDir, DRAFT_DIR_NAME))

    data class DraftSnapshot(
        val pages: List<File>,
        val rawOriginals: Map<String, File>,
        val editStacks: Map<String, PageEditStack> = emptyMap()
    )

    private val manifestFile: File
        get() = File(ensureDir(), MANIFEST_NAME)

    fun ensureDir(): File = rootDir.apply {
        if (!exists()) mkdirs()
    }

    fun writePageFile(bytes: ByteArray, prefix: String = "page"): File {
        val file = File(ensureDir(), "${prefix}_${UUID.randomUUID()}.jpg")
        FileOutputStream(file).use { out -> out.write(bytes) }
        return file
    }

    fun saveManifest(
        pages: List<File>,
        rawOriginals: Map<String, File>,
        editStacks: Map<String, PageEditStack> = emptyMap()
    ) {
        if (pages.isEmpty()) {
            deleteManifest()
            return
        }
        val array = JSONArray()
        for (page in pages) {
            if (!page.exists()) continue
            val obj = JSONObject()
                .put(KEY_PAGE, page.name)
            val rawFile = rawOriginals[page.absolutePath]
            if (rawFile != null && rawFile.exists()) {
                obj.put(KEY_RAW, rawFile.name)
            }
            val stack = editStacks[page.absolutePath]
            if (stack != null && (stack.canUndo || stack.canRedo)) {
                obj.put(KEY_EDIT_STACK, stack.toJson())
            }
            array.put(obj)
        }
        if (array.length() == 0) {
            deleteManifest()
            return
        }
        val tmp = File(ensureDir(), "$MANIFEST_NAME.tmp")
        val target = manifestFile
        tmp.writeText(array.toString())
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun loadManifest(): DraftSnapshot? {
        val target = File(rootDir, MANIFEST_NAME)
        if (!target.exists() || !target.isFile) return null
        return runCatching {
            val canonicalRoot = rootDir.canonicalFile
            val array = JSONArray(target.readText())
            val pages = mutableListOf<File>()
            val raws = mutableMapOf<String, File>()
            val stacks = mutableMapOf<String, PageEditStack>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val pageName = obj.optString(KEY_PAGE).takeIf { it.isNotBlank() } ?: continue
                val pageFile = resolveContainedFile(canonicalRoot, pageName) ?: continue
                if (!pageFile.exists() || !pageFile.isFile) continue
                pages.add(pageFile)
                val rawName = obj.optString(KEY_RAW).takeIf { it.isNotBlank() }
                if (rawName != null) {
                    val rawFile = resolveContainedFile(canonicalRoot, rawName)
                    if (rawFile != null && rawFile.exists() && rawFile.isFile) {
                        raws[pageFile.absolutePath] = rawFile
                    }
                }
                obj.optJSONObject(KEY_EDIT_STACK)?.let { stackJson ->
                    val stack = PageEditStack.fromJson(stackJson)
                    if (stack.canUndo || stack.canRedo) {
                        stacks[pageFile.absolutePath] = stack
                    }
                }
            }
            if (pages.isEmpty()) {
                deleteManifest()
                null
            } else {
                DraftSnapshot(pages = pages, rawOriginals = raws, editStacks = stacks)
            }
        }.getOrNull()
    }

    private fun resolveContainedFile(canonicalRoot: File, entryName: String): File? {
        if (entryName.contains('/') || entryName.contains('\\') || entryName.contains("..")) return null
        val candidate = File(canonicalRoot, entryName).canonicalFile
        val rootPrefix = canonicalRoot.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
        return candidate.takeIf { it.path.startsWith(rootPrefix) }
    }

    fun deleteManifest() {
        runCatching {
            val target = File(rootDir, MANIFEST_NAME)
            if (target.exists()) target.delete()
        }
    }

    fun clearFiles(pages: Collection<File>, rawFiles: Collection<File>) {
        pages.forEach { runCatching { it.delete() } }
        rawFiles.forEach { runCatching { it.delete() } }
        deleteManifest()
    }

    fun purgeOrphanFiles(activePaths: Set<String>) {
        if (!rootDir.exists()) return
        rootDir.listFiles()?.forEach { file ->
            if (file.name == MANIFEST_NAME || file.name == "$MANIFEST_NAME.tmp") return@forEach
            if (file.absolutePath !in activePaths) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        const val DRAFT_DIR_NAME = "scan_draft"
        private const val MANIFEST_NAME = "draft.json"
        private const val KEY_PAGE = "page"
        private const val KEY_RAW = "raw"
        private const val KEY_EDIT_STACK = "ops"
    }
}
