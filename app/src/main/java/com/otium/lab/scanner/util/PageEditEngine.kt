package com.otium.lab.scanner.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF

/**
 * Pure Android Skia/Canvas editing tools for scanned pages:
 * - Brightness & contrast adjustments ([applyBrightnessContrast])
 * - Sensitive-data redaction boxes ([applyRedactions])
 * - Semi-transparent diagonal watermark stamps ([applyWatermark])
 */
object PageEditEngine {

    data class RedactionBox(
        val leftNorm: Float,
        val topNorm: Float,
        val rightNorm: Float,
        val bottomNorm: Float,
        val color: Int = Color.BLACK
    )

    fun applyBrightnessContrast(
        source: Bitmap,
        brightness: Float = 0f, // -100..100
        contrast: Float = 1f    // 0.5..2.0
    ): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val c = contrast.coerceIn(0.5f, 2.0f)
        val b = brightness.coerceIn(-100f, 100f)
        val translate = (-0.5f * c + 0.5f) * 255f + b
        val matrix = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, translate,
                0f, c, 0f, 0f, translate,
                0f, 0f, c, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        Canvas(out).drawBitmap(source, 0f, 0f, paint)
        return out
    }

    fun applyRedactions(source: Bitmap, boxes: List<RedactionBox>): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        for (box in boxes) {
            paint.color = box.color
            val lNorm = minOf(box.leftNorm, box.rightNorm).coerceIn(0f, 1f)
            val rNorm = maxOf(box.leftNorm, box.rightNorm).coerceIn(0f, 1f)
            val tNorm = minOf(box.topNorm, box.bottomNorm).coerceIn(0f, 1f)
            val bNorm = maxOf(box.topNorm, box.bottomNorm).coerceIn(0f, 1f)
            val rect = RectF(lNorm * w, tNorm * h, rNorm * w, bNorm * h)
            if (rect.right > rect.left && rect.bottom > rect.top) {
                canvas.drawRect(rect, paint)
            }
        }
        return out
    }

    fun applyWatermark(
        source: Bitmap,
        text: String,
        alpha: Int = 55,
        angleDeg: Float = -32f,
        color: Int = Color.DKGRAY
    ): Bitmap {
        val clean = text.trim()
        val out = source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
        if (clean.isEmpty()) return out

        val canvas = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val textSize = (minOf(w, h) * 0.065f).coerceIn(22f, 96f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.alpha = alpha.coerceIn(15, 200)
            this.textSize = textSize
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.save()
        canvas.rotate(angleDeg, w / 2f, h / 2f)
        val stepY = textSize * 3.8f
        val stepX = maxOf(paint.measureText(clean) * 1.45f, w * 0.55f)
        var y = -h * 0.4f
        while (y < h * 1.4f) {
            var x = -w * 0.4f
            while (x < w * 1.4f) {
                canvas.drawText(clean, x, y, paint)
                x += stepX
            }
            y += stepY
        }
        canvas.restore()
        return out
    }
}
