package com.otium.lab.scanner.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.otium.lab.scanner.model.NormalizedQuad
import com.otium.lab.scanner.model.ScanFilter
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 100% offline pure-Kotlin + Android Skia document processing engine:
 * - Hardware-backed Skia perspective warp (`Matrix.setPolyToPoly`)
 * - Local illumination normalization (`MAGIC_COLOR`, `CLEAN_WHITE`)
 * - Integral-image Sauvola adaptive thresholding (`BLACK_WHITE`)
 * - Projection-profile deskew
 */
object ScanFilterEngine {

    private const val MAX_OUTPUT_DIM = 2480
    private const val SAUVOLA_STRIP_HEIGHT = 128
    private val CLEAN_WHITE_LUT = FloatArray(256) { i ->
        (i / 255f).pow(1.2f) * 255f
    }

    fun estimateTargetDimensions(quad: NormalizedQuad, srcW: Int, srcH: Int): Pair<Int, Int> {
        val tlX = quad.topLeft.x * srcW
        val tlY = quad.topLeft.y * srcH
        val trX = quad.topRight.x * srcW
        val trY = quad.topRight.y * srcH
        val brX = quad.bottomRight.x * srcW
        val brY = quad.bottomRight.y * srcH
        val blX = quad.bottomLeft.x * srcW
        val blY = quad.bottomLeft.y * srcH

        val wTop = hypot((trX - tlX).toDouble(), (trY - tlY).toDouble())
        val wBot = hypot((brX - blX).toDouble(), (brY - blY).toDouble())
        val hLeft = hypot((blX - tlX).toDouble(), (blY - tlY).toDouble())
        val hRight = hypot((brX - trX).toDouble(), (brY - trY).toDouble())

        var w = max(wTop, wBot).roundToInt().coerceAtLeast(100)
        var h = max(hLeft, hRight).roundToInt().coerceAtLeast(100)
        val maxDim = max(w, h)
        if (maxDim > MAX_OUTPUT_DIM) {
            val scale = MAX_OUTPUT_DIM.toFloat() / maxDim.toFloat()
            w = (w * scale).roundToInt().coerceAtLeast(100)
            h = (h * scale).roundToInt().coerceAtLeast(100)
        }
        return w to h
    }

    fun warpPerspective(source: Bitmap, quad: NormalizedQuad): Bitmap {
        val srcW = source.width
        val srcH = source.height
        val (dstW, dstH) = estimateTargetDimensions(quad, srcW, srcH)

        val srcPts = floatArrayOf(
            quad.topLeft.x * srcW, quad.topLeft.y * srcH,
            quad.topRight.x * srcW, quad.topRight.y * srcH,
            quad.bottomRight.x * srcW, quad.bottomRight.y * srcH,
            quad.bottomLeft.x * srcW, quad.bottomLeft.y * srcH
        )
        val dstPts = floatArrayOf(
            0f, 0f,
            dstW.toFloat(), 0f,
            dstW.toFloat(), dstH.toFloat(),
            0f, dstH.toFloat()
        )

        val matrix = Matrix()
        val ok = matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)
        val output = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.WHITE)
        if (ok) {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(source, matrix, paint)
        } else {
            canvas.drawBitmap(source, null, android.graphics.Rect(0, 0, dstW, dstH), null)
        }
        return output
    }

    fun applyFilter(source: Bitmap, filter: ScanFilter): Bitmap {
        return when (filter) {
            ScanFilter.ORIGINAL -> source.copy(Bitmap.Config.ARGB_8888, false)
            ScanFilter.MAGIC_COLOR -> magicColorFilter(source)
            ScanFilter.CLEAN_WHITE -> cleanWhiteFilter(source)
            ScanFilter.BLACK_WHITE -> sauvolaBwFilter(source)
        }
    }

    fun magicColorFilter(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val total = w * h
        if (total == 0) return source.copy(Bitmap.Config.ARGB_8888, false)

        val pixels = IntArray(total)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val (bw, bh, bgR, bgG, bgB) = estimateRgbBackground(pixels, w, h)

        for (y in 0 until h) {
            val rowOff = y * w
            val fy = (y.toFloat() / h) * (bh - 1)
            val y0 = fy.toInt().coerceIn(0, bh - 1)
            val y1 = (y0 + 1).coerceAtMost(bh - 1)
            val ty = fy - y0

            for (x in 0 until w) {
                val fx = (x.toFloat() / w) * (bw - 1)
                val x0 = fx.toInt().coerceIn(0, bw - 1)
                val x1 = (x0 + 1).coerceAtMost(bw - 1)
                val tx = fx - x0

                val i00 = y0 * bw + x0
                val i10 = y0 * bw + x1
                val i01 = y1 * bw + x0
                val i11 = y1 * bw + x1

                val bgr = bilerp(bgR[i00], bgR[i10], bgR[i01], bgR[i11], tx, ty).coerceAtLeast(24f)
                val bgg = bilerp(bgG[i00], bgG[i10], bgG[i01], bgG[i11], tx, ty).coerceAtLeast(24f)
                val bgb = bilerp(bgB[i00], bgB[i10], bgB[i01], bgB[i11], tx, ty).coerceAtLeast(24f)

                val p = pixels[rowOff + x]
                val a = p ushr 24
                val r = ((p shr 16) and 0xFF).toFloat()
                val g = ((p shr 8) and 0xFF).toFloat()
                val b = (p and 0xFF).toFloat()

                val nr = (r * 255f / bgr).coerceIn(0f, 255f)
                val ng = (g * 255f / bgg).coerceIn(0f, 255f)
                val nb = (b * 255f / bgb).coerceIn(0f, 255f)

                val minC = min(nr, min(ng, nb))
                val maxC = max(nr, max(ng, nb))
                val chroma = maxC - minC

                pixels[rowOff + x] = if (minC > 205f && chroma < 30f) {
                    (a shl 24) or 0x00FFFFFF
                } else {
                    val luma = 0.299f * nr + 0.587f * ng + 0.114f * nb
                    // Smooth ink deepening without discontinuities or mid-tone banding
                    val factor = when {
                        luma <= 110f -> 0.85f
                        luma < 185f -> 0.85f + ((luma - 110f) / 75f) * 0.09f
                        luma < 220f -> 0.94f + ((luma - 185f) / 35f) * 0.06f
                        else -> 1f
                    }
                    val contrastLuma = (luma * factor).coerceIn(0f, 255f)
                    val deltaL = contrastLuma - luma
                    val sat = 1.22f
                    val fr = (contrastLuma + (nr - luma) * sat + deltaL * 0.2f).roundToInt().coerceIn(0, 255)
                    val fg = (contrastLuma + (ng - luma) * sat + deltaL * 0.2f).roundToInt().coerceIn(0, 255)
                    val fb = (contrastLuma + (nb - luma) * sat + deltaL * 0.2f).roundToInt().coerceIn(0, 255)
                    (a shl 24) or (fr shl 16) or (fg shl 8) or fb
                }
            }
        }

        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    fun cleanWhiteFilter(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val total = w * h
        if (total == 0) return source.copy(Bitmap.Config.ARGB_8888, false)

        val pixels = IntArray(total)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val luma = IntArray(total) { i ->
            val p = pixels[i]
            (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
        }

        val (bw, bh, bg) = estimateLumaBackground(luma, w, h)
        val norm = IntArray(total)

        for (y in 0 until h) {
            val rowOff = y * w
            val fy = (y.toFloat() / h) * (bh - 1)
            val y0 = fy.toInt().coerceIn(0, bh - 1)
            val y1 = (y0 + 1).coerceAtMost(bh - 1)
            val ty = fy - y0
            for (x in 0 until w) {
                val fx = (x.toFloat() / w) * (bw - 1)
                val x0 = fx.toInt().coerceIn(0, bw - 1)
                val x1 = (x0 + 1).coerceAtMost(bw - 1)
                val tx = fx - x0
                val localBg = bilerp(
                    bg[y0 * bw + x0], bg[y0 * bw + x1],
                    bg[y1 * bw + x0], bg[y1 * bw + x1], tx, ty
                ).coerceAtLeast(24f)
                norm[rowOff + x] = (luma[rowOff + x] * 255f / localBg).roundToInt().coerceIn(0, 255)
            }
        }

        val whiteCut = 205f
        val blackCut = 55f
        val sharpAmount = 0.30f

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                val idx = rowOff + x
                val center = norm[idx].toFloat()
                val sharpened = if (x in 1 until (w - 1) && y in 1 until (h - 1)) {
                    val avg = (norm[idx - w] + norm[idx + w] + norm[idx - 1] + norm[idx + 1]) * 0.25f
                    (center + sharpAmount * (center - avg)).coerceIn(0f, 255f)
                } else {
                    center
                }

                val v = when {
                    sharpened >= whiteCut -> 255
                    sharpened <= blackCut -> (sharpened * 0.55f).roundToInt().coerceIn(0, 255)
                    else -> {
                        val lutIdx = (((sharpened - blackCut) / (whiteCut - blackCut)) * 255f)
                            .roundToInt()
                            .coerceIn(0, 255)
                        CLEAN_WHITE_LUT[lutIdx].roundToInt().coerceIn(0, 255)
                    }
                }
                val a = pixels[idx] ushr 24
                pixels[idx] = (a shl 24) or (v shl 16) or (v shl 8) or v
            }
        }

        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Integral-image Sauvola adaptive thresholding with soft anti-aliased transition band.
     * Eliminates heavy shadows while keeping Arabic & Latin strokes razor-sharp.
     */
    fun sauvolaBwFilter(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val total = w * h
        if (total == 0) return source.copy(Bitmap.Config.ARGB_8888, false)

        val pixels = IntArray(total)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val luma = IntArray(total) { i ->
            val p = pixels[i]
            (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
        }

        // Illumination normalization in-place so severe shadow gradients don't skew local variance
        val (bw, bh, bg) = estimateLumaBackground(luma, w, h)
        for (y in 0 until h) {
            val rowOff = y * w
            val fy = (y.toFloat() / h) * (bh - 1)
            val y0 = fy.toInt().coerceIn(0, bh - 1)
            val y1 = (y0 + 1).coerceAtMost(bh - 1)
            val ty = fy - y0
            for (x in 0 until w) {
                val fx = (x.toFloat() / w) * (bw - 1)
                val x0 = fx.toInt().coerceIn(0, bw - 1)
                val x1 = (x0 + 1).coerceAtMost(bw - 1)
                val tx = fx - x0
                val localBg = bilerp(
                    bg[y0 * bw + x0], bg[y0 * bw + x1],
                    bg[y1 * bw + x0], bg[y1 * bw + x1], tx, ty
                ).coerceAtLeast(24f)
                luma[rowOff + x] = (luma[rowOff + x] * 255f / localBg).roundToInt().coerceIn(0, 255)
            }
        }

        // Strip-based 2D integral images (stride = w + 1) to cut peak heap by ~80%
        val radius = (min(w, h) / 40).coerceIn(10, 28)
        val k = 0.18
        val stride = w + 1
        val maxStripBufRows = min(h, SAUVOLA_STRIP_HEIGHT + 2 * radius) + 1
        val sum = LongArray(stride * maxStripBufRows)
        val sumSq = LongArray(stride * maxStripBufRows)

        var stripStart = 0
        while (stripStart < h) {
            val stripEnd = min(h, stripStart + SAUVOLA_STRIP_HEIGHT)
            val bufTop = max(0, stripStart - radius)
            val bufBot = min(h, stripEnd + radius)
            val bufRows = bufBot - bufTop

            // Build integral images for rows [bufTop, bufBot)
            for (by in 1..bufRows) {
                var rowSum = 0L
                var rowSq = 0L
                val srcOff = (bufTop + by - 1) * w
                val dstOff = by * stride
                val prevOff = (by - 1) * stride
                for (x in 1..w) {
                    val v = luma[srcOff + x - 1].toLong()
                    rowSum += v
                    rowSq += v * v
                    sum[dstOff + x] = sum[prevOff + x] + rowSum
                    sumSq[dstOff + x] = sumSq[prevOff + x] + rowSq
                }
            }

            for (y in stripStart until stripEnd) {
                val y0 = max(0, y - radius)
                val y1 = min(h - 1, y + radius)
                val r0 = (y0 - bufTop) * stride
                val r1 = (y1 + 1 - bufTop) * stride
                val rowOff = y * w
                for (x in 0 until w) {
                    val x0 = max(0, x - radius)
                    val x1 = min(w - 1, x + radius)
                    val count = ((x1 - x0 + 1) * (y1 - y0 + 1)).toDouble()

                    val s = (sum[r1 + x1 + 1] - sum[r1 + x0] - sum[r0 + x1 + 1] + sum[r0 + x0]).toDouble()
                    val sq = (sumSq[r1 + x1 + 1] - sumSq[r1 + x0] - sumSq[r0 + x1 + 1] + sumSq[r0 + x0]).toDouble()

                    val mean = s / count
                    val variance = max(0.0, (sq / count) - mean * mean)
                    val stdDev = sqrt(variance)

                    // Sauvola threshold clamped to avoid turning blank paper into noise
                    val thresh = (mean * (1.0 + k * (stdDev / 128.0 - 1.0))).coerceIn(85.0, 225.0)
                    val valF = luma[rowOff + x].toDouble()

                    // Soft 18-level transition band for crisp anti-aliased edges
                    val v = when {
                        valF >= thresh + 10.0 -> 255
                        valF <= thresh - 10.0 -> 0
                        else -> (((valF - (thresh - 10.0)) / 20.0) * 255.0).roundToInt().coerceIn(0, 255)
                    }
                    val a = pixels[rowOff + x] ushr 24
                    pixels[rowOff + x] = (a shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
            stripStart = stripEnd
        }

        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Estimates residual text-line tilt in [-6, +6] degrees using horizontal
     * projection profile variance, then rotates with white paper fill.
     */
    fun deskewBitmap(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 120 || h < 120) return source.copy(Bitmap.Config.ARGB_8888, false)

        val scale = (320f / max(w, h)).coerceAtMost(1f)
        val sw = (w * scale).roundToInt().coerceAtLeast(40)
        val sh = (h * scale).roundToInt().coerceAtLeast(40)
        val thumb = Bitmap.createScaledBitmap(source, sw, sh, false)
        val px = IntArray(sw * sh)
        thumb.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (thumb !== source) thumb.recycle()

        val dark = BooleanArray(sw * sh) { i ->
            val p = px[i]
            val luma = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
            luma < 140
        }

        var bestAngle = 0f
        var bestScore = -1.0
        val cx = sw * 0.5f
        val cy = sh * 0.5f

        for (step in -12..12) {
            val deg = step * 0.5f
            val rad = Math.toRadians(deg.toDouble())
            val sinA = sin(rad).toFloat()
            val cosA = cos(rad).toFloat()
            val rowSums = IntArray(sh)
            for (y in (sh / 8) until (sh * 7 / 8)) {
                val rowOff = y * sw
                for (x in (sw / 8) until (sw * 7 / 8)) {
                    if (dark[rowOff + x]) {
                        val ry = ((x - cx) * sinA + (y - cy) * cosA + cy).roundToInt()
                        if (ry in 0 until sh) rowSums[ry]++
                    }
                }
            }
            var sum = 0.0
            for (v in rowSums) sum += v
            val mean = sum / sh
            var variance = 0.0
            for (v in rowSums) {
                val d = v - mean
                variance += d * d
            }
            if (variance > bestScore) {
                bestScore = variance
                bestAngle = deg
            }
        }

        if (kotlin.math.abs(bestAngle) < 0.4f) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val matrix = Matrix().apply {
            postRotate(-bestAngle, w * 0.5f, h * 0.5f)
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return out
    }

    private data class RgbBg(val bw: Int, val bh: Int, val r: FloatArray, val g: FloatArray, val b: FloatArray)
    private data class LumaBg(val bw: Int, val bh: Int, val luma: FloatArray)

    private fun downscaleDims(w: Int, h: Int): Pair<Int, Int> {
        val scale = (140f / max(w, h)).coerceAtMost(1f)
        val bw = (w * scale).roundToInt().coerceAtLeast(4)
        val bh = (h * scale).roundToInt().coerceAtLeast(4)
        return bw to bh
    }

    private fun estimateLumaBackground(luma: IntArray, w: Int, h: Int): LumaBg {
        val (bw, bh) = downscaleDims(w, h)
        val grid = FloatArray(bw * bh)
        for (by in 0 until bh) {
            val sy = (by * h / bh).coerceAtMost(h - 1)
            for (bx in 0 until bw) {
                val sx = (bx * w / bw).coerceAtMost(w - 1)
                grid[by * bw + bx] = luma[sy * w + sx].toFloat()
            }
        }
        val dilated = separableMaxFilter(grid, bw, bh, 5)
        val smoothed = separableBoxBlur(dilated, bw, bh, 5)
        return LumaBg(bw, bh, smoothed)
    }

    private fun estimateRgbBackground(pixels: IntArray, w: Int, h: Int): RgbBg {
        val (bw, bh) = downscaleDims(w, h)
        val rGrid = FloatArray(bw * bh)
        val gGrid = FloatArray(bw * bh)
        val bGrid = FloatArray(bw * bh)
        for (by in 0 until bh) {
            val sy = (by * h / bh).coerceAtMost(h - 1)
            for (bx in 0 until bw) {
                val sx = (bx * w / bw).coerceAtMost(w - 1)
                val p = pixels[sy * w + sx]
                val idx = by * bw + bx
                rGrid[idx] = ((p shr 16) and 0xFF).toFloat()
                gGrid[idx] = ((p shr 8) and 0xFF).toFloat()
                bGrid[idx] = (p and 0xFF).toFloat()
            }
        }
        return RgbBg(
            bw = bw,
            bh = bh,
            r = separableBoxBlur(separableMaxFilter(rGrid, bw, bh, 5), bw, bh, 5),
            g = separableBoxBlur(separableMaxFilter(gGrid, bw, bh, 5), bw, bh, 5),
            b = separableBoxBlur(separableMaxFilter(bGrid, bw, bh, 5), bw, bh, 5)
        )
    }

    private fun separableMaxFilter(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val horiz = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                var m = 0f
                for (xx in x0..x1) m = max(m, src[row + xx])
                horiz[row + x] = m
            }
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            for (x in 0 until w) {
                var m = 0f
                for (yy in y0..y1) m = max(m, horiz[yy * w + x])
                out[y * w + x] = m
            }
        }
        return out
    }

    private fun separableBoxBlur(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val horiz = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                var sum = 0f
                for (xx in x0..x1) sum += src[row + xx]
                horiz[row + x] = sum / (x1 - x0 + 1)
            }
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            val count = (y1 - y0 + 1).toFloat()
            for (x in 0 until w) {
                var sum = 0f
                for (yy in y0..y1) sum += horiz[yy * w + x]
                out[y * w + x] = sum / count
            }
        }
        return out
    }

    private fun bilerp(v00: Float, v10: Float, v01: Float, v11: Float, tx: Float, ty: Float): Float {
        val top = v00 * (1f - tx) + v10 * tx
        val bot = v01 * (1f - tx) + v11 * tx
        return top * (1f - ty) + bot * ty
    }
}
