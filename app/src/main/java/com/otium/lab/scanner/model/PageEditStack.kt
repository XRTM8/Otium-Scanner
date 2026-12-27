package com.otium.lab.scanner.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * Serializable, immutable non-destructive edit operation for a scanned page.
 * Persisted inside `draft.json` so Undo/Redo survives process death and replays
 * cleanly from the raw original without compounding JPEG compression loss.
 */
sealed class PageEditOp {
    abstract val type: String

    data class Rotate(val degrees: Int = 90) : PageEditOp() {
        override val type: String = TYPE_ROTATE
    }

    data object Deskew : PageEditOp() {
        override val type: String = TYPE_DESKEW
    }

    data class Filter(val filterName: String) : PageEditOp() {
        override val type: String = TYPE_FILTER
    }

    data class Adjust(
        val brightness: Float,
        val contrast: Float,
        val sharpness: Float
    ) : PageEditOp() {
        override val type: String = TYPE_ADJUST
    }

    data class Watermark(
        val text: String,
        val opacity: Float = 0.22f
    ) : PageEditOp() {
        override val type: String = TYPE_WATERMARK
    }

    data class Redact(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) : PageEditOp() {
        override val type: String = TYPE_REDACT
    }

    data class StampSignature(
        val signaturePath: String,
        val normX: Float,
        val normY: Float,
        val normW: Float,
        val rotationDeg: Float = 0f
    ) : PageEditOp() {
        override val type: String = TYPE_SIGNATURE
    }

    fun toJson(): JSONObject = JSONObject().put(KEY_TYPE, type).apply {
        when (this@PageEditOp) {
            is Rotate -> put("degrees", degrees)
            is Deskew -> Unit
            is Filter -> put("filter", filterName)
            is Adjust -> {
                put("brightness", brightness.toDouble())
                put("contrast", contrast.toDouble())
                put("sharpness", sharpness.toDouble())
            }
            is Watermark -> {
                put("text", text)
                put("opacity", opacity.toDouble())
            }
            is Redact -> {
                put("left", left.toDouble())
                put("top", top.toDouble())
                put("right", right.toDouble())
                put("bottom", bottom.toDouble())
            }
            is StampSignature -> {
                put("path", signaturePath)
                put("x", normX.toDouble())
                put("y", normY.toDouble())
                put("w", normW.toDouble())
                put("rot", rotationDeg.toDouble())
            }
        }
    }

    companion object {
        private const val KEY_TYPE = "t"
        const val TYPE_ROTATE = "rotate"
        const val TYPE_DESKEW = "deskew"
        const val TYPE_FILTER = "filter"
        const val TYPE_ADJUST = "adjust"
        const val TYPE_WATERMARK = "watermark"
        const val TYPE_REDACT = "redact"
        const val TYPE_SIGNATURE = "signature"

        fun fromJson(obj: JSONObject): PageEditOp? = when (obj.optString(KEY_TYPE)) {
            TYPE_ROTATE -> Rotate(degrees = obj.optInt("degrees", 90))
            TYPE_DESKEW -> Deskew
            TYPE_FILTER -> obj.optString("filter").takeIf { it.isNotBlank() }?.let { Filter(it) }
            TYPE_ADJUST -> Adjust(
                brightness = obj.optDouble("brightness", 0.0).toFloat(),
                contrast = obj.optDouble("contrast", 1.0).toFloat(),
                sharpness = obj.optDouble("sharpness", 0.0).toFloat()
            )
            TYPE_WATERMARK -> obj.optString("text").takeIf { it.isNotBlank() }?.let {
                Watermark(text = it, opacity = obj.optDouble("opacity", 0.22).toFloat())
            }
            TYPE_REDACT -> Redact(
                left = obj.optDouble("left", 0.0).toFloat(),
                top = obj.optDouble("top", 0.0).toFloat(),
                right = obj.optDouble("right", 0.0).toFloat(),
                bottom = obj.optDouble("bottom", 0.0).toFloat()
            )
            TYPE_SIGNATURE -> obj.optString("path").takeIf { it.isNotBlank() }?.let {
                StampSignature(
                    signaturePath = it,
                    normX = obj.optDouble("x", 0.62).toFloat(),
                    normY = obj.optDouble("y", 0.78).toFloat(),
                    normW = obj.optDouble("w", 0.28).toFloat(),
                    rotationDeg = obj.optDouble("rot", 0.0).toFloat()
                )
            }
            else -> null
        }
    }
}

/**
 * Per-page Undo/Redo history stack.
 * Pushing a new operation clears [redoOps].
 */
data class PageEditStack(
    val undoOps: List<PageEditOp> = emptyList(),
    val redoOps: List<PageEditOp> = emptyList()
) {
    val canUndo: Boolean get() = undoOps.isNotEmpty()
    val canRedo: Boolean get() = redoOps.isNotEmpty()

    fun push(op: PageEditOp): PageEditStack = PageEditStack(
        undoOps = undoOps + op,
        redoOps = emptyList()
    )

    fun undo(): PageEditStack? {
        if (undoOps.isEmpty()) return null
        val popped = undoOps.last()
        return PageEditStack(
            undoOps = undoOps.dropLast(1),
            redoOps = redoOps + popped
        )
    }

    fun redo(): PageEditStack? {
        if (redoOps.isEmpty()) return null
        val restored = redoOps.last()
        return PageEditStack(
            undoOps = undoOps + restored,
            redoOps = redoOps.dropLast(1)
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put(KEY_UNDO, JSONArray().apply { undoOps.forEach { put(it.toJson()) } })
        put(KEY_REDO, JSONArray().apply { redoOps.forEach { put(it.toJson()) } })
    }

    companion object {
        private const val KEY_UNDO = "undo"
        private const val KEY_REDO = "redo"

        fun fromJson(obj: JSONObject?): PageEditStack {
            if (obj == null) return PageEditStack()
            val undo = parseList(obj.optJSONArray(KEY_UNDO))
            val redo = parseList(obj.optJSONArray(KEY_REDO))
            return PageEditStack(undoOps = undo, redoOps = redo)
        }

        private fun parseList(array: JSONArray?): List<PageEditOp> {
            if (array == null) return emptyList()
            val out = ArrayList<PageEditOp>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                PageEditOp.fromJson(item)?.let { out.add(it) }
            }
            return out
        }
    }
}
