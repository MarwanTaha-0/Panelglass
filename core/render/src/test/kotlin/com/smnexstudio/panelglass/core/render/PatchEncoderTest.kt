package com.smnexstudio.panelglass.core.render

import android.graphics.Bitmap
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [PatchEncoder] never hands back bytes that are not a patch. The false return from `Bitmap.compress` cannot be forced
 * from a real bitmap, so the recycled bitmap stands in for it: the point is that a page the encoder cannot write raises
 * rather than returning an empty array, which the cache would store and the reader would draw as a blank bubble.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PatchEncoderTest {
    private val encoder = PatchEncoder()

    @Test fun aPageEncodesToBytes() {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val bytes = encoder.encode(bmp)
        assertFalse("a patch must carry pixels", bytes.isEmpty())
    }

    @Test fun aPageThatCannotBeEncodedThrowsInsteadOfReturningAnEmptyPatch() {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bmp.recycle()
        var threw = false
        try {
            val bytes = encoder.encode(bmp)
            assertFalse("an empty patch must never be returned", bytes.isEmpty())
        } catch (e: RuntimeException) {
            threw = true
        }
        assertTrue("the encoder must refuse rather than return nothing", threw)
    }
}
