package com.otium.lab.library.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

object PdfThumbnailLoader {

    private const val MAX_MEMORY_CACHE_BYTES = 10 * 1024 * 1024 // 10 MB

    private val memoryCache = object : LruCache<String, Bitmap>(MAX_MEMORY_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    private fun getCacheKey(uri: Uri): String {
        val bytes = MessageDigest.getInstance("MD5").digest(uri.toString().toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    suspend fun loadThumbnail(context: Context, uri: Uri, targetWidth: Int = 220): Bitmap? = withContext(Dispatchers.IO) {
        val key = getCacheKey(uri)
        val memBitmap = memoryCache.get(key)
        if (memBitmap != null && !memBitmap.isRecycled) {
            return@withContext memBitmap
        }

        val lock = inFlightLocks.computeIfAbsent(key) { Mutex() }
        lock.withLock {
            // Re-check memory cache after acquiring the per-key lock (deduplicates concurrent loads)
            val cachedAfterLock = memoryCache.get(key)
            if (cachedAfterLock != null && !cachedAfterLock.isRecycled) {
                return@withLock cachedAfterLock
            }

            val thumbDir = File(context.cacheDir, "pdf_thumbnails").apply { if (!exists()) mkdirs() }
            val diskFile = File(thumbDir, "$key.jpg")

            // 1. Try loading from disk cache
            if (diskFile.exists() && diskFile.length() > 0) {
                try {
                    val opts = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    val diskBitmap = BitmapFactory.decodeFile(diskFile.absolutePath, opts)
                    if (diskBitmap != null) {
                        memoryCache.put(key, diskBitmap)
                        return@withLock diskBitmap
                    }
                } catch (_: Exception) {}
            }

            // 2. Render page 0 using Android PdfRenderer
            var pfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            try {
                pfd = if (uri.scheme == "file") {
                    ParcelFileDescriptor.open(File(uri.path ?: ""), ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    context.contentResolver.openFileDescriptor(uri, "r")
                } ?: return@withLock null

                renderer = PdfRenderer(pfd)
                if (renderer.pageCount <= 0) return@withLock null

                val page = renderer.openPage(0)
                val bitmap = try {
                    val aspect = page.height.toFloat() / page.width.toFloat()
                    val width = targetWidth.coerceIn(120, 400)
                    val height = (width * aspect).toInt().coerceIn(120, 600)

                    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                } finally {
                    try { page.close() } catch (_: Exception) {}
                }

                // Save to disk cache atomically via temp file + renameTo
                var tempFile: File? = null
                try {
                    tempFile = File(thumbDir, "$key.${Thread.currentThread().id}.tmp")
                    FileOutputStream(tempFile).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    }
                    if (!tempFile.renameTo(diskFile)) {
                        if (diskFile.exists()) diskFile.delete()
                        tempFile.renameTo(diskFile)
                    }
                } catch (_: Exception) {
                    tempFile?.takeIf { it.exists() }?.delete()
                }

                memoryCache.put(key, bitmap)
                bitmap
            } catch (_: Exception) {
                null
            } finally {
                try { renderer?.close() } catch (_: Exception) {}
                try { pfd?.close() } catch (_: Exception) {}
            }
        }
    }

    fun deleteThumbnail(context: Context, uri: Uri) {
        val key = getCacheKey(uri)
        memoryCache.remove(key)
        try {
            val thumbDir = File(context.cacheDir, "pdf_thumbnails")
            val diskFile = File(thumbDir, "$key.jpg")
            if (diskFile.exists()) diskFile.delete()
        } catch (_: Exception) {}
    }

    fun migrateThumbnail(context: Context, oldUri: Uri, newUri: Uri) {
        if (oldUri == newUri) return
        val oldKey = getCacheKey(oldUri)
        val newKey = getCacheKey(newUri)
        memoryCache.remove(oldKey)?.let { bmp ->
            if (!bmp.isRecycled) memoryCache.put(newKey, bmp)
        }
        try {
            val thumbDir = File(context.cacheDir, "pdf_thumbnails")
            val oldFile = File(thumbDir, "$oldKey.jpg")
            val newFile = File(thumbDir, "$newKey.jpg")
            if (oldFile.exists()) {
                if (newFile.exists()) newFile.delete()
                oldFile.renameTo(newFile)
            }
        } catch (_: Exception) {}
    }
}
