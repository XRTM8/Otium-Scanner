package com.otium.lab.scanner.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.camera.core.ImageProxy
import com.otium.lab.scanner.model.NormalizedQuad
import com.otium.lab.scanner.model.ScanFilter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

object ImageProcessingUtils {

    private const val TAG = "ImageProcessingUtils"
    private const val DEFAULT_MAX_DIM = 4096
    private const val MAX_INPUT_BYTES = 32 * 1024 * 1024
    private const val JPEG_QUALITY = 95

    private fun readBytesBounded(input: java.io.InputStream, maxBytes: Int = MAX_INPUT_BYTES): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                Log.w(TAG, "Input image stream exceeded $maxBytes bytes limit")
                return null
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    fun processImageProxy(imageProxy: ImageProxy, targetMaxDim: Int = DEFAULT_MAX_DIM): ByteArray? {
        return try {
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            val format = imageProxy.format

            val rawBytes = if (format == ImageFormat.JPEG && imageProxy.planes.isNotEmpty()) {
                val buffer = imageProxy.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                bytes
            } else {
                val bmp = imageProxy.toBitmap()
                val stream = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, stream)
                bmp.recycle()
                stream.toByteArray()
            }

            val sampledBitmap = decodeSampledBitmap(rawBytes, targetMaxDim) ?: return null
            val viewportBitmap = cropToViewPort(
                sampledBitmap, imageProxy.cropRect, imageProxy.width, imageProxy.height
            )
            if (viewportBitmap !== sampledBitmap) sampledBitmap.recycle()
            val finalBitmap = if (rotationDegrees != 0) {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                val rotated = Bitmap.createBitmap(viewportBitmap, 0, 0, viewportBitmap.width, viewportBitmap.height, matrix, true)
                if (rotated !== viewportBitmap) viewportBitmap.recycle()
                rotated
            } else {
                viewportBitmap
            }

            compressToJpeg(finalBitmap, JPEG_QUALITY).also { finalBitmap.recycle() }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to process captured image", t)
            null
        } finally {
            runCatching { imageProxy.close() }
        }
    }

    fun processUriImage(context: Context, uri: Uri, targetMaxDim: Int = DEFAULT_MAX_DIM): ByteArray? {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { readBytesBounded(it) } ?: return null
            val sampledBitmap = decodeSampledBitmap(bytes, targetMaxDim) ?: return null

            val orientation = runCatching {
                val exif = ExifInterface(ByteArrayInputStream(bytes))
                exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val matrix = Matrix()
            var needsTransform = true
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                    matrix.setRotate(180f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
                else -> needsTransform = false
            }

            val finalBitmap = if (needsTransform) {
                val transformed = Bitmap.createBitmap(sampledBitmap, 0, 0, sampledBitmap.width, sampledBitmap.height, matrix, true)
                if (transformed !== sampledBitmap) sampledBitmap.recycle()
                transformed
            } else {
                sampledBitmap
            }

            compressToJpeg(finalBitmap, JPEG_QUALITY).also { finalBitmap.recycle() }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to process URI image", t)
            null
        }
    }

    fun decodeSampledBitmap(data: ByteArray, targetMaxDim: Int = DEFAULT_MAX_DIM): Bitmap? {
        if (data.isEmpty()) return null
        return try {
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, boundsOptions)

            val width = boundsOptions.outWidth
            val height = boundsOptions.outHeight
            if (width <= 0 || height <= 0) return null

            var inSampleSize = 1
            val maxDim = maxOf(width, height)
            while (maxDim / inSampleSize > targetMaxDim) inSampleSize *= 2

            val decodeOptions = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(data, 0, data.size, decodeOptions)
        } catch (t: Throwable) {
            Log.e(TAG, "Bitmap decoding OOM or error", t)
            null
        }
    }

    fun cropToViewPort(bitmap: Bitmap, rect: Rect, sourceWidth: Int, sourceHeight: Int): Bitmap {
        if (sourceWidth <= 0 || sourceHeight <= 0 || rect.isEmpty) return bitmap
        val left = (rect.left.toLong() * bitmap.width / sourceWidth).toInt().coerceIn(0, bitmap.width - 1)
        val top = (rect.top.toLong() * bitmap.height / sourceHeight).toInt().coerceIn(0, bitmap.height - 1)
        val right = (rect.right.toLong() * bitmap.width / sourceWidth).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = (rect.bottom.toLong() * bitmap.height / sourceHeight).toInt().coerceIn(top + 1, bitmap.height)
        if (left == 0 && top == 0 && right == bitmap.width && bottom == bitmap.height) return bitmap
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    }

    fun warpDocument(rawBytes: ByteArray, quad: NormalizedQuad): ByteArray {
        val source = decodeSampledBitmap(rawBytes, DEFAULT_MAX_DIM) ?: return rawBytes
        return try {
            val warped = ScanFilterEngine.warpPerspective(source, quad)
            compressToJpeg(warped, 92).also { warped.recycle() }
        } finally {
            source.recycle()
        }
    }

    fun warpAndFilter(rawBytes: ByteArray, quad: NormalizedQuad, filter: ScanFilter): ByteArray {
        val source = decodeSampledBitmap(rawBytes, DEFAULT_MAX_DIM) ?: return rawBytes
        val warped = try {
            ScanFilterEngine.warpPerspective(source, quad)
        } finally {
            source.recycle()
        }
        if (filter == ScanFilter.ORIGINAL) {
            return compressToJpeg(warped, 92).also { warped.recycle() }
        }
        val filtered = try {
            ScanFilterEngine.applyFilter(warped, filter)
        } finally {
            warped.recycle()
        }
        return compressToJpeg(filtered, 92).also { filtered.recycle() }
    }

    fun applyFilter(rawBytes: ByteArray, filter: ScanFilter): ByteArray {
        if (filter == ScanFilter.ORIGINAL) return rawBytes
        val source = decodeSampledBitmap(rawBytes, DEFAULT_MAX_DIM) ?: return rawBytes
        val filtered = try {
            ScanFilterEngine.applyFilter(source, filter)
        } finally {
            source.recycle()
        }
        return compressToJpeg(filtered, 92).also { filtered.recycle() }
    }

    fun deskewBytes(rawBytes: ByteArray): ByteArray {
        val source = decodeSampledBitmap(rawBytes, DEFAULT_MAX_DIM) ?: return rawBytes
        val deskewed = try {
            ScanFilterEngine.deskewBitmap(source)
        } finally {
            source.recycle()
        }
        return compressToJpeg(deskewed, 92).also { deskewed.recycle() }
    }

    fun rotateJpegBytes90Cw(rawBytes: ByteArray): ByteArray? {
        return try {
            val source = decodeSampledBitmap(rawBytes, DEFAULT_MAX_DIM) ?: return null
            val matrix = Matrix().apply { postRotate(90f) }
            val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (rotated !== source) source.recycle()
            compressToJpeg(rotated, 92).also { rotated.recycle() }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to rotate image bytes", t)
            null
        }
    }

    fun compressToJpeg(bitmap: Bitmap, quality: Int = 92): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }
}
