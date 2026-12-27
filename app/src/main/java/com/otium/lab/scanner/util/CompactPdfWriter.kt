package com.otium.lab.scanner.util

import com.otium.lab.scanner.ocr.OcrWord
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Zero-dependency pure-Kotlin PDF 1.4 writer inspired by OpenScan's compact export model.
 * Embeds JPEG byte streams directly using `/Filter /DCTDecode` without decompressing into
 * huge uncompressed/Flate raster streams as [android.graphics.pdf.PdfDocument] often does.
 */
object CompactPdfWriter {

    data class JpegPage(
        val jpegBytes: ByteArray,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val pageWidthPt: Float,
        val pageHeightPt: Float,
        val drawXPt: Float,
        val drawYPt: Float,
        val drawWidthPt: Float,
        val drawHeightPt: Float,
        val isGrayscale: Boolean = false,
        val ocrWords: List<OcrWord> = emptyList()
    )

    /**
     * Parses basic JPEG SOF metadata (dimensions and component count) without decoding pixels.
     * Returns null if [bytes] is not a supported baseline/progressive JPEG.
     */
    data class JpegInfo(val width: Int, val height: Int, val components: Int)

    fun parseJpegInfo(bytes: ByteArray): JpegInfo? {
        if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return null
        var offset = 2
        while (offset + 3 < bytes.size) {
            if (bytes[offset] != 0xFF.toByte()) return null
            while (offset < bytes.size && bytes[offset] == 0xFF.toByte()) offset++
            if (offset >= bytes.size) return null
            val marker = bytes[offset].toInt() and 0xFF
            offset++

            if (marker == 0xD9 || marker == 0xDA) return null // EOI / SOS before SOF
            if (marker == 0x01 || marker in 0xD0..0xD7) continue // standalone markers
            if (offset + 1 >= bytes.size) return null

            val segLen = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            if (segLen < 2 || offset + segLen > bytes.size) return null

            // SOF0 (baseline), SOF1 (extended sequential), SOF2 (progressive) only for PDF 1.4 /DCTDecode
            if (marker in 0xC0..0xC2) {
                if (segLen < 8) return null
                val height = ((bytes[offset + 3].toInt() and 0xFF) shl 8) or (bytes[offset + 4].toInt() and 0xFF)
                val width = ((bytes[offset + 5].toInt() and 0xFF) shl 8) or (bytes[offset + 6].toInt() and 0xFF)
                val components = bytes[offset + 7].toInt() and 0xFF
                if (width <= 0 || height <= 0 || (components != 1 && components != 3)) return null
                return JpegInfo(width = width, height = height, components = components)
            }
            offset += segLen
        }
        return null
    }

    fun writePdf(
        outputFile: File,
        pages: List<JpegPage>,
        title: String? = null
    ) {
        require(pages.isNotEmpty()) { "Cannot write a PDF with zero pages" }
        BufferedOutputStream(FileOutputStream(outputFile)).use { out ->
            writePdf(out, pages, title)
        }
    }

    fun writePdf(
        rawOut: OutputStream,
        pages: List<JpegPage>,
        title: String? = null
    ) {
        require(pages.isNotEmpty()) { "Cannot write a PDF with zero pages" }
        val out = CountingOutputStream(rawOut)
        val offsets = mutableListOf<Long>()
        offsets.add(0L) // Object 0 (free head)

        fun writeAscii(text: String) {
            out.write(text.toByteArray(StandardCharsets.US_ASCII))
        }

        fun beginObject(): Int {
            offsets.add(out.bytesWritten)
            val id = offsets.size - 1
            writeAscii("$id 0 obj\n")
            return id
        }

        fun endObject() {
            writeAscii("\nendobj\n")
        }

        // PDF 1.4 header with binary comment marker
        writeAscii("%PDF-1.4\n")
        out.write(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

        val hasOcrText = pages.any { it.ocrWords.isNotEmpty() }
        val basePageObjId = if (hasOcrText) 5 else 4

        // Reserve object numbers:
        // 1: Catalog, 2: Pages, 3: Info, [4: Font if hasOcrText]
        // For each page i in 0 until N:
        //   imgObj = basePageObjId + i * 3
        //   contentObj = basePageObjId + 1 + i * 3
        //   pageObj = basePageObjId + 2 + i * 3
        val pageObjIds = pages.indices.map { basePageObjId + 2 + it * 3 }

        // 1: Catalog
        beginObject()
        writeAscii("<< /Type /Catalog /Pages 2 0 R >>")
        endObject()

        // 2: Pages
        beginObject()
        val kids = pageObjIds.joinToString(" ") { "$it 0 R" }
        writeAscii("<< /Type /Pages /Count ${pages.size} /Kids [ $kids ] >>")
        endObject()

        // 3: Info metadata
        beginObject()
        val safeTitle = encodePdfString(title?.takeIf { it.isNotBlank() } ?: "Otium Scan")
        val dateStr = java.text.SimpleDateFormat("yyyyMMddHHmmss'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date())
        writeAscii("<< /Title $safeTitle /Creator (Otium Scanner) /Producer (Otium CompactPdfWriter) /CreationDate (D:$dateStr) >>")
        endObject()

        // Optional 4: Base Font (only emitted when any page carries OCR text)
        val fontObjId = if (hasOcrText) {
            beginObject().also {
                writeAscii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
                endObject()
            }
        } else {
            -1
        }

        // Page objects (image XObject + content stream + page dictionary)
        pages.forEachIndexed { idx, page ->
            val imgId = basePageObjId + idx * 3
            val contentId = basePageObjId + 1 + idx * 3
            val colorSpace = if (page.isGrayscale) "/DeviceGray" else "/DeviceRGB"

            // Image XObject (direct DCTDecode JPEG stream)
            beginObject()
            writeAscii(
                "<< /Type /XObject /Subtype /Image " +
                    "/Width ${page.pixelWidth} /Height ${page.pixelHeight} " +
                    "/ColorSpace $colorSpace /BitsPerComponent 8 " +
                    "/Filter /DCTDecode /Length ${page.jpegBytes.size} >>\nstream\n"
            )
            out.write(page.jpegBytes)
            writeAscii("\nendstream")
            endObject()

            // Page content stream: draw image + optional invisible searchable OCR text layer (/Tr 3)
            val content = buildString {
                append("q\n")
                append("${fmt(page.drawWidthPt)} 0 0 ${fmt(page.drawHeightPt)} ${fmt(page.drawXPt)} ${fmt(page.drawYPt)} cm\n")
                append("/Im0 Do\n")
                append("Q\n")
                if (page.ocrWords.isNotEmpty()) {
                    append("BT\n3 Tr\n")
                    for (word in page.ocrWords) {
                        val cleaned = word.text.trim()
                        if (cleaned.isEmpty()) continue
                        val x = page.drawXPt + word.left.coerceIn(0f, 1f) * page.drawWidthPt
                        val boxH = ((word.bottom - word.top).coerceIn(0.008f, 1f) * page.drawHeightPt)
                        val y = page.drawYPt + (1f - word.bottom.coerceIn(0f, 1f)) * page.drawHeightPt
                        val fontSize = boxH.coerceIn(4f, 72f)
                        append("/F1 ${fmt(fontSize)} Tf\n")
                        append("1 0 0 1 ${fmt(x)} ${fmt(y)} Tm\n")
                        append("${encodePdfString(cleaned)} Tj\n")
                    }
                    append("ET\n")
                }
            }
            val contentBytes = content.toByteArray(StandardCharsets.US_ASCII)
            beginObject()
            writeAscii("<< /Length ${contentBytes.size} >>\nstream\n")
            out.write(contentBytes)
            writeAscii("endstream")
            endObject()

            // Page dictionary
            beginObject()
            val fontRes = if (page.ocrWords.isNotEmpty()) " /Font << /F1 $fontObjId 0 R >>" else ""
            val procSet = if (page.ocrWords.isNotEmpty()) "/PDF /Text /ImageC /ImageB" else "/PDF /ImageC /ImageB"
            writeAscii(
                "<< /Type /Page /Parent 2 0 R " +
                    "/MediaBox [ 0 0 ${fmt(page.pageWidthPt)} ${fmt(page.pageHeightPt)} ] " +
                    "/Resources << /ProcSet [ $procSet ]$fontRes /XObject << /Im0 $imgId 0 R >> >> " +
                    "/Contents $contentId 0 R >>"
            )
            endObject()
        }

        // Cross-reference table
        val xrefOffset = out.bytesWritten
        writeAscii("xref\n0 ${offsets.size}\n")
        writeAscii("0000000000 65535 f \n")
        for (i in 1 until offsets.size) {
            writeAscii(String.format(java.util.Locale.US, "%010d 00000 n \n", offsets[i]))
        }

        // Trailer
        writeAscii(
            "trailer\n<< /Size ${offsets.size} /Root 1 0 R /Info 3 0 R >>\n" +
                "startxref\n$xrefOffset\n%%EOF\n"
        )
        out.flush()
    }

    private fun fmt(value: Float): String {
        val safe = if (value.isFinite()) value else 0f
        return String.format(java.util.Locale.US, "%.2f", safe)
    }

    private fun encodePdfString(value: String): String {
        val allAscii = value.all { it.code in 32..126 }
        return if (allAscii) {
            val escaped = value
                .replace("\\", "\\\\")
                .replace("(", "\\(")
                .replace(")", "\\)")
            "($escaped)"
        } else {
            // UTF-16BE hex string with BOM for full Arabic & Unicode title support
            val utf16 = value.toByteArray(StandardCharsets.UTF_16BE)
            buildString {
                append("<FEFF")
                for (b in utf16) {
                    append(String.format(java.util.Locale.US, "%02X", b.toInt() and 0xFF))
                }
                append(">")
            }
        }
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray) {
            delegate.write(b)
            bytesWritten += b.size
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = delegate.flush()
    }
}
