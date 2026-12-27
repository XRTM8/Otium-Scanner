package com.otium.lab

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.otium.lab.scanner.model.PageEditOp
import com.otium.lab.scanner.model.PageEditStack
import com.otium.lab.scanner.ocr.OcrWord
import com.otium.lab.scanner.ocr.OfflineOcrEngine
import com.otium.lab.scanner.store.ScanDraftStorage
import com.otium.lab.scanner.util.BookSplitProcessor
import com.otium.lab.scanner.util.CompactPdfWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class Phase4FeaturesTest {

    @Test
    fun pageEditStackUndoRedoAndJsonRoundTrip() {
        val initial = PageEditStack()
            .push(PageEditOp.Rotate(90))
            .push(PageEditOp.Deskew)
            .push(PageEditOp.Filter("MAGIC_COLOR"))

        assertTrue(initial.canUndo)
        assertFalse(initial.canRedo)
        assertEquals(3, initial.undoOps.size)

        val afterUndo = initial.undo()!!
        assertEquals(2, afterUndo.undoOps.size)
        assertEquals(1, afterUndo.redoOps.size)
        assertTrue(afterUndo.canRedo)

        val restored = PageEditStack.fromJson(afterUndo.toJson())
        assertEquals(afterUndo, restored)

        val afterRedo = restored.redo()!!
        assertEquals(3, afterRedo.undoOps.size)
        assertEquals(0, afterRedo.redoOps.size)
    }

    @Test
    fun draftStoragePersistsEditStacksBackwardsCompatibly() {
        val dir = Files.createTempDirectory("otium_draft_phase4").toFile()
        try {
            val storage = ScanDraftStorage(dir)
            val page = storage.writePageFile(byteArrayOf(1, 2, 3), "page")
            val raw = storage.writePageFile(byteArrayOf(4, 5, 6), "raw")
            val stack = PageEditStack()
                .push(PageEditOp.Rotate(90))
                .push(PageEditOp.Deskew)

            storage.saveManifest(
                pages = listOf(page),
                rawOriginals = mapOf(page.absolutePath to raw),
                editStacks = mapOf(page.absolutePath to stack)
            )

            val loaded = storage.loadManifest()
            assertNotNull(loaded)
            assertEquals(1, loaded!!.pages.size)
            assertEquals(raw.absolutePath, loaded.rawOriginals[page.absolutePath]?.absolutePath)
            assertEquals(stack, loaded.editStacks[page.absolutePath])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun bookSplitDetectsDarkGutterAndProducesTwoDewarpedPages() {
        val spread = Bitmap.createBitmap(400, 260, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(spread)
        canvas.drawColor(Color.WHITE)
        val gutterPaint = Paint().apply { color = Color.rgb(30, 30, 30) }
        // Place dark book spine gutter around x = 212
        canvas.drawRect(204f, 0f, 220f, 260f, gutterPaint)

        val gutterX = BookSplitProcessor.detectGutterX(spread)
        assertTrue("Expected gutter near 212, got $gutterX", gutterX in 196..228)

        val split = BookSplitProcessor.splitBookSpread(spread, applyDewarp = true)
        assertTrue(split.leftPage.width > 150)
        assertTrue(split.rightPage.width > 150)
        assertEquals(260, split.leftPage.height)
        assertEquals(260, split.rightPage.height)
    }

    @Test
    fun compactPdfWriterEmbedsInvisibleSearchableTextLayer() {
        val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.WHITE)
        val jpegOut = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, jpegOut)
        val jpegBytes = jpegOut.toByteArray()
        val info = CompactPdfWriter.parseJpegInfo(jpegBytes)!!

        val pdfOut = ByteArrayOutputStream()
        CompactPdfWriter.writePdf(
            rawOut = pdfOut,
            pages = listOf(
                CompactPdfWriter.JpegPage(
                    jpegBytes = jpegBytes,
                    pixelWidth = info.width,
                    pixelHeight = info.height,
                    pageWidthPt = 595f,
                    pageHeightPt = 842f,
                    drawXPt = 0f,
                    drawYPt = 0f,
                    drawWidthPt = 595f,
                    drawHeightPt = 842f,
                    ocrWords = listOf(
                        OcrWord(text = "Otium", left = 0.1f, top = 0.1f, right = 0.3f, bottom = 0.15f),
                        OcrWord(text = "Scanner", left = 0.35f, top = 0.1f, right = 0.6f, bottom = 0.15f)
                    )
                )
            ),
            title = "Searchable Scan"
        )

        val pdfAscii = pdfOut.toString(StandardCharsets.ISO_8859_1.name())
        assertTrue(pdfAscii.contains("/BaseFont /Helvetica"))
        assertTrue(pdfAscii.contains("3 Tr"))
        assertTrue(pdfAscii.contains("(Otium) Tj"))
        assertTrue(pdfAscii.contains("(Scanner) Tj"))
    }

    @Test
    fun offlineOcrEngineReportsMissingModelsHonestly() {
        val dir = Files.createTempDirectory("otium_tess").toFile()
        try {
            val engine = OfflineOcrEngine(dir)
            assertFalse(engine.isLanguageInstalled("ara"))
            assertFalse(engine.isLanguageInstalled("eng"))
            assertFalse(engine.canRecognize())
            assertTrue(engine.installedLanguages().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
