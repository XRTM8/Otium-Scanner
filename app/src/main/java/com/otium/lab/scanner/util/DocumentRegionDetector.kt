package com.otium.lab.scanner.util

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import com.otium.lab.scanner.model.NormalizedQuad
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Multi-cue connected-region document detector:
 * Uses 5x5 Gaussian smoothing, border desk color/chroma estimation,
 * local mean shadow compensation, and Otsu luminance segmentation.
 */
object DocumentRegionDetector {
    fun detect(source: Bitmap): DocumentEdgeDetector.Detection? {
        if (source.width < 80 || source.height < 80) return null
        val scale = minOf(1f, 320f / max(source.width, source.height))
        val width = (source.width * scale).toInt().coerceAtLeast(2)
        val height = (source.height * scale).toInt().coerceAtLeast(2)
        val thumb = if (scale < 1f) Bitmap.createScaledBitmap(source, width, height, true) else source
        val pixels = IntArray(width * height)
        thumb.getPixels(pixels, 0, width, 0, 0, width, height)
        if (thumb !== source) thumb.recycle()

        val total = width * height
        val rBuf = FloatArray(total)
        val gBuf = FloatArray(total)
        val bBuf = FloatArray(total)
        val luma = FloatArray(total)
        val histogram = IntArray(256)

        for (i in 0 until total) {
            val p = pixels[i]
            val r = ((p shr 16) and 255).toFloat()
            val g = ((p shr 8) and 255).toFloat()
            val b = (p and 255).toFloat()
            rBuf[i] = r
            gBuf[i] = g
            bBuf[i] = b
            val l = 0.299f * r + 0.587f * g + 0.114f * b
            luma[i] = l
            histogram[l.toInt().coerceIn(0, 255)]++
        }

        val smooth = gaussianBlur5x5(luma, width, height)
        val marginX = (width / 24).coerceAtLeast(2)
        val marginY = (height / 24).coerceAtLeast(2)
        var borderCount = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (x < marginX || x >= width - marginX || y < marginY || y >= height - marginY) {
                    borderCount++
                }
            }
        }
        val borderR = FloatArray(borderCount)
        val borderG = FloatArray(borderCount)
        val borderB = FloatArray(borderCount)
        val borderL = FloatArray(borderCount)
        var bIdx = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                if (x < marginX || x >= width - marginX || y < marginY || y >= height - marginY) {
                    val i = y * width + x
                    borderR[bIdx] = rBuf[i]
                    borderG[bIdx] = gBuf[i]
                    borderB[bIdx] = bBuf[i]
                    borderL[bIdx] = smooth[i]
                    bIdx++
                }
            }
        }

        val bgR = median(borderR)
        val bgG = median(borderG)
        val bgB = median(borderB)
        val bgL = median(borderL)
        val bgChroma = max(bgR, max(bgG, bgB)) - min(bgR, min(bgG, bgB))

        val localMean = boxBlurSeparable(smooth, width, height, (min(width, height) / 14).coerceIn(10, 26))
        val otsu = otsuThreshold(histogram, total)?.toFloat() ?: (bgL + 18f)

        val mask = BooleanArray(total) { i ->
            val colorDist = (abs(rBuf[i] - bgR) + abs(gBuf[i] - bgG) + abs(bBuf[i] - bgB)) / 3f
            val chroma = max(rBuf[i], max(gBuf[i], bBuf[i])) - min(rBuf[i], min(gBuf[i], bBuf[i]))
            val neutralPaperOnWarmDesk = (bgChroma - chroma) > 14f && smooth[i] > bgL - 12f
            val brighterThanBg = smooth[i] > min(bgL + 16f, otsu)
            val locallyBright = smooth[i] >= localMean[i] * 0.90f && colorDist > 20f
            brighterThanBg || locallyBright || neutralPaperOnWarmDesk
        }

        val visited = BooleanArray(total)
        val queue = IntArray(total)
        var best: Component? = null

        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            val component = Component(width, height)
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                component.add(x, y)
                if (x > 0) visit(index - 1, mask, visited, queue, tail)?.let { tail = it }
                if (x + 1 < width) visit(index + 1, mask, visited, queue, tail)?.let { tail = it }
                if (y > 0) visit(index - width, mask, visited, queue, tail)?.let { tail = it }
                if (y + 1 < height) visit(index + width, mask, visited, queue, tail)?.let { tail = it }
            }
            if (component.isCandidate() && (best == null || component.score() > best.score())) {
                best = component
            }
        }
        return best?.detection()
    }

    private fun visit(index: Int, mask: BooleanArray, visited: BooleanArray, queue: IntArray, tail: Int): Int? {
        if (!mask[index] || visited[index]) return null
        visited[index] = true
        queue[tail] = index
        return tail + 1
    }

    private fun gaussianBlur5x5(src: FloatArray, w: Int, h: Int): FloatArray {
        val k = floatArrayOf(1f, 4f, 6f, 4f, 1f)
        val tmp = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sum = 0f
                for (ki in 0..4) {
                    val sx = (x + ki - 2).coerceIn(0, w - 1)
                    sum += src[row + sx] * k[ki]
                }
                tmp[row + x] = sum / 16f
            }
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0f
                for (ki in 0..4) {
                    val sy = (y + ki - 2).coerceIn(0, h - 1)
                    sum += tmp[sy * w + x] * k[ki]
                }
                out[y * w + x] = sum / 16f
            }
        }
        return out
    }

    private fun boxBlurSeparable(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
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
            val cnt = (y1 - y0 + 1).toFloat()
            for (x in 0 until w) {
                var sum = 0f
                for (yy in y0..y1) sum += horiz[yy * w + x]
                out[y * w + x] = sum / cnt
            }
        }
        return out
    }

    private fun median(vals: FloatArray): Float {
        if (vals.isEmpty()) return 128f
        vals.sort()
        return vals[vals.size / 2]
    }

    private fun otsuThreshold(histogram: IntArray, count: Int): Int? {
        val total = histogram.indices.sumOf { it.toLong() * histogram[it] }
        var lowCount = 0
        var lowTotal = 0L
        var bestVariance = 0.0
        var bestThreshold = 0
        for (level in histogram.indices) {
            lowCount += histogram[level]
            lowTotal += level.toLong() * histogram[level]
            val highCount = count - lowCount
            if (lowCount == 0 || highCount == 0) continue
            val difference = lowTotal.toDouble() / lowCount - (total - lowTotal).toDouble() / highCount
            val variance = lowCount.toDouble() * highCount * difference * difference
            if (variance > bestVariance) {
                bestVariance = variance
                bestThreshold = level
            }
        }
        return if (bestVariance > count.toDouble() * count * 100) bestThreshold else null
    }

    private class Component(private val width: Int, private val height: Int) {
        private val total = width * height
        private var count = 0
        private var minX = width
        private var maxX = 0
        private var minY = height
        private var maxY = 0
        private var borders = 0
        private val extremes = arrayOfNulls<Offset>(4)
        private val scores = floatArrayOf(
            Float.MAX_VALUE, Float.NEGATIVE_INFINITY,
            Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
        )

        fun add(x: Int, y: Int) {
            count++
            minX = minOf(minX, x); maxX = maxOf(maxX, x)
            minY = minOf(minY, y); maxY = maxOf(maxY, y)
            if (x == 0) borders = borders or 1
            if (x == width - 1) borders = borders or 2
            if (y == 0) borders = borders or 4
            if (y == height - 1) borders = borders or 8
            val nx = x.toFloat() / width
            val ny = y.toFloat() / height
            val values = floatArrayOf(nx + ny, nx - ny, nx + ny, ny - nx)
            for (i in 0..3) {
                if ((i == 0 && values[i] < scores[i]) || (i != 0 && values[i] > scores[i])) {
                    scores[i] = values[i]
                    extremes[i] = Offset(nx, ny)
                }
            }
        }

        fun isCandidate(): Boolean {
            if (count < total * .10 || count > total * .88) return false
            if (maxX - minX < width * .25 || maxY - minY < height * .25) return false
            if (Integer.bitCount(borders) >= 3) return false
            val quad = quad() ?: return false
            if (!quad.isValid()) return false
            val boxArea = (maxX - minX) * (maxY - minY)
            return boxArea > 0 && count.toFloat() / boxArea > .45f
        }

        fun score(): Float {
            val centerX = (minX + maxX) / 2f / width
            val centerY = (minY + maxY) / 2f / height
            return count * (1f - .5f * (abs(centerX - .5f) + abs(centerY - .5f)))
        }

        fun detection(): DocumentEdgeDetector.Detection? {
            val quad = quad() ?: return null
            return DocumentEdgeDetector.Detection(quad, (count.toFloat() / total).coerceIn(0f, 1f))
        }

        private fun quad(): NormalizedQuad? {
            val tl = extremes[0] ?: return null
            val tr = extremes[1] ?: return null
            val br = extremes[2] ?: return null
            val bl = extremes[3] ?: return null
            return NormalizedQuad(tl, tr, br, bl)
        }
    }
}
