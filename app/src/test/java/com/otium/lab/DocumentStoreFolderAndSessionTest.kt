package com.otium.lab

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.otium.lab.library.DocumentStore
import com.otium.lab.scanner.ScanSessionState
import com.otium.lab.scanner.store.ScanDraftStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DocumentStoreFolderAndSessionTest {

    @Test
    fun renameAndDeleteFolderUpdatesDocumentsCleanly() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = DocumentStore(context)
        val scansDir = File(context.filesDir, "scans").apply { mkdirs() }
        val fileA = File(scansDir, "folder_doc_1.pdf").apply { writeText("%PDF-1.4\n") }
        val fileB = File(scansDir, "folder_doc_2.pdf").apply { writeText("%PDF-1.4\n") }
        val uriA = Uri.fromFile(fileA)
        val uriB = Uri.fromFile(fileB)

        store.addOrUpdateDocument(uriA, "Doc1", isScanned = true, total = 2)
        store.addOrUpdateDocument(uriB, "Doc2", isScanned = true, total = 3)
        store.updateFolder(uriA, "فواتير")
        store.updateFolder(uriB, "فواتير")

        assertEquals(2, store.renameFolder("فواتير", "عمل"))
        assertTrue(store.getDocuments().filter { it.uri == uriA || it.uri == uriB }.all { it.folder == "عمل" })

        assertEquals(2, store.deleteFolder("عمل"))
        assertTrue(store.getDocuments().filter { it.uri == uriA || it.uri == uriB }.all { it.folder.isEmpty() })

        fileA.delete()
        fileB.delete()
    }

    @Test
    fun pinSortsFirstAndBatchFolderUpdatesMultipleDocs() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = DocumentStore(context)
        val scansDir = File(context.filesDir, "scans").apply { mkdirs() }
        val older = File(scansDir, "pin_test_old.pdf").apply { writeText("%PDF-1.4\n") }
        val newer = File(scansDir, "pin_test_new.pdf").apply { writeText("%PDF-1.4\n") }
        val oldUri = Uri.fromFile(older)
        val newUri = Uri.fromFile(newer)

        store.addOrUpdateDocument(oldUri, "OldDoc", isScanned = true, total = 1)
        Thread.sleep(15)
        store.addOrUpdateDocument(newUri, "NewDoc", isScanned = true, total = 1)

        assertTrue(store.togglePinned(oldUri))
        val docs = store.getDocuments().filter { it.uri == oldUri || it.uri == newUri }
        assertEquals(oldUri, docs.first().uri)
        assertTrue(docs.first().isPinned)

        store.updateFolderBatch(listOf(oldUri, newUri), "مهم")
        val moved = store.getDocuments().filter { it.uri == oldUri || it.uri == newUri }
        assertTrue(moved.all { it.folder == "مهم" })

        assertFalse(store.togglePinned(oldUri))
        older.delete()
        newer.delete()
    }

    @Test
    fun quickStageRemoveAndClearSessionLeaveZeroRawLeaks() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = DocumentStore(context)
        val sessionDir = File(context.filesDir, ScanDraftStorage.DRAFT_DIR_NAME).apply {
            if (exists()) deleteRecursively()
        }
        val session = ScanSessionState(context, CoroutineScope(Dispatchers.Unconfined), store)

        val bmp = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        bmp.recycle()
        val jpegBytes = out.toByteArray()

        session.quickProcessAndStagePage(jpegBytes)
        withTimeout(5000) { while (session.isStagingPage) delay(10) }
        session.quickProcessAndStagePage(jpegBytes)
        withTimeout(5000) { while (session.isStagingPage) delay(10) }

        assertEquals(2, session.accumulatedPageFiles.size)
        assertEquals(2, sessionDir.listFiles { f -> f.name.startsWith("raw_") }?.size ?: 0)

        // Removing first page must also remove its raw_* file
        session.removePage(0)
        withTimeout(2000) {
            while ((sessionDir.listFiles { f -> f.name.startsWith("raw_") }?.size ?: 0) > 1) delay(15)
        }
        assertEquals(1, session.accumulatedPageFiles.size)
        assertEquals(1, sessionDir.listFiles { f -> f.name.startsWith("raw_") }?.size ?: 0)

        // Clearing session must delete all remaining page_* and raw_* files
        session.clearSession()
        withTimeout(2000) {
            while ((sessionDir.listFiles()?.size ?: 0) > 0) delay(15)
        }
        assertEquals(0, session.accumulatedPageFiles.size)
        assertEquals(0, sessionDir.listFiles()?.size ?: 0)
        assertFalse(session.isReviewingBatch)

        // Verify DocumentStore persists totalPages accurately and emits reactive changes
        val versionBefore = store.changes.value
        val scansDir = File(context.filesDir, "scans").apply { mkdirs() }
        val dummyPdf = File(scansDir, "total_pages_check.pdf").apply { writeText("%PDF-1.4\n") }
        val uri = Uri.fromFile(dummyPdf)
        store.addOrUpdateDocument(uri, "TotalPagesTest", isScanned = true, total = 5)
        assertTrue(store.changes.value > versionBefore)
        val stored = store.getDocuments().first { it.uri == uri }
        assertEquals(5, stored.totalPages)
        store.deleteDocument(stored)
        Unit
    }
}
