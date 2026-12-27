package com.otium.lab.scanner.ocr

import android.content.Context
import android.graphics.Bitmap
import java.io.File

/**
 * Offline Arabic / English OCR contract and `tessdata` model manager.
 *
 * Strictly zero-cloud: never uploads page images to any external server.
 * Recognized words with normalized bounding boxes can be passed directly into
 * [com.otium.lab.scanner.util.CompactPdfWriter.JpegPage.ocrWords] to embed a
 * standard invisible searchable text layer (`/Tr 3`) inside exported PDFs.
 */
data class OcrWord(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class OcrPageResult(
    val words: List<OcrWord>,
    val language: String,
    val engineName: String
) {
    val fullText: String
        get() = words.joinToString(" ") { it.text }.trim()
}

interface OfflineOcrRecognizer {
    val isAvailable: Boolean
    val engineName: String
    fun recognize(bitmap: Bitmap, languages: String = "ara+eng"): OcrPageResult
}

class OfflineOcrEngine(
    private val tessDataDir: File,
    private val recognizer: OfflineOcrRecognizer? = null
) {
    constructor(context: Context, recognizer: OfflineOcrRecognizer? = null) : this(
        tessDataDir = File(context.filesDir, TESSDATA_DIR_NAME),
        recognizer = recognizer
    )

    fun ensureTessDataDir(): File = tessDataDir.apply {
        if (!exists()) mkdirs()
    }

    fun modelFile(langCode: String): File = File(tessDataDir, "$langCode.traineddata")

    fun isLanguageInstalled(langCode: String): Boolean {
        val file = modelFile(langCode)
        return file.exists() && file.isFile && file.length() > MIN_MODEL_BYTES
    }

    fun installedLanguages(): List<String> = SUPPORTED_LANGUAGES.filter { isLanguageInstalled(it) }

    fun canRecognize(langCodes: List<String> = SUPPORTED_LANGUAGES): Boolean {
        val engine = recognizer ?: return false
        return engine.isAvailable && langCodes.any { isLanguageInstalled(it) }
    }

    fun recognizePage(bitmap: Bitmap, languages: String = "ara+eng"): OcrPageResult? {
        val engine = recognizer ?: return null
        if (!engine.isAvailable) return null
        val requested = languages.split("+").map { it.trim() }.filter { it.isNotEmpty() }
        val activeLangs = requested.filter { isLanguageInstalled(it) }
        if (activeLangs.isEmpty()) return null
        return engine.recognize(bitmap, activeLangs.joinToString("+"))
    }

    companion object {
        const val TESSDATA_DIR_NAME = "tessdata"
        const val LANG_ARABIC = "ara"
        const val LANG_ENGLISH = "eng"
        val SUPPORTED_LANGUAGES = listOf(LANG_ARABIC, LANG_ENGLISH)
        private const val MIN_MODEL_BYTES = 1024L
    }
}
