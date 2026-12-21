package com.otium.lab

import android.graphics.Bitmap
import android.graphics.Color
import com.otium.lab.scanner.util.CompactPdfWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
class CompactPdfWriterTest {

    private fun sampleJpeg(width: Int, height: Int, quality: Int = 80): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun parseJpegInfo_readsDimensionsAndRejectsInvalidBytes() {
        val jpeg = sampleJpeg(240, 320)
        val info = CompactPdfWriter.parseJpegInfo(jpeg)
        assertNotNull(info)
        assertEquals(240, info!!.width)
        assertEquals(320, info.height)
        assertTrue(info.components == 1 || info.components == 3)

        assertNull(CompactPdfWriter.parseJpegInfo(byteArrayOf(0x00, 0x01, 0x02, 0x03)))
        assertNull(CompactPdfWriter.parseJpegInfo(ByteArray(0)))
    }

    @Test
    fun writePdf_embedsDctDecodeStreamsWithValidStructureAndArabicTitle() {
        val jpeg1 = sampleJpeg(200, 280)
        val jpeg2 = sampleJpeg(300, 200)
        val info1 = CompactPdfWriter.parseJpegInfo(jpeg1)!!
        val info2 = CompactPdfWriter.parseJpegInfo(jpeg2)!!

        val pages = listOf(
            CompactPdfWriter.JpegPage(
                jpegBytes = jpeg1,
                pixelWidth = info1.width,
                pixelHeight = info1.height,
                pageWidthPt = 595f,
                pageHeightPt = 842f,
                drawXPt = 16f,
                drawYPt = 16f,
                drawWidthPt = 563f,
                drawHeightPt = 810f,
                isGrayscale = info1.components == 1
            ),
            CompactPdfWriter.JpegPage(
                jpegBytes = jpeg2,
                pixelWidth = info2.width,
                pixelHeight = info2.height,
                pageWidthPt = 595f,
                pageHeightPt = 396.67f,
                drawXPt = 0f,
                drawYPt = 0f,
                drawWidthPt = 595f,
                drawHeightPt = 396.67f,
                isGrayscale = info2.components == 1
            )
        )

        val out = ByteArrayOutputStream()
        CompactPdfWriter.writePdf(out, pages, title = "عقد_إيجار_2026")
        val pdfText = out.toByteArray().toString(StandardCharsets.ISO_8859_1)

        assertTrue(pdfText.startsWith("%PDF-1.4\n"))
        assertTrue(pdfText.contains("/Count 2"))
        assertTrue(pdfText.contains("/Filter /DCTDecode"))
        assertTrue(pdfText.contains("<FEFF")) // UTF-16BE BOM for Arabic title
        assertTrue(pdfText.contains("/Creator (Otium Scanner)"))
        assertTrue(pdfText.contains("xref\n0 10\n")) // 1 free + Catalog + Pages + Info + 2*3 page objs
        assertTrue(pdfText.trimEnd().endsWith("%%EOF"))
    }
}
