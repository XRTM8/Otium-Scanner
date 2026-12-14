package com.otium.lab

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import com.otium.lab.scanner.model.NormalizedQuad
import com.otium.lab.scanner.util.ScanFilterEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScanFilterEngineTest {

    @Test
    fun cleanWhiteAndSauvolaRemoveShadowWhilePreservingText() {
        val bmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        for (y in 0 until 120) {
            for (x in 0 until 120) {
                val paper = if (x < 60) 220 else 105
                val isText = (x == 30 || x == 90) && y in 40..80
                val v = if (isText) 25 else paper
                bmp.setPixel(x, y, Color.rgb(v, v, v))
            }
        }

        val clean = ScanFilterEngine.cleanWhiteFilter(bmp)
        assertTrue(Color.red(clean.getPixel(15, 60)) >= 245)
        assertTrue(Color.red(clean.getPixel(105, 60)) >= 235)
        assertTrue(Color.red(clean.getPixel(90, 60)) < 115)

        val bw = ScanFilterEngine.sauvolaBwFilter(bmp)
        assertTrue(Color.red(bw.getPixel(15, 60)) >= 245)
        assertTrue(Color.red(bw.getPixel(105, 60)) >= 240)
        assertTrue(Color.red(bw.getPixel(90, 60)) < 50)

        clean.recycle()
        bw.recycle()
        bmp.recycle()
    }

    @Test
    fun magicColorWhiteBalancesWarmPaper() {
        val bmp = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(220, 195, 145))
        val magic = ScanFilterEngine.magicColorFilter(bmp)
        val px = magic.getPixel(40, 40)
        assertTrue(Color.red(px) >= 250 && Color.green(px) >= 250 && Color.blue(px) >= 250)
        magic.recycle()
        bmp.recycle()
    }

    @Test
    fun warpPerspectiveAndDeskewProduceValidBitmaps() {
        val bmp = Bitmap.createBitmap(200, 260, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val quad = NormalizedQuad(
            topLeft = Offset(0.1f, 0.1f),
            topRight = Offset(0.9f, 0.12f),
            bottomRight = Offset(0.88f, 0.9f),
            bottomLeft = Offset(0.12f, 0.88f)
        )
        val warped = ScanFilterEngine.warpPerspective(bmp, quad)
        assertTrue(warped.width >= 100 && warped.height >= 100)

        val deskewed = ScanFilterEngine.deskewBitmap(warped)
        assertEquals(warped.width, deskewed.width)
        assertEquals(warped.height, deskewed.height)

        deskewed.recycle()
        warped.recycle()
        bmp.recycle()
    }
}
