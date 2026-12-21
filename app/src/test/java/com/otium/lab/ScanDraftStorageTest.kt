package com.otium.lab

import com.otium.lab.scanner.store.ScanDraftStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScanDraftStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun saveAndLoadManifest_preservesOrderAndRawOriginals() {
        val dir = tempFolder.newFolder("scan_draft")
        val storage = ScanDraftStorage(dir)

        val p1 = storage.writePageFile(byteArrayOf(1, 2, 3), "page")
        val r1 = storage.writePageFile(byteArrayOf(9, 8, 7), "raw")
        val p2 = storage.writePageFile(byteArrayOf(4, 5, 6), "page")

        val rawMap = mapOf(p1.absolutePath to r1)
        storage.saveManifest(listOf(p2, p1), rawMap)

        val loaded = storage.loadManifest()
        assertNotNull(loaded)
        assertEquals(listOf(p2.absolutePath, p1.absolutePath), loaded!!.pages.map { it.absolutePath })
        assertEquals(r1.absolutePath, loaded.rawOriginals[p1.absolutePath]?.absolutePath)
        assertNull(loaded.rawOriginals[p2.absolutePath])
    }

    @Test
    fun loadManifest_skipsDeletedFilesAndCleansEmptyManifest() {
        val dir = tempFolder.newFolder("scan_draft")
        val storage = ScanDraftStorage(dir)

        val p1 = storage.writePageFile(byteArrayOf(1, 2), "page")
        storage.saveManifest(listOf(p1), emptyMap())
        assertTrue(p1.delete())

        assertNull(storage.loadManifest())
    }

    @Test
    fun clearFiles_deletesPagesRawsAndManifest() {
        val dir = tempFolder.newFolder("scan_draft")
        val storage = ScanDraftStorage(dir)

        val p1 = storage.writePageFile(byteArrayOf(1, 2), "page")
        val r1 = storage.writePageFile(byteArrayOf(3, 4), "raw")
        storage.saveManifest(listOf(p1), mapOf(p1.absolutePath to r1))

        storage.clearFiles(listOf(p1), listOf(r1))

        assertFalse(p1.exists())
        assertFalse(r1.exists())
        assertNull(storage.loadManifest())
    }

    @Test
    fun purgeOrphanFiles_removesUnreferencedFilesAndPreservesActiveAndManifest() {
        val dir = tempFolder.newFolder("scan_draft")
        val storage = ScanDraftStorage(dir)

        val active = storage.writePageFile(byteArrayOf(1, 2), "page")
        val orphan = storage.writePageFile(byteArrayOf(3, 4), "page")
        storage.saveManifest(listOf(active), emptyMap())

        storage.purgeOrphanFiles(setOf(active.absolutePath))

        assertTrue(active.exists())
        assertFalse(orphan.exists())
        assertNotNull(storage.loadManifest())
    }
}
