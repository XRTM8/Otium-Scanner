package com.otium.lab.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.otium.lab.scanner.util.CompactPdfWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PdfExportQuality(val labelAr: String, val maxDim: Int, val jpegQuality: Int) {
    HIGH("عالية", 2200, 90),
    BALANCED("متوازنة", 1650, 80),
    COMPACT("مضغوطة", 1150, 68)
}

enum class PdfPageSize(val labelAr: String) {
    A4("A4 قياسي"),
    FIT_IMAGE("بحجم الصورة")
}

object PdfExporter {

    private const val A4_WIDTH = 595
    private const val A4_HEIGHT = 842

    suspend fun exportImageFilesToPdf(
        context: Context,
        pageFiles: List<File>,
        customTitle: String? = null,
        quality: PdfExportQuality = PdfExportQuality.BALANCED,
        pageSize: PdfPageSize = PdfPageSize.A4
    ): File = withContext(Dispatchers.IO) {
        if (pageFiles.isEmpty()) {
            throw IllegalArgumentException("قائمة الصفحات فارغة، لا يمكن إنشاء ملف PDF")
        }

        val pdfPages = mutableListOf<CompactPdfWriter.JpegPage>()
        var writtenPages = 0

        for (file in pageFiles) {
            val encoded = encodeFileAsCompactJpeg(file, quality)
                ?: throw IllegalStateException("تعذر قراءة الصفحة ${writtenPages + 1}")
            writtenPages++

            val info = encoded.second
            val pageW: Float
            val pageH: Float
            val drawX: Float
            val drawY: Float
            val drawW: Float
            val drawH: Float

            if (pageSize == PdfPageSize.FIT_IMAGE) {
                val aspect = info.height.toFloat() / info.width.toFloat().coerceAtLeast(1f)
                pageW = A4_WIDTH.toFloat()
                pageH = (pageW * aspect).coerceIn(200f, 1400f)
                drawX = 0f
                drawY = 0f
                drawW = pageW
                drawH = pageH
            } else {
                pageW = A4_WIDTH.toFloat()
                pageH = A4_HEIGHT.toFloat()
                val margin = 16f
                val availW = pageW - (margin * 2f)
                val availH = pageH - (margin * 2f)
                val aspect = info.height.toFloat() / info.width.toFloat().coerceAtLeast(1f)
                var w = availW
                var h = w * aspect
                if (h > availH) {
                    h = availH
                    w = h / aspect
                }
                drawW = w
                drawH = h
                drawX = margin + (availW - drawW) / 2f
                drawY = margin + (availH - drawH) / 2f
            }

            pdfPages.add(
                CompactPdfWriter.JpegPage(
                    jpegBytes = encoded.first,
                    pixelWidth = info.width,
                    pixelHeight = info.height,
                    pageWidthPt = pageW,
                    pageHeightPt = pageH,
                    drawXPt = drawX,
                    drawYPt = drawY,
                    drawWidthPt = drawW,
                    drawHeightPt = drawH,
                    isGrayscale = info.components == 1
                )
            )
        }

        if (writtenPages == 0) {
            throw IllegalStateException("تعذر قراءة صور الصفحات لإنشاء مستند الـ PDF")
        }

        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val title = customTitle?.ifBlank { null } ?: "مستند_ممسوح_$timeStamp"
        val safeName = "${title.replace(Regex("[^a-zA-Z0-9_\\-\\u0600-\\u06FF]"), "_")}.pdf"

        val docsDir = File(context.filesDir, "scans").apply { if (!exists()) mkdirs() }
        var outputFile = File(docsDir, safeName)
        var suffix = 2
        while (outputFile.exists()) {
            outputFile = File(docsDir, "${safeName.removeSuffix(".pdf")}_$suffix.pdf")
            suffix++
        }
        val stagingFile = File(docsDir, ".${outputFile.name}.partial")
        try {
            CompactPdfWriter.writePdf(stagingFile, pdfPages, title = title)
            if (!stagingFile.renameTo(outputFile)) throw IllegalStateException("تعذر إتمام حفظ PDF")
        } finally {
            if (stagingFile.exists()) stagingFile.delete()
        }

        outputFile
    }

    private fun hasValidImageMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val isJpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        val isWebp = bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        return isJpeg || isPng || isWebp
    }

    private fun encodeFileAsCompactJpeg(
        file: File,
        quality: PdfExportQuality
    ): Pair<ByteArray, CompactPdfWriter.JpegInfo>? {
        val rawBytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (!hasValidImageMagic(rawBytes)) return null

        // Fast zero-decode path: embed original JPEG stream directly if already compact enough
        val rawInfo = CompactPdfWriter.parseJpegInfo(rawBytes)
        if (rawInfo != null && maxOf(rawInfo.width, rawInfo.height) <= quality.maxDim && quality == PdfExportQuality.HIGH) {
            return rawBytes to rawInfo
        }

        val decoded = decodeForPdf(file.absolutePath, maxDim = quality.maxDim) ?: return null
        return try {
            val out = ByteArrayOutputStream()
            val ok = decoded.compress(Bitmap.CompressFormat.JPEG, quality.jpegQuality, out)
            if (!ok) return null
            val jpegBytes = out.toByteArray()
            val info = CompactPdfWriter.parseJpegInfo(jpegBytes) ?: return null
            jpegBytes to info
        } finally {
            decoded.recycle()
        }
    }

    suspend fun exportBitmapsToPdf(
        context: Context,
        pages: List<Bitmap>,
        customTitle: String? = null
    ): File = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "scan_temp_export").apply { if (!exists()) mkdirs() }
        val tempFiles = pages.mapIndexed { idx, bmp ->
            val f = File(tempDir, "page_$idx.jpg")
            FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 90, out) }
            f
        }
        try {
            exportImageFilesToPdf(context, tempFiles, customTitle)
        } finally {
            tempFiles.forEach { it.delete() }
        }
    }

    private fun decodeForPdf(path: String, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var inSampleSize = 1
        while (maxOf(w, h) / inSampleSize > maxDim) inSampleSize *= 2
        val opts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(path, opts)
    }

    suspend fun mergePdfUris(
        context: Context,
        uris: List<Uri>,
        customTitle: String? = null
    ): File = withContext(Dispatchers.IO) {
        if (uris.size < 2) throw IllegalArgumentException("اختر ملفين على الأقل للدمج")
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val title = customTitle?.ifBlank { null } ?: "مستند_مدمج_$timeStamp"
        val safeName = "${title.replace(Regex("[^a-zA-Z0-9_\\-\\u0600-\\u06FF]"), "_")}.pdf"
        val docsDir = File(context.filesDir, "scans").apply { if (!exists()) mkdirs() }
        var outputFile = File(docsDir, safeName)
        var suffix = 2
        while (outputFile.exists()) {
            outputFile = File(docsDir, "${safeName.removeSuffix(".pdf")}_$suffix.pdf")
            suffix++
        }
        val stagingFile = File(docsDir, ".${outputFile.name}.partial")
        val pdfDocument = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        var pageIndex = 0
        try {
            for (uri in uris) {
                val pfd = if (uri.scheme == "file") {
                    ParcelFileDescriptor.open(File(uri.path ?: ""), ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    context.contentResolver.openFileDescriptor(uri, "r")
                        ?: throw IllegalStateException("تعذر فتح أحد الملفات للدمج")
                }
                pfd.use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        for (i in 0 until renderer.pageCount) {
                            pageIndex++
                            val page = renderer.openPage(i)
                            try {
                                val targetW = 1400
                                val targetH = (targetW * (page.height.toFloat() / page.width.coerceAtLeast(1))).toInt().coerceAtLeast(100)
                                val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val outInfo = PdfDocument.PageInfo.Builder(page.width.coerceAtLeast(100), page.height.coerceAtLeast(100), pageIndex).create()
                                val outPage = pdfDocument.startPage(outInfo)
                                outPage.canvas.drawBitmap(bmp, null, Rect(0, 0, outInfo.pageWidth, outInfo.pageHeight), paint)
                                pdfDocument.finishPage(outPage)
                                bmp.recycle()
                            } finally {
                                page.close()
                            }
                        }
                    }
                }
            }
            FileOutputStream(stagingFile).use { pdfDocument.writeTo(it) }
            if (!stagingFile.renameTo(outputFile)) throw IllegalStateException("تعذر حفظ الملف المدمج")
            outputFile
        } finally {
            pdfDocument.close()
            if (stagingFile.exists()) stagingFile.delete()
        }
    }

    fun countPdfPages(context: Context, uri: Uri): Int {
        return runCatching {
            val pfd = if (uri.scheme == "file") {
                ParcelFileDescriptor.open(File(uri.path ?: ""), ParcelFileDescriptor.MODE_READ_ONLY)
            } else {
                context.contentResolver.openFileDescriptor(uri, "r")
            } ?: return 0
            pfd.use { fd -> PdfRenderer(fd).use { it.pageCount } }
        }.getOrDefault(0)
    }

    suspend fun exportPdfAsJpegs(
        context: Context,
        uri: Uri,
        title: String
    ): Int = withContext(Dispatchers.IO) {
        val safeFolder = title.replace(Regex("[^a-zA-Z0-9_\\-\\u0600-\\u06FF]"), "_").ifBlank { "document" }
        val pfd = if (uri.scheme == "file") {
            ParcelFileDescriptor.open(File(uri.path ?: ""), ParcelFileDescriptor.MODE_READ_ONLY)
        } else {
            context.contentResolver.openFileDescriptor(uri, "r")
        } ?: return@withContext 0

        var exported = 0
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                for (i in 0 until renderer.pageCount) {
                    val page = renderer.openPage(i)
                    val bmp = try {
                        val targetW = 1600
                        val targetH = (targetW * (page.height.toFloat() / page.width.coerceAtLeast(1))).toInt().coerceAtLeast(100)
                        Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(Color.WHITE)
                            page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    } finally {
                        page.close()
                    }
                    try {
                        val fileName = "${safeFolder}_p${(i + 1).toString().padStart(3, '0')}.jpg"
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            val values = android.content.ContentValues().apply {
                                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                                put(
                                    android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                                    "${android.os.Environment.DIRECTORY_PICTURES}/Otium Scanner/$safeFolder"
                                )
                            }
                            val resolver = context.contentResolver
                            val dest = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                            if (dest != null) {
                                resolver.openOutputStream(dest)?.use { out ->
                                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                                }
                                exported++
                            }
                        } else {
                            @Suppress("DEPRECATION")
                            val dir = File(
                                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES),
                                "Otium Scanner/$safeFolder"
                            ).apply { if (!exists()) mkdirs() }
                            FileOutputStream(File(dir, fileName)).use { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                            }
                            exported++
                        }
                    } finally {
                        bmp.recycle()
                    }
                }
            }
        }
        exported
    }

    suspend fun rebuildPdfWithPageOrder(
        context: Context,
        uri: Uri,
        pageIndices: List<Int>
    ): File = withContext(Dispatchers.IO) {
        if (pageIndices.isEmpty()) throw IllegalArgumentException("يجب بقاء صفحة واحدة على الأقل")
        val pfd = if (uri.scheme == "file") {
            ParcelFileDescriptor.open(File(uri.path ?: ""), ParcelFileDescriptor.MODE_READ_ONLY)
        } else {
            context.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IllegalStateException("تعذر فتح ملف PDF")
        }

        val docsDir = File(context.filesDir, "scans").apply { if (!exists()) mkdirs() }
        val targetFile = if (uri.scheme == "file" && uri.path?.startsWith(docsDir.absolutePath) == true) {
            File(uri.path!!)
        } else {
            val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            File(docsDir, "مستند_معدل_$timeStamp.pdf")
        }
        val stagingFile = File(docsDir, ".${targetFile.name}.partial")
        val pdfDocument = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        try {
            pfd.use { fd ->
                PdfRenderer(fd).use { renderer ->
                    var outNum = 0
                    for (srcIdx in pageIndices) {
                        if (srcIdx !in 0 until renderer.pageCount) continue
                        outNum++
                        val page = renderer.openPage(srcIdx)
                        try {
                            val targetW = 1400
                            val targetH = (targetW * (page.height.toFloat() / page.width.coerceAtLeast(1))).toInt().coerceAtLeast(100)
                            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val info = PdfDocument.PageInfo.Builder(page.width.coerceAtLeast(100), page.height.coerceAtLeast(100), outNum).create()
                            val outPage = pdfDocument.startPage(info)
                            outPage.canvas.drawBitmap(bmp, null, Rect(0, 0, info.pageWidth, info.pageHeight), paint)
                            pdfDocument.finishPage(outPage)
                            bmp.recycle()
                        } finally {
                            page.close()
                        }
                    }
                    if (outNum == 0) throw IllegalStateException("لا توجد صفحات صالحة للحفظ")
                }
            }
            FileOutputStream(stagingFile).use { pdfDocument.writeTo(it) }
            if (targetFile.exists() && targetFile.absolutePath == stagingFile.absolutePath) {
                throw IllegalStateException("مسار حفظ غير صالح")
            }
            if (!stagingFile.renameTo(targetFile)) {
                stagingFile.copyTo(targetFile, overwrite = true)
                stagingFile.delete()
            }
            targetFile
        } finally {
            pdfDocument.close()
            if (stagingFile.exists()) stagingFile.delete()
        }
    }
}
