package com.otium.lab

import android.graphics.Bitmap
import android.graphics.Color
import com.otium.lab.scanner.store.SignatureStore
import com.otium.lab.scanner.util.PageEditEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PageEditAndSignatureStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pageEditEngine_appliesAdjustmentsRedactionsAndWatermark() {
        val base = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
        base.eraseColor(Color.WHITE)

        val adjusted = PageEditEngine.applyBrightnessContrast(base, brightness = -20f, contrast = 1.2f)
        assertEquals(120, adjusted.width)
        assertEquals(160, adjusted.height)

        val redacted = PageEditEngine.applyRedactions(
            base,
            listOf(PageEditEngine.RedactionBox(0.1f, 0.1f, 0.5f, 0.3f, Color.BLACK))
        )
        assertEquals(120, redacted.width)
        assertEquals(160, redacted.height)

        val watermarked = PageEditEngine.applyWatermark(base, "DRAFT", alpha = 60)
        assertEquals(120, watermarked.width)
        assertEquals(160, watermarked.height)

        base.recycle()
        adjusted.recycle()
        redacted.recycle()
        watermarked.recycle()
    }

    @Test
    fun signatureStore_savesListsAndDeletesSignatures() {
        val dir = tempFolder.newFolder("signatures")
        val store = SignatureStore(dir)

        assertTrue(store.listSignatures().isEmpty())

        val sig = Bitmap.createBitmap(100, 40, Bitmap.Config.ARGB_8888)
        sig.eraseColor(Color.BLACK)
        val saved = store.saveSignature(sig)
        sig.recycle()

        assertTrue(saved.exists())
        assertEquals(1, store.listSignatures().size)
        assertNotNull(store.loadBitmap(saved))

        assertTrue(store.deleteSignature(saved))
        assertFalse(saved.exists())
        assertTrue(store.listSignatures().isEmpty())
    }
}
