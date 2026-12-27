package com.otium.lab.scanner.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.geometry.Offset
import com.otium.lab.scanner.model.NormalizedQuad
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Pure Kotlin multi-strategy offline document edge detector. */
object DocumentEdgeDetector {
    data class Detection(val quad: NormalizedQuad, val confidence: Float)
    private data class Line(val angle: Int, val rho: Int, val votes: Int)
    private const val MAX_SIDE = 320

    fun detectBytes(jpegBytes: ByteArray): Detection? {
        if (jpegBytes.isEmpty()) return null
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
            if (opts.outWidth < 80 || opts.outHeight < 80) return null
            var sample = 1
            while (max(opts.outWidth, opts.outHeight) / sample > MAX_SIDE * 2) sample *= 2
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, decodeOpts) ?: return null
            try {
                detect(bmp)
            } finally {
                bmp.recycle()
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun detect(source: Bitmap): Detection? {
        DocumentRegionDetector.detect(source)?.let { return it }
        if (source.width < 80 || source.height < 80) return null
        val scale = minOf(1f, MAX_SIDE.toFloat() / max(source.width, source.height))
        val width = (source.width * scale).toInt().coerceAtLeast(2)
        val height = (source.height * scale).toInt().coerceAtLeast(2)
        val thumb = if (scale < 1f) Bitmap.createScaledBitmap(source, width, height, true) else source
        val pixels = IntArray(width * height)
        thumb.getPixels(pixels, 0, width, 0, 0, width, height)
        if (thumb !== source) thumb.recycle()

        val rCh = IntArray(pixels.size) { (pixels[it] shr 16) and 255 }
        val gCh = IntArray(pixels.size) { (pixels[it] shr 8) and 255 }
        val bCh = IntArray(pixels.size) { pixels[it] and 255 }
        val gray = IntArray(pixels.size) { i ->
            (rCh[i] * 77 + gCh[i] * 150 + bCh[i] * 29) shr 8
        }
        val diagonal = hypot(width.toDouble(), height.toDouble()).toInt() + 1
        val stride = diagonal * 2 + 1
        val accumulator = IntArray(180 * stride)
        val cosines = DoubleArray(180) { cos(it * PI / 180.0) }
        val sines = DoubleArray(180) { sin(it * PI / 180.0) }
        var edgeCount = 0
        for (y in 2 until height - 2 step 2) for (x in 2 until width - 2 step 2) {
            val i = y * width + x
            val nw = i - width - 1
            val n = i - width
            val ne = i - width + 1
            val wIdx = i - 1
            val eIdx = i + 1
            val sw = i + width - 1
            val s = i + width
            val se = i + width + 1

            val gxL = gray[ne] + 2 * gray[eIdx] + gray[se] - gray[nw] - 2 * gray[wIdx] - gray[sw]
            val gyL = gray[sw] + 2 * gray[s] + gray[se] - gray[nw] - 2 * gray[n] - gray[ne]
            var bestGx = gxL
            var bestGy = gyL
            var bestMag = abs(gxL) + abs(gyL)

            val gxR = rCh[ne] + 2 * rCh[eIdx] + rCh[se] - rCh[nw] - 2 * rCh[wIdx] - rCh[sw]
            val gyR = rCh[sw] + 2 * rCh[s] + rCh[se] - rCh[nw] - 2 * rCh[n] - rCh[ne]
            val magR = abs(gxR) + abs(gyR)
            if (magR > bestMag) {
                bestGx = gxR; bestGy = gyR; bestMag = magR
            }

            val gxG = gCh[ne] + 2 * gCh[eIdx] + gCh[se] - gCh[nw] - 2 * gCh[wIdx] - gCh[sw]
            val gyG = gCh[sw] + 2 * gCh[s] + gCh[se] - gCh[nw] - 2 * gCh[n] - gCh[ne]
            val magG = abs(gxG) + abs(gyG)
            if (magG > bestMag) {
                bestGx = gxG; bestGy = gyG; bestMag = magG
            }

            val gxB = bCh[ne] + 2 * bCh[eIdx] + bCh[se] - bCh[nw] - 2 * bCh[wIdx] - bCh[sw]
            val gyB = bCh[sw] + 2 * bCh[s] + bCh[se] - bCh[nw] - 2 * bCh[n] - bCh[ne]
            val magB = abs(gxB) + abs(gyB)
            if (magB > bestMag) {
                bestGx = gxB; bestGy = gyB; bestMag = magB
            }

            if (bestMag < 105) continue
            edgeCount++
            val angle = ((atan2(bestGy.toDouble(), bestGx.toDouble()) * 180 / PI).toInt() + 180) % 180
            for (delta in -2..2) {
                val a = (angle + delta + 180) % 180
                val rho = (x * cosines[a] + y * sines[a]).toInt() + diagonal
                accumulator[a * stride + rho]++
            }
        }
        if (edgeCount < 60) return null

        val threshold = max(12, minOf(width, height) / 13)
        val candidates = ArrayList<Line>()
        for (angle in 0 until 180) for (rho in 1 until stride - 1) {
            val votes = accumulator[angle * stride + rho]
            if (votes < threshold || votes < accumulator[angle * stride + rho - 1] ||
                votes < accumulator[angle * stride + rho + 1]) continue
            val vertical = angle <= 35 || angle >= 145
            val horizontal = angle in 55..125
            if (vertical || horizontal) candidates.add(Line(angle, rho - diagonal, votes))
        }
        val vertical = candidates.filter { it.angle <= 35 || it.angle >= 145 }
        val horizontal = candidates.filter { it.angle in 55..125 }
        fun xAt(line: Line, y: Double) = (line.rho - y * sines[line.angle]) / cosines[line.angle]
        fun yAt(line: Line, x: Double) = (line.rho - x * cosines[line.angle]) / sines[line.angle]
        val midX = width / 2.0
        val midY = height / 2.0
        fun side(lines: List<Line>, predicate: (Double) -> Boolean, position: (Line) -> Double): Line? =
            lines.filter { predicate(position(it)) }.maxByOrNull { it.votes }
        val left = side(vertical, { it in width * .04..width * .43 }, { xAt(it, midY) }) ?: return null
        val right = side(vertical, { it in width * .57..width * .96 }, { xAt(it, midY) }) ?: return null
        val top = side(horizontal, { it in height * .04..height * .43 }, { yAt(it, midX) }) ?: return null
        val bottom = side(horizontal, { it in height * .57..height * .96 }, { yAt(it, midX) }) ?: return null

        fun intersection(a: Line, b: Line): Offset? {
            val ax = cosines[a.angle]; val ay = sines[a.angle]
            val bx = cosines[b.angle]; val by = sines[b.angle]
            val determinant = ax * by - ay * bx
            if (abs(determinant) < .2) return null
            val x = (a.rho * by - ay * b.rho) / determinant / width
            val y = (ax * b.rho - a.rho * bx) / determinant / height
            if (x !in 0.0..1.0 || y !in 0.0..1.0) return null
            return Offset(x.toFloat(), y.toFloat())
        }
        val tl = intersection(left, top) ?: return null
        val tr = intersection(right, top) ?: return null
        val br = intersection(right, bottom) ?: return null
        val bl = intersection(left, bottom) ?: return null
        val quad = NormalizedQuad(tl, tr, br, bl)
        if (!quad.isValid()) return null
        val confidence = minOf(left.votes, right.votes, top.votes, bottom.votes)
            .toFloat() / minOf(width, height).coerceAtLeast(1)
        return Detection(quad, confidence.coerceIn(0f, 1f))
    }
}
