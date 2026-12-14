package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.smnexstudio.panelglass.core.model.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The patch layer drawn for real, at a scroll offset that is not zero and a zoom that is not one, and inspected as
 * pixels rather than trusted.
 *
 * The layer draws each patch where it sits on the page and lets a graphicsLayer translation put it under the viewport,
 * so a fling moves the layer instead of redrawing every patch. That only works if the layer does not clip its own
 * content to the node's bounds: a patch at a page offset lies outside the node, and if the platform clipped there the
 * layer would come out empty or half drawn. This frame is what shows it: two solid patches, one wholly inside the
 * viewport and one cut by its top edge, and the assertions are on the rendered pixels - where each patch landed, how
 * much of it was drawn, and that nothing was drawn where nothing belongs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenOverlayLayerScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** A patch is 200x160 CSS px; at [ZOOM] it covers 400x320 screen px. */
    private val patchWidth = 200f
    private val patchHeight = 160f
    private val zoom = 2f
    /** Page pixels at that zoom. Not zero, which is the point: the layer has to be moved by exactly this. */
    private val scrollX = 100
    private val scrollY = 400

    private fun patch(colour: Int, left: Float, top: Float): ScreenPatch {
        val bitmap = Bitmap.createBitmap(patchWidth.toInt(), patchHeight.toInt(), Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(colour)
        return ScreenPatch(bitmap.asImageBitmap(), left, top, patchWidth, patchHeight)
    }

    private fun render(state: ScreenSession, name: String): Bitmap {
        compose.setContent {
            ReaderLocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    ScreenOverlayLayer(state, scroll = Pair(scrollX, scrollY), zoom = zoom)
                }
            }
        }
        compose.waitForIdle()
        // The content view, not the decor: its origin is the origin the layer was laid out in, so the sample points
        // below are the same pixels the patches were drawn into.
        val view = compose.activity.findViewById<View>(android.R.id.content)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        save(name, view)
        return bitmap
    }

    /**
     * Patch A sits at page 50,250 and so at view 0,100 (page px 100,500 minus the scroll); patch B at page 300,180, so
     * at view 500,-40: its top 40 px are above the viewport and the rest must still be drawn.
     */
    @Test
    fun aPatchIsDrawnWhereItsPageRectSaysUnderAScrollAndAZoom() {
        val red = 0xFFFF0000.toInt()
        val green = 0xFF00FF00.toInt()
        val bitmap = render(
            ScreenSession(
                active = true,
                patches = listOf(patch(red, left = 50f, top = 250f), patch(green, left = 300f, top = 180f)),
            ),
            name = "screen-overlay-two-patches",
        )
        // Inside patch A, a hundred pixels from every edge: its colour, where its page rect puts it.
        assertEquals("patch A is not where its page rect says", red, bitmap.getPixel(200, 250))
        // Inside the part of patch B that is on screen.
        assertEquals("patch B is not where its page rect says", green, bitmap.getPixel(700, 150))
        // Below patch B's bottom edge (view y 280): the page shows through, so nothing was shifted down.
        assertEquals("something was drawn below patch B", WHITE, bitmap.getPixel(700, 350))
        // The top-left corner holds neither patch.
        assertEquals("something was drawn in the empty corner", WHITE, bitmap.getPixel(5, 5))
    }

    @Test
    fun theWholeOfAPatchInsideTheViewportIsDrawn() {
        val red = 0xFFFF0000.toInt()
        val bitmap = render(
            ScreenSession(active = true, patches = listOf(patch(red, left = 50f, top = 250f))),
            name = "screen-overlay-one-patch",
        )
        // 400x320 screen px of it are inside the viewport; a layer that clipped to its node would show far fewer, and
        // one that drew it in the wrong place would show them somewhere else (the two points above would miss).
        val drawn = count(bitmap) { it == red }
        assertTrue("only $drawn of 128000 patch pixels were drawn", drawn >= 120_000)
        assertTrue("$drawn pixels is more than the patch covers", drawn <= 130_000)
    }

    @Test
    fun thePartOfAPatchAboveTheViewportIsNotDrawn() {
        val green = 0xFF00FF00.toInt()
        // Patch B alone: 40 of its 320 screen px are above the viewport, so 400x280 of it can be drawn, not 400x320.
        val bitmap = render(
            ScreenSession(active = true, patches = listOf(patch(green, left = 300f, top = 180f))),
            name = "screen-overlay-cut-by-the-edge",
        )
        val drawn = count(bitmap) { it == green }
        assertTrue("$drawn pixels drawn; the part above the viewport was not cut away", drawn in 100_000..120_000)
    }

    /**
     * The case a reader meets most: he scrolls down and the next bubble sits below the fold. Patch C is at page 50,1440,
     * so its top is at view y 2480 and its bottom at 2800, while the viewport ends at 2673: 193 of its 320 rows are on
     * screen, and the rest must not be.
     */
    @Test
    fun thePartOfAPatchBelowTheViewportIsNotDrawn() {
        val green = 0xFF00FF00.toInt()
        val bitmap = render(
            ScreenSession(active = true, patches = listOf(patch(green, left = 50f, top = 1440f))),
            name = "screen-overlay-cut-by-the-bottom",
        )
        // What the viewport holds of it, from its own height rather than from a number: 400 wide, and every row from the
        // patch's top edge to the bottom of the viewport.
        val top = 1_440 * zoom.toInt() - scrollY
        assertTrue("the patch has to be partly on screen for this to test anything", top in 1 until bitmap.height)
        val expected = 400 * (bitmap.height - top)
        val drawn = count(bitmap) { it == green }
        assertTrue("$drawn pixels drawn; 400x${bitmap.height - top} of it is on screen", drawn in (expected - 1_000)..(expected + 1_000))
        assertEquals("the rows above its top edge were drawn too", WHITE, bitmap.getPixel(200, top - 80))
    }

    /** Wholly below the fold: nothing of it may be drawn, and the page's own pixels are what is there. */
    @Test
    fun aPatchEntirelyBelowTheViewportIsNotDrawn() {
        val green = 0xFF00FF00.toInt()
        val bitmap = render(
            ScreenSession(active = true, patches = listOf(patch(green, left = 50f, top = 1_600f))),
            name = "screen-overlay-below-the-viewport",
        )
        // Its top would be at view y 2800, past the 2673 the viewport has.
        assertEquals("something was drawn for a patch that is wholly below the viewport", 0, count(bitmap) { it == green })
        assertEquals("the page was not left as it was", WHITE, bitmap.getPixel(200, 2_600))
    }

    /** Wholly above it: the same, because a scroll past a bubble must not leave it painted over the page. */
    @Test
    fun aPatchEntirelyAboveTheViewportIsNotDrawn() {
        val green = 0xFF00FF00.toInt()
        val bitmap = render(
            ScreenSession(active = true, patches = listOf(patch(green, left = 50f, top = 20f))),
            name = "screen-overlay-above-the-viewport",
        )
        // Its bottom would be at view y -40, above the top of the viewport.
        assertEquals("something was drawn for a patch that is wholly above the viewport", 0, count(bitmap) { it == green })
        assertEquals("the page was not left as it was", WHITE, bitmap.getPixel(200, 50))
    }

    /**
     * The case he asked about: a bubble below the fold is not thrown away, it is only outside the frame. The layer is
     * left exactly as it is and the scroll is moved - which is what a real scroll does, a graphicsLayer translation and
     * nothing else - and the patch has to come up complete, at its page position.
     */
    @Test
    fun aPatchBelowTheFoldIsThereWhenThePageIsScrolledToIt() {
        val green = 0xFF00FF00.toInt()
        var frame: OverlayDrawFrame? = null
        val scroll = mutableStateOf(Pair(scrollX, scrollY))
        compose.setContent {
            ReaderLocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    ScreenOverlayLayer(
                        ScreenSession(active = true, patches = listOf(patch(green, left = 50f, top = 1_600f))),
                        scroll, zoom, onDrawFrame = { frame = it },
                    )
                }
            }
        }
        compose.waitForIdle()
        // Below the fold before the scroll: not a pixel of it in the frame, and the page is what is there.
        val before = draw()
        save("screen-overlay-below-the-fold-before", contentView())
        assertEquals("it was drawn before it was scrolled to", 0, count(before) { it == green })
        assertEquals("a staged patch provides no visible draw evidence", 0, frame?.visible?.size)

        // Scrolled to it: same patch, same layer, only the offset changed.
        scroll.value = Pair(scrollX, 2_800)
        compose.waitForIdle()
        val after = draw()
        save("screen-overlay-below-the-fold-after", contentView())
        assertEquals("the visible frame acknowledges the actual submitted patch", 1, frame?.visible?.size)
        val drawn = count(after) { it == green }
        assertTrue("only $drawn of 128000 pixels came up when it was scrolled to", drawn in 120_000..130_000)
        // Page 50,1600 at zoom 2, less the 100,2800 scroll, puts its top left at view 0,400.
        assertEquals("it came up somewhere other than its page rect", green, after.getPixel(200, 500))
    }

    private fun count(bitmap: Bitmap, test: (Int) -> Boolean): Int {
        var n = 0
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) if (test(bitmap.getPixel(x, y))) n++
        return n
    }

    /** The content view: its origin is the origin the layer was laid out in, so sampled points are the drawn pixels. */
    private fun contentView(): View = compose.activity.findViewById(android.R.id.content)

    /** That view as it is drawn right now, without recomposing or re-rendering anything. */
    private fun draw(): Bitmap {
        val view = contentView()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    /** The frame is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
    private fun save(name: String, view: View) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        /** The frame's own background, under the patches: white, so "nothing here" is a colour the test knows. */
        const val WHITE = -0x1
    }
}
