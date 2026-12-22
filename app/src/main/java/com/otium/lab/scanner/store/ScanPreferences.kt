package com.otium.lab.scanner.store

import android.content.Context
import android.content.SharedPreferences
import com.otium.lab.scanner.PdfExportQuality
import com.otium.lab.scanner.PdfPageSize
import com.otium.lab.scanner.model.ScanFilter

/**
 * Persists user-chosen default scanner settings so users don't have to reconfigure every scan.
 */
class ScanPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var autoCaptureDefault: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CAPTURE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_CAPTURE, value).apply()

    var defaultFilter: ScanFilter
        get() {
            val saved = prefs.getString(KEY_DEFAULT_FILTER, ScanFilter.MAGIC_COLOR.name)
            return ScanFilter.entries.firstOrNull { it.name == saved } ?: ScanFilter.MAGIC_COLOR
        }
        set(value) = prefs.edit().putString(KEY_DEFAULT_FILTER, value.name).apply()

    var defaultQuality: PdfExportQuality
        get() {
            val saved = prefs.getString(KEY_DEFAULT_QUALITY, PdfExportQuality.BALANCED.name)
            return PdfExportQuality.entries.firstOrNull { it.name == saved } ?: PdfExportQuality.BALANCED
        }
        set(value) = prefs.edit().putString(KEY_DEFAULT_QUALITY, value.name).apply()

    var defaultPageSize: PdfPageSize
        get() {
            val saved = prefs.getString(KEY_DEFAULT_PAGE_SIZE, PdfPageSize.A4.name)
            return PdfPageSize.entries.firstOrNull { it.name == saved } ?: PdfPageSize.A4
        }
        set(value) = prefs.edit().putString(KEY_DEFAULT_PAGE_SIZE, value.name).apply()

    companion object {
        private const val PREFS_NAME = "otium_scan_prefs"
        private const val KEY_AUTO_CAPTURE = "auto_capture_default"
        private const val KEY_DEFAULT_FILTER = "default_filter"
        private const val KEY_DEFAULT_QUALITY = "default_quality"
        private const val KEY_DEFAULT_PAGE_SIZE = "default_page_size"
    }
}
