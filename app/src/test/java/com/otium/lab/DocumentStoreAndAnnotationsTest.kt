package com.otium.lab

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.otium.lab.library.DocumentStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DocumentStoreAndAnnotationsTest {

    private lateinit var context: Context
    private lateinit var documentStore: DocumentStore

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        documentStore = DocumentStore(context)
    }

    @Test
    fun renameScannedDocumentHandlesCollisionsAndDeleteRemovesFile() {
        val scansDir = File(context.filesDir, "scans").apply { mkdirs() }
        val fileA = File(scansDir, "scan_alpha.pdf").apply { writeText("%PDF-1.4\n") }
        val fileB = File(scansDir, "target_name.pdf").apply { writeText("%PDF-1.4\n") }
        val uriA = Uri.fromFile(fileA)

        documentStore.addOrUpdateDocument(uriA, "scan_alpha", isScanned = true, page = 3, total = 10)
        val storedA = documentStore.getDocuments().first { it.uriString == uriA.toString() }
        documentStore.updateFolder(uriA, "فواتير")
        assertEquals("فواتير", documentStore.getDocuments().first { it.uriString == uriA.toString() }.folder)

        assertTrue(documentStore.renameDocument(storedA, "target_name"))

        val renamedDoc = documentStore.getDocuments().first {
            it.title == "target_name" && it.uriString != Uri.fromFile(fileB).toString()
        }
        assertTrue(File(renamedDoc.uri.path!!).exists())
        assertFalse(fileA.exists())
        assertEquals(3, renamedDoc.lastPage)
        assertEquals(10, renamedDoc.totalPages)

        assertTrue(documentStore.deleteDocument(renamedDoc))
        assertFalse(File(renamedDoc.uri.path!!).exists())
    }
}
