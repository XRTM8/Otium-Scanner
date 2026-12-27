package com.otium.lab.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.otium.lab.core.database.OtiumDbHelper
import com.otium.lab.library.util.DocumentExporter
import com.otium.lab.library.util.DocumentNameResolver
import com.otium.lab.library.util.PdfThumbnailLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

class DocumentStore(private val context: Context) {

    private val dbHelper = OtiumDbHelper.getInstance(context)
    private val _changes = MutableStateFlow(0)
    /** Emits a monotonically increasing version whenever documents or folders mutate. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    fun notifyChanged() {
        _changes.update { it + 1 }
    }

    companion object {
        fun resolveDisplayName(context: Context, uri: Uri): String =
            DocumentNameResolver.resolveDisplayName(context, uri)
    }

    fun getStorageUsageBytes(): Long {
        var total = 0L
        try {
            val scansDir = File(context.filesDir, "scans")
            if (scansDir.exists()) scansDir.listFiles()?.forEach { total += it.length() }
            val cacheDir = context.cacheDir
            if (cacheDir.exists()) cacheDir.walkTopDown().forEach { total += it.length() }
        } catch (_: Exception) {}
        return total
    }

    fun clearTemporaryCache() {
        try {
            val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
            context.cacheDir.listFiles()?.forEach { entry ->
                if (entry.name == "scan_session" && entry.isDirectory) {
                    entry.listFiles()?.forEach { f ->
                        if (f.lastModified() < cutoff) f.delete()
                    }
                } else if (entry.name == "pdf_thumbnails") {
                    // Preserve persistent thumbnail cache to avoid re-rendering on next launch
                } else {
                    entry.deleteRecursively()
                }
            }
        } catch (_: Exception) {}
    }

    private fun Cursor.toStoredDocument(): StoredDocument {
        val folderIdx = getColumnIndex(OtiumDbHelper.COL_DOC_FOLDER)
        val pinnedIdx = getColumnIndex(OtiumDbHelper.COL_DOC_IS_PINNED)
        return StoredDocument(
            uriString = getString(getColumnIndexOrThrow(OtiumDbHelper.COL_DOC_URI)),
            title = getString(getColumnIndexOrThrow(OtiumDbHelper.COL_DOC_TITLE)),
            isScanned = getInt(getColumnIndexOrThrow(OtiumDbHelper.COL_DOC_IS_SCANNED)) == 1,
            timestamp = getLong(getColumnIndexOrThrow(OtiumDbHelper.COL_DOC_TIMESTAMP)),
            lastPage = getInt(getColumnIndexOrThrow(OtiumDbHelper.COL_DOC_LAST_PAGE)),
            totalPages = getInt(getColumnIndexOrThrow(OtiumDbHelper.COL_DOC_TOTAL_PAGES)),
            scrollOffset = getInt(getColumnIndexOrThrow(OtiumDbHelper.COL_DOC_SCROLL_OFFSET)),
            folder = if (folderIdx >= 0) getString(folderIdx) ?: "" else "",
            isPinned = if (pinnedIdx >= 0) getInt(pinnedIdx) == 1 else false
        )
    }

    fun getDocuments(): List<StoredDocument> {
        val list = mutableListOf<StoredDocument>()
        val recentMap = mutableMapOf<String, StoredDocument>()

        val db = dbHelper.readableDatabase
        val cursor = db.query(OtiumDbHelper.TABLE_DOCUMENTS, null, null, null, null, null, "${OtiumDbHelper.COL_DOC_TIMESTAMP} DESC")
        cursor.use { c ->
            while (c.moveToNext()) {
                val doc = c.toStoredDocument()
                recentMap[doc.uriString] = doc
            }
        }

        val seenUris = HashSet<String>()
        val scansDir = File(context.filesDir, "scans")
        if (scansDir.exists() && scansDir.isDirectory) {
            val files = scansDir.listFiles { f -> f.extension.equals("pdf", ignoreCase = true) } ?: emptyArray()
            files.sortedByDescending { it.lastModified() }.forEach { f ->
                val uriStr = Uri.fromFile(f).toString()
                val saved = recentMap[uriStr]
                seenUris.add(uriStr)
                list.add(
                    StoredDocument(
                        uriString = uriStr,
                        title = saved?.title?.ifBlank { f.nameWithoutExtension } ?: f.nameWithoutExtension,
                        isScanned = true,
                        timestamp = saved?.timestamp ?: f.lastModified(),
                        lastPage = saved?.lastPage ?: 1,
                        totalPages = saved?.totalPages ?: 0,
                        scrollOffset = saved?.scrollOffset ?: 0,
                        folder = saved?.folder ?: "",
                        isPinned = saved?.isPinned ?: false,
                        fileSizeBytes = f.length()
                    )
                )
            }
        }

        for ((_, doc) in recentMap) {
            if (!seenUris.add(doc.uriString)) continue
            val fileSize = if (doc.uri.scheme == "file") {
                val f = File(doc.uri.path ?: "")
                if (!f.exists()) continue
                f.length()
            } else {
                -1L
            }
            list.add(doc.copy(fileSizeBytes = fileSize))
        }
        return list.sortedWith(compareByDescending<StoredDocument> { it.isPinned }.thenByDescending { it.timestamp })
    }

    fun addOrUpdateDocument(
        uri: Uri,
        title: String? = null,
        isScanned: Boolean = false,
        page: Int = 0,
        total: Int = 0,
        offset: Int = 0,
        timestamp: Long? = null
    ) {
        addOrUpdateDocumentInternal(
            uri = uri,
            title = title,
            isScanned = isScanned,
            page = page,
            total = total,
            offset = offset,
            timestamp = timestamp,
            notify = true
        )
    }

    private fun addOrUpdateDocumentInternal(
        uri: Uri,
        title: String? = null,
        isScanned: Boolean = false,
        page: Int = 0,
        total: Int = 0,
        offset: Int = 0,
        timestamp: Long? = null,
        notify: Boolean = true
    ) {
        val resolvedTitle = if (!title.isNullOrBlank() && !title.startsWith("document:")) title else resolveDisplayName(context, uri)
        val existing = getDocument(uri)
        val resolvedPage = if (page >= 1) page else (existing?.lastPage ?: 1)
        val resolvedTotal = if (total > 0) total else (existing?.totalPages ?: 0)
        val resolvedOffset = if (page >= 1) offset else (existing?.scrollOffset ?: 0)
        val resolvedTimestamp = timestamp ?: System.currentTimeMillis()

        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put(OtiumDbHelper.COL_DOC_URI, uri.toString())
            put(OtiumDbHelper.COL_DOC_TITLE, resolvedTitle)
            put(OtiumDbHelper.COL_DOC_IS_SCANNED, if (isScanned) 1 else 0)
            put(OtiumDbHelper.COL_DOC_TIMESTAMP, resolvedTimestamp)
            put(OtiumDbHelper.COL_DOC_LAST_PAGE, resolvedPage)
            put(OtiumDbHelper.COL_DOC_TOTAL_PAGES, resolvedTotal)
            put(OtiumDbHelper.COL_DOC_SCROLL_OFFSET, resolvedOffset)
            put(OtiumDbHelper.COL_DOC_FOLDER, existing?.folder ?: "")
            put(OtiumDbHelper.COL_DOC_IS_PINNED, if (existing?.isPinned == true) 1 else 0)
        }
        db.insertWithOnConflict(OtiumDbHelper.TABLE_DOCUMENTS, null, values, SQLiteDatabase.CONFLICT_REPLACE)
        if (notify) notifyChanged()
    }

    fun togglePinned(uri: Uri): Boolean {
        val existing = getDocument(uri)
        val nextPinned = !(existing?.isPinned ?: false)
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put(OtiumDbHelper.COL_DOC_IS_PINNED, if (nextPinned) 1 else 0)
        }
        val rows = db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(uri.toString()))
        if (rows == 0) {
            addOrUpdateDocumentInternal(uri, notify = false)
            db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(uri.toString()))
        }
        notifyChanged()
        return nextPinned
    }

    fun updateFolderBatch(uris: List<Uri>, folder: String) {
        if (uris.isEmpty()) return
        val clean = folder.trim()
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply { put(OtiumDbHelper.COL_DOC_FOLDER, clean) }
            for (uri in uris) {
                val rows = db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(uri.toString()))
                if (rows == 0) {
                    addOrUpdateDocumentInternal(uri, notify = false)
                    db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(uri.toString()))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    fun updateFolder(uri: Uri, folder: String) {
        val clean = folder.trim()
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put(OtiumDbHelper.COL_DOC_FOLDER, clean)
        }
        val rows = db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(uri.toString()))
        if (rows == 0) {
            addOrUpdateDocumentInternal(uri, notify = false)
            db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(uri.toString()))
        }
        notifyChanged()
    }

    fun renameFolder(oldName: String, newName: String): Int {
        val cleanNew = newName.trim()
        if (oldName.isBlank() || cleanNew.isBlank() || oldName == cleanNew) return 0
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply { put(OtiumDbHelper.COL_DOC_FOLDER, cleanNew) }
        val updated = db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_FOLDER} = ?", arrayOf(oldName))
        if (updated > 0) notifyChanged()
        return updated
    }

    fun deleteFolder(folderName: String): Int {
        if (folderName.isBlank()) return 0
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply { put(OtiumDbHelper.COL_DOC_FOLDER, "") }
        val updated = db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_FOLDER} = ?", arrayOf(folderName))
        if (updated > 0) notifyChanged()
        return updated
    }

    private fun getDocument(uri: Uri): StoredDocument? {
        val db = dbHelper.readableDatabase
        val cursor = db.query(OtiumDbHelper.TABLE_DOCUMENTS, null, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(uri.toString()), null, null, null)
        return cursor.use { if (it.moveToFirst()) it.toStoredDocument() else null }
    }

    fun getLastPage(uri: Uri): Int = getDocument(uri)?.lastPage ?: 1

    fun getLastScrollOffset(uri: Uri): Int = getDocument(uri)?.scrollOffset ?: 0

    fun updateProgress(uri: Uri, page: Int, total: Int, offset: Int = 0) {
        if (page < 1) return
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put(OtiumDbHelper.COL_DOC_LAST_PAGE, page)
            if (total > 0) put(OtiumDbHelper.COL_DOC_TOTAL_PAGES, total)
            put(OtiumDbHelper.COL_DOC_SCROLL_OFFSET, offset)
            put(OtiumDbHelper.COL_DOC_TIMESTAMP, System.currentTimeMillis())
        }
        val updated = db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(uri.toString()))
        if (updated == 0) addOrUpdateDocument(uri = uri, page = page, total = total, offset = offset)
        else notifyChanged()
    }

    fun deleteDocument(doc: StoredDocument): Boolean {
        if (doc.isScanned && doc.uri.scheme == "file") {
            try { File(doc.uri.path ?: "").takeIf { it.exists() }?.delete() } catch (_: Exception) {}
        }
        try {
            PdfThumbnailLoader.deleteThumbnail(context, doc.uri)
        } catch (_: Exception) {}
        val db = dbHelper.writableDatabase
        val deleted = db.delete(OtiumDbHelper.TABLE_DOCUMENTS, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(doc.uriString)) > 0
        if (deleted) notifyChanged()
        return deleted
    }

    fun renameDocument(doc: StoredDocument, newTitle: String): Boolean {
        val cleanTitle = newTitle.trim().ifBlank { return false }
        var renamedFrom: File? = null
        var renamedTo: File? = null
        val newUri = if (doc.isScanned && doc.uri.scheme == "file") {
            try {
                val oldFile = File(doc.uri.path ?: "")
                if (oldFile.exists()) {
                    val baseSanitized = cleanTitle.replace(Regex("[^a-zA-Z0-9_\\-\\u0600-\\u06FF]"), "_")
                        .ifBlank { "document" }
                    var candidate = File(oldFile.parentFile, "$baseSanitized.pdf")
                    var suffix = 1
                    while (candidate.exists() && candidate.absolutePath != oldFile.absolutePath) {
                        candidate = File(oldFile.parentFile, "${baseSanitized}_$suffix.pdf")
                        suffix++
                    }
                    if (candidate.absolutePath == oldFile.absolutePath) {
                        doc.uri
                    } else if (oldFile.renameTo(candidate)) {
                        renamedFrom = oldFile
                        renamedTo = candidate
                        Uri.fromFile(candidate)
                    } else {
                        doc.uri
                    }
                } else doc.uri
            } catch (_: Exception) { doc.uri }
        } else doc.uri

        val db = dbHelper.writableDatabase
        var updatedRows = 0
        var dbSucceeded = false
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put(OtiumDbHelper.COL_DOC_TITLE, cleanTitle)
                put(OtiumDbHelper.COL_DOC_URI, newUri.toString())
            }
            updatedRows = db.update(OtiumDbHelper.TABLE_DOCUMENTS, values, "${OtiumDbHelper.COL_DOC_URI} = ?", arrayOf(doc.uriString))
            if (updatedRows == 0) {
                val insertValues = ContentValues().apply {
                    put(OtiumDbHelper.COL_DOC_URI, newUri.toString())
                    put(OtiumDbHelper.COL_DOC_TITLE, cleanTitle)
                    put(OtiumDbHelper.COL_DOC_IS_SCANNED, if (doc.isScanned) 1 else 0)
                    put(OtiumDbHelper.COL_DOC_TIMESTAMP, doc.timestamp)
                    put(OtiumDbHelper.COL_DOC_LAST_PAGE, doc.lastPage)
                    put(OtiumDbHelper.COL_DOC_TOTAL_PAGES, doc.totalPages)
                    put(OtiumDbHelper.COL_DOC_SCROLL_OFFSET, doc.scrollOffset)
                    put(OtiumDbHelper.COL_DOC_FOLDER, doc.folder)
                    put(OtiumDbHelper.COL_DOC_IS_PINNED, if (doc.isPinned) 1 else 0)
                }
                if (db.insertWithOnConflict(OtiumDbHelper.TABLE_DOCUMENTS, null, insertValues, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                    updatedRows = 1
                }
            }
            db.setTransactionSuccessful()
            dbSucceeded = true
        } finally {
            db.endTransaction()
            if (!dbSucceeded && renamedFrom != null && renamedTo != null) {
                runCatching { renamedTo.renameTo(renamedFrom) }
            }
        }
        if (updatedRows > 0 && newUri != doc.uri) {
            PdfThumbnailLoader.migrateThumbnail(context, doc.uri, newUri)
        }
        if (updatedRows > 0) notifyChanged()
        return updatedRows > 0
    }

    fun exportToDownloads(doc: StoredDocument): Boolean =
        DocumentExporter.exportToDownloads(context, doc.uri, doc.title)
}
