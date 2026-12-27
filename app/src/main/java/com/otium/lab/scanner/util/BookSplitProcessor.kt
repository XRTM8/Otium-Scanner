package com.otium.lab.scanner.util

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin book spread splitter and curved-page dewarper.
 *
 * 1. Detects the vertical spine gutter in an open two-page spread photo using
 *    smoothed vertical luminance projection over the central band (36%..64%).
 * 2. Splits the spread into left and right pages with a small gutter trim.
 * 3. Compensates vertical spine curvature near the gutter edge and normalizes
 *    the dark spine shadow smoothly without washing out ink.
 */
object BookSplitProcessor {

    data class SplitResult(
        val leftPage: Bitmap,
        val rightPage: Bitmap,
        val gutterXRatio: Float
    )

    /**
     * Finds the x-coordinate of the vertical book spine gutter.
     * Searches within `[0.36 * width, 0.64 * width]` for the lowest smoothed column luminance.
     */
    fun detectGutterX(bitmap: Bitmap): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return w / 2

        val stepX = (w / 320).coerceAtLeast(1)
        val stepY = (h / 180).coerceAtLeast(1)
        val minX = (w * 0.36f).roundToInt().coerceIn(0, w - 1)
        val maxX = (w * 0.64f).roundToInt().coerceIn(minX, w - 1)

        val sampledWidth = ((maxX - minX) / stepX) + 1
        val colSums = FloatArray(sampledWidth)
        val rowBuffer = IntArray(w)

        var sampledRows = 0
        val yStart = (h * 0.08f).roundToInt()
        val yEnd = (h * 0.92f).roundToInt().coerceAtLeast(yStart + 1)

        var y = yStart
        while (y < yEnd) {
            bitmap.getPixels(rowBuffer, 0, w, 0, y, w, 1)
            for (i in 0 until sampledWidth) {
                val x = (minX + i * stepX).coerceAtMost(w - 1)
                val px = rowBuffer[x]
                val luma = 0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)
                colSums[i] += luma
            }
            sampledRows++
            y += stepY
        }

        if (sampledRows == 0) return w / 2

        // Smooth with radius-4 box filter and add a slight prior toward exact center
        val radius = 4.coerceAtMost(sampledWidth / 2)
        var bestIdx = sampledWidth / 2
        var bestScore = Float.MAX_VALUE
        val center = sampledWidth / 2f

        for (i in 0 until sampledWidth) {
            val from = (i - radius).coerceAtLeast(0)
            val to = (i + radius).coerceAtMost(sampledWidth - 1)
            var sum = 0f
            for (j in from..to) sum += colSums[j]
            val meanLuma = sum / ((to - from + 1) * sampledRows)
            val distPenalty = abs(i - center) / sampledWidth.toFloat() * 18f
            val score = meanLuma + distPenalty
            if (score < bestScore) {
                bestScore = score
                bestIdx = i
            }
        }

        return (minX + bestIdx * stepX).coerceIn(w / 4, (w * 3) / 4)
    }

    /**
     * Splits an open two-page book spread into two individual pages.
     * Applies gentle dewarping and spine-shadow lifting to both pages when [applyDewarp] is true.
     */
    fun splitBookSpread(
        source: Bitmap,
        applyDewarp: Boolean = true,
        trimRatio: Float = 0.012f
    ): SplitResult {
        val w = source.width
        val h = source.height
        val gutterX = detectGutterX(source)
        val trimPx = (w * trimRatio).roundToInt().coerceAtLeast(0)

        val leftW = (gutterX - trimPx).coerceIn(1, w)
        val rightStart = (gutterX + trimPx).coerceIn(0, w - 1)
        val rightW = (w - rightStart).coerceIn(1, w - rightStart)

        val rawLeft = Bitmap.createBitmap(source, 0, 0, leftW, h)
        val rawRight = Bitmap.createBitmap(source, rightStart, 0, rightW, h)

        return if (applyDewarp) {
            val leftDewarped = dewarpBookPage(rawLeft, isLeftPage = true)
            val rightDewarped = dewarpBookPage(rawRight, isLeftPage = false)
            if (leftDewarped !== rawLeft) rawLeft.recycle()
            if (rightDewarped !== rawRight) rawRight.recycle()
            SplitResult(
                leftPage = leftDewarped,
                rightPage = rightDewarped,
                gutterXRatio = gutterX.toFloat() / w.coerceAtLeast(1)
            )
        } else {
            SplitResult(
                leftPage = rawLeft,
                rightPage = rawRight,
                gutterXRatio = gutterX.toFloat() / w.coerceAtLeast(1)
            )
        }
    }

    /**
     * Smoothly flattens vertical book-spine curvature and lifts dark shadow near the binding edge.
     * Uses bilinear-free fast pixel mapping with zero unbounded allocations.
     */
    fun dewarpBookPage(
        page: Bitmap,
        isLeftPage: Boolean,
        curveStrength: Float = 0.032f,
        shadowLift: Float = 0.24f
    ): Bitmap {
        val w = page.width
        val h = page.height
        if (w < 16 || h < 16) return page

        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        page.getPixels(src, 0, w, 0, 0, w, h)

        val halfH = h / 2f
        val wf = (w - 1).coerceAtLeast(1).toFloat()

        // Precompute per-column spine proximity weight, vertical scale shift, and shadow gain
        val vertScale = FloatArray(w)
        val gain = FloatArray(w)
        for (x in 0 until w) {
            val distFromSpine = if (isLeftPage) (wf - x) / wf else x / wf // 0 at spine, 1 at outer edge
            val spineInfluence = (1f - (distFromSpine / 0.35f)).coerceIn(0f, 1f)
            val smoothCurve = spineInfluence * spineInfluence * (3f - 2f * spineInfluence)
            vertScale[x] = 1f + curveStrength * smoothCurve
            gain[x] = 1f + shadowLift * smoothCurve
        }

        for (y in 0 until h) {
            val centeredY = y - halfH
            val rowOffset = y * w
            for (x in 0 until w) {
                val srcY = (halfH + centeredY / vertScale[x]).roundToInt().coerceIn(0, h - 1)
                val px = src[srcY * w + x]
                val g = gain[x]
                if (g > 1.001f) {
                    val r = (Color.red(px) * g).roundToInt().coerceIn(0, 255)
                    val gr = (Color.green(px) * g).roundToInt().coerceIn(0, 255)
                    val b = (Color.blue(px) * g).roundToInt().coerceIn(0, 255)
                    dst[rowOffset + x] = Color.rgb(r, gr, b)
                } else {
                    dst[rowOffset + x] = px
                }
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return out
    }
}
