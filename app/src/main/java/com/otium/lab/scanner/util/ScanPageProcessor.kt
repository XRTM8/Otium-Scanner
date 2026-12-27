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
    private const val MAX_STAMP_DIM = 2480

    private fun decodeSampledFile(path: String, maxDim: Int): Bitmap? {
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
        normW: Float = 0.28f,
        rotationDeg: Float = 0f
    ): ByteArray? {
        val pageBmp = decodeSampledFile(pagePath, MAX_STAMP_DIM) ?: return null
        val mutable = pageBmp.copy(Bitmap.Config.ARGB_8888, true) ?: run {
            pageBmp.recycle()
            return null
        }
        pageBmp.recycle()
        return try {
            val canvas = Canvas(mutable)
            val sigW = (mutable.width * normW.coerceIn(0.10f, 0.75f)).toInt().coerceAtLeast(60)
            val sigH = (sigW * (signatureBitmap.height.toFloat() / signatureBitmap.width.coerceAtLeast(1)))
                .toInt()
                .coerceAtLeast(25)
            val left = (mutable.width * normX).toInt().coerceIn(0, (mutable.width - sigW).coerceAtLeast(0))
            val top = (mutable.height * normY).toInt().coerceIn(0, (mutable.height - sigH).coerceAtLeast(0))
            val dst = Rect(left, top, left + sigW, top + sigH)
            if (kotlin.math.abs(rotationDeg) > 0.2f) {
                canvas.save()
                canvas.rotate(rotationDeg, dst.exactCenterX(), dst.exactCenterY())
                canvas.drawBitmap(signatureBitmap, null, dst, null)
                canvas.restore()
            } else {
                canvas.drawBitmap(signatureBitmap, null, dst, null)
            }
            compressBitmapToJpeg(mutable)
        } finally {
            mutable.recycle()
        }
    }
}
