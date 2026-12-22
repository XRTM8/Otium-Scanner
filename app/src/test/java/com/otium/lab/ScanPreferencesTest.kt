package com.otium.lab

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.otium.lab.scanner.PdfExportQuality
import com.otium.lab.scanner.PdfPageSize
import com.otium.lab.scanner.model.ScanFilter
import com.otium.lab.scanner.store.ScanPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScanPreferencesTest {

    @Test
    fun defaultsAndPersistence_workCorrectly() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = ScanPreferences(context)

        assertTrue(prefs.autoCaptureDefault)
        assertEquals(ScanFilter.MAGIC_COLOR, prefs.defaultFilter)
        assertEquals(PdfExportQuality.BALANCED, prefs.defaultQuality)
        assertEquals(PdfPageSize.A4, prefs.defaultPageSize)

        prefs.autoCaptureDefault = false
        prefs.defaultFilter = ScanFilter.CLEAN_WHITE
        prefs.defaultQuality = PdfExportQuality.HIGH
        prefs.defaultPageSize = PdfPageSize.FIT_IMAGE

        val reloaded = ScanPreferences(context)
        assertFalse(reloaded.autoCaptureDefault)
        assertEquals(ScanFilter.CLEAN_WHITE, reloaded.defaultFilter)
        assertEquals(PdfExportQuality.HIGH, reloaded.defaultQuality)
        assertEquals(PdfPageSize.FIT_IMAGE, reloaded.defaultPageSize)
    }
}
