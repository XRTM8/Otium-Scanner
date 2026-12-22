package com.otium.lab.scanner.store

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Durable local store for reusable user signatures under filesDir/signatures.
 */
class SignatureStore(private val rootDir: File) {

    constructor(context: Context) : this(File(context.filesDir, DIR_NAME))

    private fun ensureDir(): File = rootDir.apply { if (!exists()) mkdirs() }

    fun listSignatures(): List<File> {
        val dir = ensureDir()
        return dir.listFiles { f -> f.isFile && f.extension.equals("png", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    fun saveSignature(bitmap: Bitmap): File {
        val file = File(ensureDir(), "sig_${UUID.randomUUID()}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return file
    }

    fun loadBitmap(file: File): Bitmap? {
        if (!file.exists()) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    fun deleteSignature(file: File): Boolean = runCatching {
        file.exists() && file.delete()
    }.getOrDefault(false)

    companion object {
        const val DIR_NAME = "signatures"
    }
}
