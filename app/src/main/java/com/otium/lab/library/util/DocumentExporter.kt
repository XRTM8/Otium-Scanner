package com.otium.lab.library.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object DocumentExporter {
    private const val MAX_BASE_NAME_LENGTH = 80

    fun exportToDownloads(context: Context, uri: Uri, title: String): Boolean {
        return try {
            val resolver = context.contentResolver
            val inputStream = if (uri.scheme == "file") {
                File(uri.path ?: "").inputStream()
            } else {
                resolver.openInputStream(uri)
            } ?: return false

            val baseName = title
                .replace(Regex("[^a-zA-Z0-9_\\-\\u0600-\\u06FF]"), "_")
                .trim('_')
                .ifBlank { "document" }
                .take(MAX_BASE_NAME_LENGTH)
            val filename = "$baseName.pdf"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val destUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: run {
                    inputStream.close()
                    return false
                }
                try {
                    val outStream = resolver.openOutputStream(destUri)
                    if (outStream == null) {
                        inputStream.close()
                        runCatching { resolver.delete(destUri, null, null) }
                        return false
                    }
                    inputStream.use { src ->
                        outStream.use { out -> src.copyTo(out) }
                    }
                    val doneValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    resolver.update(destUri, doneValues, null, null)
                    true
                } catch (_: Exception) {
                    runCatching { resolver.delete(destUri, null, null) }
                    false
                }
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()
                var destFile = File(downloadsDir, filename)
                var suffix = 2
                while (destFile.exists()) {
                    destFile = File(downloadsDir, "${baseName}_$suffix.pdf")
                    suffix++
                }
                destFile.outputStream().use { out ->
                    inputStream.use { it.copyTo(out) }
                }
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
