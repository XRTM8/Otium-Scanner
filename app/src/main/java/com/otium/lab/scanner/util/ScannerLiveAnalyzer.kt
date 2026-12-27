package com.otium.lab.scanner.util

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

class ScannerLiveAnalyzer(
    private val onDetection: (DocumentEdgeDetector.Detection?, Pair<Int, Int>, Boolean, Boolean) -> Unit
) : ImageAnalysis.Analyzer {
    private var lastAnalysis = 0L

    private fun analyzeFrameQuality(thumb: Bitmap): Pair<Boolean, Boolean> {
        val w = thumb.width
        val h = thumb.height
        val pixels = IntArray(w * h)
        thumb.getPixels(pixels, 0, w, 0, 0, w, h)

        var lapSum = 0.0
        var lapSumSq = 0.0
        var lumaSum = 0L
        var count = 0
        for (y in 1 until h - 1 step 2) {
            val row = y * w
            for (x in 1 until w - 1 step 2) {
                val i = row + x
                val cP = pixels[i]
                val lP = pixels[i - 1]
                val rP = pixels[i + 1]
                val uP = pixels[i - w]
                val dP = pixels[i + w]
                val c = (((cP shr 16) and 255) * 77 + ((cP shr 8) and 255) * 150 + (cP and 255) * 29) shr 8
                val l = (((lP shr 16) and 255) * 77 + ((lP shr 8) and 255) * 150 + (lP and 255) * 29) shr 8
                val r = (((rP shr 16) and 255) * 77 + ((rP shr 8) and 255) * 150 + (rP and 255) * 29) shr 8
                val u = (((uP shr 16) and 255) * 77 + ((uP shr 8) and 255) * 150 + (uP and 255) * 29) shr 8
                val d = (((dP shr 16) and 255) * 77 + ((dP shr 8) and 255) * 150 + (dP and 255) * 29) shr 8
                val lap = (l + r + u + d - 4 * c).toDouble()
                lapSum += lap
                lapSumSq += lap * lap
                lumaSum += c
                count++
            }
        }
        if (count == 0) return true to false
        val mean = lapSum / count
        val variance = (lapSumSq / count) - (mean * mean)
        val avgLuma = lumaSum.toDouble() / count
        return (variance >= 55.0) to (avgLuma < 58.0)
    }

    override fun analyze(proxy: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (now - lastAnalysis < 180L) return
            lastAnalysis = now
            val bitmap = proxy.toBitmap()
            var analysisBmp: Bitmap = bitmap
            try {
                val crop = proxy.cropRect
                val hasCrop = crop.width() > 0 && crop.height() > 0 &&
                    crop.left >= 0 && crop.top >= 0 && crop.right <= bitmap.width && crop.bottom <= bitmap.height &&
                    (crop.width() != bitmap.width || crop.height() != bitmap.height)
                val cropL = if (hasCrop) crop.left else 0
                val cropT = if (hasCrop) crop.top else 0
                val cropW = if (hasCrop) crop.width() else bitmap.width
                val cropH = if (hasCrop) crop.height() else bitmap.height

                val rotation = proxy.imageInfo.rotationDegrees
                val maxSide = maxOf(cropW, cropH)
                val scale = minOf(1f, 320f / maxSide.coerceAtLeast(1))

                if (hasCrop || rotation != 0 || scale < 1f) {
                    val matrix = Matrix().apply {
                        if (scale < 1f) postScale(scale, scale)
                        if (rotation != 0) postRotate(rotation.toFloat())
                    }
                    analysisBmp = Bitmap.createBitmap(bitmap, cropL, cropT, cropW, cropH, matrix, true)
                }

                val (sharp, lowLight) = analyzeFrameQuality(analysisBmp)
                val detection = DocumentEdgeDetector.detect(analysisBmp)
                val frameW = if (rotation == 90 || rotation == 270) cropH else cropW
                val frameH = if (rotation == 90 || rotation == 270) cropW else cropH
                onDetection(detection, frameW to frameH, sharp, lowLight)
            } finally {
                if (analysisBmp !== bitmap) analysisBmp.recycle()
                bitmap.recycle()
            }
        } catch (t: Throwable) {
            Log.w("CameraScanner", "Live page detection failed", t)
        } finally {
            proxy.close()
        }
    }
}
