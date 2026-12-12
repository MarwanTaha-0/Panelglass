package com.smnexstudio.panelglass.core.pipeline

import android.graphics.Bitmap
import android.graphics.Color
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.ocr.PageDetection
import com.smnexstudio.panelglass.core.ocr.TextBox
import com.smnexstudio.panelglass.core.ocr.TextDetector
import com.smnexstudio.panelglass.core.ocr.UnreadableCrops
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.ocr.BoxKind

/**
 * A tall page is read in bands, and one band that cannot be read is one band.
 *
 * The "no crop could be read" check lives in the detector, and the detector sees a band of a tall page, not the page: a
 * strip whose middle band holds a single unreadable balloon used to throw for the whole page, which the Studio then
 * failed as an engine problem and stopped the run over. The page's own verdict is taken once now, after every band has
 * had its say.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class UnreadableBandsTest {

    private fun strip(width: Int = 800, height: Int = 6000): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }

    /**
     * A detector whose bands answer by their place in the order they are asked: [unreadable] bands come back as every
     * crop failed, and the rest read one line in the middle of the band.
     */
    private class BandedDetector(private val unreadable: Set<Int>) : TextDetector {
        var asked = 0
            private set

        override suspend fun detect(bitmap: Bitmap, lang: Lang): List<TextLine> = emptyList()
        override suspend fun warmUp(lang: Lang) = Unit
        override fun close() = Unit

        override suspend fun detectPage(
            bitmap: Bitmap,
            lang: Lang,
            skipRead: (TextBox) -> Boolean,
            read: Boolean,
        ): PageDetection {
            val band = asked++
            if (band in unreadable) throw UnreadableCrops("every crop in this band could not be read")
            val w = bitmap.width
            val h = bitmap.height
            val box = TextBox(IntRect(w / 4, h / 3, w / 2, h / 2), BoxKind.BUBBLE, 0.95f)
            return PageDetection(listOf(TextLine(box.bbox, "こんにちは")), listOf(box))
        }
    }

    @Test
    fun oneUnreadableBandDoesNotFailThePage() = runBlocking<Unit> {
        val page = strip()
        val detector = BandedDetector(unreadable = setOf(1))
        val regions = DetectionStage(detector).detectTiled(PageSource.of(page), Lang.JA, read = true)

        assertTrue("the bands that could be read are on the page", regions.isNotEmpty())
        assertTrue("more than one band was asked", detector.asked > 1)
        page.recycle()
    }

    @Test
    fun aPageWhereNothingCouldBeReadFailsAsAPage() = runBlocking<Unit> {
        val page = strip()
        val detector = BandedDetector(unreadable = (0 until 64).toSet())
        try {
            DetectionStage(detector).detectTiled(PageSource.of(page), Lang.JA, read = true)
            fail("a page whose every band was unreadable must not come back as a page with nothing on it")
        } catch (e: UnreadableCrops) {
            assertTrue("every band was asked", detector.asked > 1)
        } finally {
            page.recycle()
        }
    }

    /**
     * A page of art is not an unreadable page. The detector fires on a cover, a spread or a title illustration and the
     * recogniser reads every one of those crops back empty without throwing, which is the recogniser disagreeing, not a
     * failure: there is nothing on the page to translate and it is exported as drawn.
     */
    @Test
    fun aPageOfArtIsNotAnUnreadableOne() = runBlocking<Unit> {
        val page = strip()
        var asked = 0
        val art = object : TextDetector {
            override suspend fun detect(bitmap: Bitmap, lang: Lang): List<TextLine> = emptyList()
            override suspend fun warmUp(lang: Lang) = Unit
            override fun close() = Unit
            override suspend fun detectPage(
                bitmap: Bitmap, lang: Lang, skipRead: (TextBox) -> Boolean, read: Boolean,
            ): PageDetection {
                asked++
                val w = bitmap.width
                val h = bitmap.height
                return PageDetection(emptyList(), listOf(TextBox(IntRect(w / 4, h / 3, w / 2, h / 2), BoxKind.BUBBLE, 0.9f)))
            }
        }
        val regions = DetectionStage(art).detectTiled(PageSource.of(page), Lang.JA, read = true)

        assertTrue("every band was asked", asked > 1)
        assertTrue("a box is not text: nothing to translate, nothing lettered", regions.isEmpty())
        page.recycle()
    }

    /** A page with nothing on it is still a page: no box, no failed band, nothing to report. */
    @Test
    fun aBlankPageIsNotAnUnreadableOne() = runBlocking<Unit> {
        val page = strip()
        val empty = object : TextDetector {
            override suspend fun detect(bitmap: Bitmap, lang: Lang): List<TextLine> = emptyList()
            override suspend fun warmUp(lang: Lang) = Unit
            override fun close() = Unit
            override suspend fun detectPage(
                bitmap: Bitmap, lang: Lang, skipRead: (TextBox) -> Boolean, read: Boolean,
            ): PageDetection = PageDetection(emptyList(), emptyList())
        }
        val regions = DetectionStage(empty).detectTiled(PageSource.of(page), Lang.JA, read = true)

        assertTrue("nothing on the page, nothing reported", regions.isEmpty())
        page.recycle()
    }
}
