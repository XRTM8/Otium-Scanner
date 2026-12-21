package com.otium.lab.scanner.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import com.otium.lab.scanner.model.ScanFilter
import java.io.ByteArrayOutputStream

/**
 * Pure image-processing operations for scanned pages.
 * Keeps CV, bitmap encoding, ID-card stitching, and signature stamping
 * completely decoupled from Compose state and Android UI widgets.
 */
object ScanPageProcessor {

    private const val DEFAULT_JPEG_QUALITY = 92
    private const val ID_CARD_PAGE_WIDTH = 1654
    private const val ID_CARD_PAGE_HEIGHT = 2339

    fun compressBitmapToJpeg(bitmap: Bitmap, quality: Int = DEFAULT_JPEG_QUALITY): ByteArray {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        return stream.toByteArray()
    }

    fun processRawPageBytes(
        rawBytes: ByteArray,
        filter: ScanFilter,
        detectEdges: Boolean = true
    ): ByteArray {
        val detection = if (detectEdges) DocumentEdgeDetector.detectBytes(rawBytes) else null
        return if (detection != null) {
            ImageProcessingUtils.warpAndFilter(rawBytes, detection.quad, filter)
        } else {
            ImageProcessingUtils.applyFilter(rawBytes, filter)
        }
    }

    fun stitchIdCard(frontBytes: ByteArray, backBytes: ByteArray): ByteArray? {
        fun processSide(raw: ByteArray): Bitmap? {
            val processed = processRawPageBytes(raw, ScanFilter.MAGIC_COLOR)
            return BitmapFactory.decodeByteArray(processed, 0, processed.size)
        }

        val frontBmp = processSide(frontBytes) ?: return null
        val backBmp = processSide(backBytes) ?: run {
            frontBmp.recycle()
            return null
        }

        val canvasBmp = Bitmap.createBitmap(
            ID_CARD_PAGE_WIDTH,
            ID_CARD_PAGE_HEIGHT,
            Bitmap.Config.ARGB_8888
        )
        return try {
            val canvas = Canvas(canvasBmp)
            canvas.drawColor(Color.WHITE)

            fun drawCentered(bmp: Bitmap, topY: Int, slotH: Int) {
                val maxW = (ID_CARD_PAGE_WIDTH * 0.78f).toInt()
                val maxH = (slotH * 0.84f).toInt()
                val scale = minOf(maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height)
                val dw = (bmp.width * scale).toInt().coerceAtLeast(1)
                val dh = (bmp.height * scale).toInt().coerceAtLeast(1)
                val left = (ID_CARD_PAGE_WIDTH - dw) / 2
                val top = topY + (slotH - dh) / 2
                canvas.drawBitmap(bmp, null, Rect(left, top, left + dw, top + dh), null)
            }

            drawCentered(frontBmp, 80, 1060)
            drawCentered(backBmp, 1180, 1060)
            compressBitmapToJpeg(canvasBmp)
        } finally {
            frontBmp.recycle()
            backBmp.recycle()
            canvasBmp.recycle()
        }
    }

    fun stampSignature(
        pagePath: String,
        signatureBitmap: Bitmap,
        normX: Float = 0.64f,
        normY: Float = 0.80f,
        normW: Float = 0.28f
    ): ByteArray? {
        val pageBmp = BitmapFactory.decodeFile(pagePath) ?: return null
        val mutable = pageBmp.copy(Bitmap.Config.ARGB_8888, true)
        pageBmp.recycle()
        return try {
            val canvas = Canvas(mutable)
            val sigW = (mutable.width * normW.coerceIn(0.10f, 0.70f)).toInt().coerceAtLeast(60)
            val sigH = (sigW * (signatureBitmap.height.toFloat() / signatureBitmap.width.coerceAtLeast(1)))
                .toInt()
                .coerceAtLeast(25)
            val left = (mutable.width * normX).toInt().coerceIn(0, (mutable.width - sigW).coerceAtLeast(0))
            val top = (mutable.height * normY).toInt().coerceIn(0, (mutable.height - sigH).coerceAtLeast(0))
            canvas.drawBitmap(signatureBitmap, null, Rect(left, top, left + sigW, top + sigH), null)
            compressBitmapToJpeg(mutable)
        } finally {
            mutable.recycle()
        }
    }
}
