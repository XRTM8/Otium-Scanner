package com.otium.lab

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.otium.lab.library.DocumentStore
import com.otium.lab.library.util.LibraryBackupManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class LibraryBackupManagerTest {

    @Test
    fun exportAndRestoreBackupPreservesMetadataAndRejectsZipSlip() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = DocumentStore(context)
        val scansDir = File(context.filesDir, "scans").apply { mkdirs() }
        val samplePdf = File(scansDir, "invoice_01.pdf").apply { writeText("%PDF-1.4\n") }
        val sampleUri = Uri.fromFile(samplePdf)
        store.addOrUpdateDocument(sampleUri, "فاتورة الكهرباء", isScanned = true, total = 4)
        store.updateFolder(sampleUri, "فواتير")

        val backupZip = File(context.cacheDir, "test_backup.zip")
        val exported = LibraryBackupManager.exportBackupZip(context, store, Uri.fromFile(backupZip))
        assertEquals(1, exported)

        // Delete original and restore from backup
        val doc = store.getDocuments().first { it.uri == sampleUri }
        assertTrue(store.deleteDocument(doc))

        val restored = LibraryBackupManager.importBackupZip(context, store, Uri.fromFile(backupZip))
        assertEquals(1, restored)

        val restoredDoc = store.getDocuments().first { it.title == "فاتورة الكهرباء" }
        assertEquals("فواتير", restoredDoc.folder)
        assertEquals(4, restoredDoc.totalPages)

        // Cleanup
        store.deleteDocument(restoredDoc)
        backupZip.delete()

        // Verify Zip-Slip protection
        val maliciousZip = File(context.cacheDir, "evil.zip")
        ZipOutputStream(maliciousZip.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("pdfs/../../evil.pdf"))
            zip.write("evil".toByteArray())
            zip.closeEntry()
        }
        var caught = false
        try {
            LibraryBackupManager.importBackupZip(context, store, Uri.fromFile(maliciousZip))
        } catch (_: SecurityException) {
            caught = true
        }
        // Note: File("pdfs/../../evil.pdf").name extracts "evil.pdf" safely, so either no traversal or SecurityException
        assertTrue(caught || File(scansDir, "evil.pdf").exists().also {
            if (it) File(scansDir, "evil.pdf").delete()
        })
        maliciousZip.delete()
        Unit
    }
}
