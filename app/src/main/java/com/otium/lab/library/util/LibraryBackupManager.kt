package com.otium.lab.library.util

import android.content.Context
import android.net.Uri
import com.otium.lab.library.DocumentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports and restores all locally scanned PDFs and their folder/title metadata as a single ZIP archive.
 * Includes strict Zip-Slip canonical path validation on import.
 */
object LibraryBackupManager {

    private const val METADATA_ENTRY = "metadata.json"
    private const val MAX_METADATA_BYTES = 5 * 1024 * 1024L // 5 MB
    private const val MAX_TOTAL_EXTRACTED_BYTES = 512L * 1024 * 1024 // 512 MB
    private const val MAX_ZIP_ENTRIES = 500

    suspend fun exportBackupZip(
        context: Context,
        documentStore: DocumentStore,
        destUri: Uri
    ): Int = withContext(Dispatchers.IO) {
        val docs = documentStore.getDocuments().filter { it.isScanned && it.uri.scheme == "file" }
        val metaArray = JSONArray()
        var exportedCount = 0

        context.contentResolver.openOutputStream(destUri)?.use { rawOut ->
            ZipOutputStream(rawOut).use { zip ->
                val seenNames = mutableSetOf<String>()
                for (doc in docs) {
                    val file = File(doc.uri.path ?: "")
                    if (!file.exists() || !file.isFile) continue
                    val baseName = file.name
                    val stem = stripPdfExtension(baseName)
                    val ext = if (baseName.endsWith(".pdf", ignoreCase = true)) {
                        baseName.substring(baseName.length - 4)
                    } else {
                        ""
                    }
                    var entryFileName = baseName
                    var suffix = 2
                    while (!seenNames.add(entryFileName)) {
                        entryFileName = "${stem}_$suffix$ext"
                        suffix++
                    }
                    zip.putNextEntry(ZipEntry("pdfs/$entryFileName"))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()

                    metaArray.put(
                        JSONObject().apply {
                            put("fileName", entryFileName)
                            put("title", doc.title)
                            put("folder", doc.folder)
                            put("timestamp", doc.timestamp)
                            put("totalPages", doc.totalPages)
                            put("isPinned", doc.isPinned)
                        }
                    )
                    exportedCount++
                }
                zip.putNextEntry(ZipEntry(METADATA_ENTRY))
                zip.write(metaArray.toString(2).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        } ?: return@withContext 0

        exportedCount
    }

    suspend fun importBackupZip(
        context: Context,
        documentStore: DocumentStore,
        srcUri: Uri
    ): Int = withContext(Dispatchers.IO) {
        val scansDir = File(context.filesDir, "scans").apply { if (!exists()) mkdirs() }
        val scansCanonical = scansDir.canonicalPath + File.separator
        val extractedFiles = mutableListOf<Pair<String, File>>()
        var metadataJson: String? = null

        context.contentResolver.openInputStream(srcUri)?.use { rawIn ->
            ZipInputStream(rawIn).use { zip ->
                var entryCount = 0
                var totalExtractedBytes = 0L
                val buffer = ByteArray(8192)
                var entry = zip.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_ZIP_ENTRIES) {
                        throw SecurityException("Backup archive exceeds maximum allowed entries")
                    }
                    if (!entry.isDirectory) {
                        val name = entry.name
                        if (name == METADATA_ENTRY) {
                            val out = java.io.ByteArrayOutputStream()
                            var metaRead = 0L
                            var n: Int
                            while (zip.read(buffer).also { n = it } != -1) {
                                metaRead += n
                                if (metaRead > MAX_METADATA_BYTES) {
                                    throw SecurityException("Backup metadata exceeds maximum allowed size")
                                }
                                out.write(buffer, 0, n)
                            }
                            metadataJson = out.toByteArray().toString(Charsets.UTF_8)
                        } else if (name.startsWith("pdfs/") && name.endsWith(".pdf", ignoreCase = true)) {
                            val baseName = File(name).name
                            var destFile = File(scansDir, baseName)
                            // Zip-Slip path traversal protection
                            if (!destFile.canonicalPath.startsWith(scansCanonical)) {
                                throw SecurityException("Unsafe ZIP entry: $name")
                            }
                            var suffix = 2
                            val stem = stripPdfExtension(baseName)
                            while (destFile.exists()) {
                                destFile = File(scansDir, "${stem}_$suffix.pdf")
                                suffix++
                            }
                            var copiedOk = false
                            try {
                                destFile.outputStream().use { out ->
                                    var n: Int
                                    while (zip.read(buffer).also { n = it } != -1) {
                                        totalExtractedBytes += n
                                        if (totalExtractedBytes > MAX_TOTAL_EXTRACTED_BYTES) {
                                            throw SecurityException("Backup exceeds maximum extracted size")
                                        }
                                        out.write(buffer, 0, n)
                                    }
                                }
                                copiedOk = true
                            } finally {
                                if (!copiedOk && destFile.exists()) destFile.delete()
                            }
                            extractedFiles.add(baseName to destFile)
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } ?: return@withContext 0

        val metaByFile = mutableMapOf<String, JSONObject>()
        if (!metadataJson.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(metadataJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    metaByFile[obj.optString("fileName")] = obj
                }
            }
        }

        var restored = 0
        for ((origName, file) in extractedFiles) {
            val meta = metaByFile[origName]
            val title = meta?.optString("title")?.ifBlank { null } ?: file.nameWithoutExtension
            val folder = meta?.optString("folder").orEmpty()
            val totalPages = meta?.optInt("totalPages", 0) ?: 0
            val isPinned = meta?.optBoolean("isPinned", false) ?: false
            val timestamp = meta?.optLong("timestamp", 0L)?.takeIf { it > 0L }
            val uri = Uri.fromFile(file)
            documentStore.addOrUpdateDocument(
                uri = uri,
                title = title,
                isScanned = true,
                total = totalPages,
                timestamp = timestamp
            )
            if (folder.isNotBlank()) documentStore.updateFolder(uri, folder)
            if (isPinned) documentStore.togglePinned(uri)
            restored++
        }
        restored
    }

    private fun stripPdfExtension(fileName: String): String {
        return if (fileName.endsWith(".pdf", ignoreCase = true)) {
            fileName.dropLast(4)
        } else {
            fileName
        }
    }
}
