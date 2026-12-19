package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.PrivateWindowPalette
import com.smnexstudio.panelglass.core.ui.R
import com.smnexstudio.panelglass.core.ui.Tokens
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The reader's bar, drawn on its own so it can be looked at in both languages with the same state: three patches made,
 * translation on, and the one quiet line a site says when prepare-ahead is off there.
 *
 * Two classes because the locale qualifiers have to sit on the class: on a single method the frame keeps the window's
 * own language and direction, so it proves nothing about what he reads.
 */
@Composable
private fun TheBar(
    note: String? = null,
    hiddenWindow: HiddenWindowOffer = HiddenWindowOffer.NONE,
    error: String? = null,
    waitSeconds: Int? = null,
    budgetWaiting: Boolean = false,
    onResume: (() -> Unit)? = null,
) {
    val context = ApplicationProvider.getApplicationContext<Context>()
    ReaderLocalizedFrame(AppTheme.DEFAULT) {
        Box(Modifier.fillMaxWidth().background(Tokens.Ink)) {
            ReaderBarActive(
                working = false,
                error = error,
                scanStep = if (waitSeconds != null) 3 else null,
                scanSteps = 12,
                waitSeconds = waitSeconds,
                budgetWaiting = budgetWaiting,
                onResume = onResume,
                patchCount = 3,
                engineLabel = ENGINE_LABEL,
                note = note,
                hiddenWindow = hiddenWindow,
                onCancelScan = {},
                onStop = {},
            )
        }
    }
}

/**
 * The same bar inside the private window: the palette that belongs to that window alone, light type on near-black.
 * The rest of the app never sees these colours, so the frame is what shows the window reads as its own place.
 */
@Composable
private fun ThePrivateBar() {
    ReaderLocalizedFrame(AppTheme.DEFAULT) {
        PrivateWindowPalette(enabled = true) {
            // The reader paints its whole ground with ink, so the frame is filled the same way: the band under the bar
            // is where the page sits, not a lighter surface of the window.
            Box(Modifier.fillMaxSize().background(Tokens.Ink)) {
                ReaderBarActive(
                    working = false,
                    error = null,
                    scanStep = null,
                    scanSteps = 0,
                    patchCount = 3,
                    engineLabel = ENGINE_LABEL,
                    note = null,
                    hiddenWindow = HiddenWindowOffer.NONE,
                    onCancelScan = {},
                    onStop = {},
                )
            }
        }
    }
}

/** The window is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
private fun save(name: String, view: View) {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/** Arabic, right to left, the direction he reads the app in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h120dp-xxhdpi")
class ReaderBarArabicScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theQuietLineReadsRightToLeft() {
        compose.setContent { TheBar(note = offHere()) }
        compose.waitForIdle()
        save("reader-bar-off-ar", compose.activity.window.decorView)
    }

    /** A site whose prepare-ahead is trusted: the engine label, no line, no icon. The common state. */
    @Test
    fun aTrustedSiteShowsTheEngineAndNothingElse() {
        compose.setContent { TheBar(note = ENGINE_LABEL) }
        compose.waitForIdle()
        save("reader-bar-trusted-ar", compose.activity.window.decorView)
    }

    /**
     * The frame provider is the thing that makes an Arabic frame true: Robolectric's own window stays left to right
     * under the Arabic qualifier, so this asserts the direction the frames are drawn in rather than trusting it.
     */
    @Test
    fun theArabicFrameIsLaidOutRightToLeft() {
        var seen: LayoutDirection? = null
        compose.setContent {
            ReaderLocalizedFrame(AppTheme.DEFAULT) { seen = LocalLayoutDirection.current }
        }
        compose.waitForIdle()
        assertEquals(LayoutDirection.Rtl, seen)
    }

    /** The private window's own chrome, so the two palettes can be compared in one look. */
    @Test
    fun aPrivateWindowDrawsItsOwnDarkChrome() {
        compose.setContent { ThePrivateBar() }
        compose.waitForIdle()
        save("private-bar-ar", compose.activity.window.decorView)
    }

    /** The same site where there is nothing to fetch: the line, and the offer to draw the page in a hidden window. */
    @Test
    fun theHiddenWindowOfferReadsRightToLeft() {
        compose.setContent { TheBar(note = offHere(), hiddenWindow = HiddenWindowOffer.OFFERED) }
        compose.waitForIdle()
        save("reader-bar-hidden-ar", compose.activity.window.decorView)
    }

    /** The proof is running: a spinner in the icon's slot, at the icon's size, so the row cannot move. */
    @Test
    fun theSlotSaysTheProofIsRunning() {
        // The spinner animates forever, so the clock is driven by hand: waitForIdle would wait for an animation that
        // never finishes.
        compose.mainClock.autoAdvance = false
        compose.setContent { TheBar(note = offHere(), hiddenWindow = HiddenWindowOffer.TESTING) }
        compose.mainClock.advanceTimeBy(320)
        save("reader-bar-testing-ar", compose.activity.window.decorView)
    }

    /** Proven and serving: the solid glyph, the one state that claims the path is working. */
    @Test
    fun aServedPageShowsTheSolidGlyph() {
        compose.setContent { TheBar(note = offHere(), hiddenWindow = HiddenWindowOffer.WORKING) }
        compose.waitForIdle()
        save("reader-bar-working-ar", compose.activity.window.decorView)
    }

    /** A rate limit being waited out: how long is left, and Stop still there to end it. */
    @Test
    fun theRateLimitWaitSaysHowLongIsLeft() {
        compose.setContent { TheBar(note = ENGINE_LABEL, waitSeconds = 45) }
        compose.waitForIdle()
        save("reader-bar-waiting-ar", compose.activity.window.decorView)
    }

    /** His own per-minute limit holding a request back: its own line, no number, and Stop still there. */
    @Test
    fun theBudgetWaitSaysItIsWaitingOnTheLimit() {
        compose.setContent { TheBar(note = ENGINE_LABEL, budgetWaiting = true) }
        compose.waitForIdle()
        save("reader-bar-budget-waiting-ar", compose.activity.window.decorView)
    }

    /** A rate limit that outlived its tries: the scan stopped here, and Resume carries on from this spot. */
    @Test
    fun aRateLimitThatStoppedTheScanSaysSoAndOffersResume() {
        compose.setContent {
            TheBar(
                note = ENGINE_LABEL,
                error = ApplicationProvider.getApplicationContext<Context>()
                    .getString(R.string.reader_rate_limited_stopped, ENGINE_LABEL),
                onResume = {},
            )
        }
        compose.waitForIdle()
        save("reader-bar-rate-limited-ar", compose.activity.window.decorView)
    }

    /** A proof that failed: the outlined glyph, dimmed and not tappable, saying it is not available here. */
    @Test
    fun aRefusedSiteShowsTheDimmedGlyph() {
        compose.setContent { TheBar(note = offHere(), hiddenWindow = HiddenWindowOffer.REFUSED) }
        compose.waitForIdle()
        save("reader-bar-unavailable-ar", compose.activity.window.decorView)
    }
}

/** English, left to right, for the side-by-side look at the same state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h120dp-xxhdpi")
class ReaderBarEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theQuietLineReadsLeftToRight() {
        compose.setContent { TheBar(note = offHere()) }
        compose.waitForIdle()
        save("reader-bar-off-en", compose.activity.window.decorView)
    }

    @Test
    fun theExactStepperTapsByOneAndStopsAtForty() {
        val chosen = mutableIntStateOf(39)
        compose.setContent {
            ReaderLocalizedFrame(AppTheme.DEFAULT) {
                com.smnexstudio.panelglass.core.ui.RepeatingNumberStepper(chosen.intValue, 0..40, { chosen.intValue = it })
            }
        }
        compose.onNodeWithContentDescription("Increase value").performClick()
        compose.waitForIdle()
        assertEquals(40, chosen.intValue)
        compose.onNodeWithContentDescription("Increase value").assertIsNotEnabled()
        save("reader-screen-budget-forty-en", compose.activity.window.decorView)
        compose.onNodeWithContentDescription("Decrease value").performClick()
        compose.waitForIdle()
        assertEquals(39, chosen.intValue)
    }

    @Test
    fun theSuccessMessageSaysWhatWasDrawn() {
        compose.setContent {
            ReaderLocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Tokens.Ink)) {
                    PrefetchStatusStrip(PrefetchWhy.READY, true, null)
                }
            }
        }
        compose.onNodeWithText("Drew translated bubbles on a page ahead.").assertIsDisplayed()
        save("reader-status-bubbles-drawn-en", compose.activity.window.decorView)
    }

    @Test
    fun anIdleStatusStripExplainsThatNoPreparationIsRunning() {
        compose.setContent {
            ReaderLocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Tokens.Ink)) {
                    PrefetchStatusStrip(PrefetchWhy.IDLE, true, "old detail")
                }
            }
        }
        compose.onNodeWithText("No prepare-ahead work is running.").assertIsDisplayed()
        compose.onNodeWithText("old detail", substring = true).assertDoesNotExist()
        save("reader-status-idle-en", compose.activity.window.decorView)
    }

    /** A site whose prepare-ahead is trusted: the engine label, no line, no icon. The common state. */
    @Test
    fun aTrustedSiteShowsTheEngineAndNothingElse() {
        compose.setContent { TheBar(note = ENGINE_LABEL) }
        compose.waitForIdle()
        save("reader-bar-trusted-en", compose.activity.window.decorView)
    }

    /** The same site where there is nothing to fetch: the line, and the offer to draw the page in a hidden window. */
    @Test
    fun theHiddenWindowOfferReadsLeftToRight() {
        compose.setContent { TheBar(note = offHere(), hiddenWindow = HiddenWindowOffer.OFFERED) }
        compose.waitForIdle()
        save("reader-bar-hidden-en", compose.activity.window.decorView)
    }

    /** The proof is running: a spinner in the icon's slot, at the icon's size, so the row cannot move. */
    @Test
    fun theSlotSaysTheProofIsRunning() {
        // The spinner animates forever, so the clock is driven by hand: waitForIdle would wait for an animation that
        // never finishes.
        compose.mainClock.autoAdvance = false
        compose.setContent { TheBar(note = offHere(), hiddenWindow = HiddenWindowOffer.TESTING) }
        compose.mainClock.advanceTimeBy(320)
        save("reader-bar-testing-en", compose.activity.window.decorView)
    }

    /** Proven and serving: the solid glyph, the one state that claims the path is working. */
    @Test
    fun aServedPageShowsTheSolidGlyph() {
        compose.setContent { TheBar(note = offHere(), hiddenWindow = HiddenWindowOffer.WORKING) }
        compose.waitForIdle()
        save("reader-bar-working-en", compose.activity.window.decorView)
    }

    /** The private window's chrome in English, the same state as the Arabic frame. */
    @Test
    fun aPrivateWindowDrawsItsOwnDarkChrome() {
        compose.setContent { ThePrivateBar() }
        compose.waitForIdle()
        save("private-bar-en", compose.activity.window.decorView)
    }

    /** A proof that failed: the outlined glyph, dimmed and not tappable, saying it is not available here. */
    @Test
    fun aRefusedSiteShowsTheDimmedGlyph() {
        compose.setContent { TheBar(note = offHere(), hiddenWindow = HiddenWindowOffer.REFUSED) }
        compose.waitForIdle()
        save("reader-bar-unavailable-en", compose.activity.window.decorView)
    }
    /** A rate limit being waited out: how long is left, and Stop still there to end it. */
    @Test
    fun theRateLimitWaitSaysHowLongIsLeft() {
        compose.setContent { TheBar(note = ENGINE_LABEL, waitSeconds = 45) }
        compose.waitForIdle()
        save("reader-bar-waiting-en", compose.activity.window.decorView)
    }

    /** His own per-minute limit holding a request back: its own line, no number, and Stop still there. */
    @Test
    fun theBudgetWaitSaysItIsWaitingOnTheLimit() {
        compose.setContent { TheBar(note = ENGINE_LABEL, budgetWaiting = true) }
        compose.waitForIdle()
        save("reader-bar-budget-waiting-en", compose.activity.window.decorView)
    }

    /** A rate limit that outlived its tries: the scan stopped here, and Resume carries on from this spot. */
    @Test
    fun aRateLimitThatStoppedTheScanSaysSoAndOffersResume() {
        compose.setContent {
            TheBar(
                note = ENGINE_LABEL,
                error = ApplicationProvider.getApplicationContext<Context>()
                    .getString(R.string.reader_rate_limited_stopped, ENGINE_LABEL),
                onResume = {},
            )
        }
        compose.waitForIdle()
        save("reader-bar-rate-limited-en", compose.activity.window.decorView)
    }

}

/** The engine label the trusted frame shows, the same string the reader passes. */
private const val ENGINE_LABEL = "Gemini 2.5 Flash"

/** The line the reader shows on a site whose prepare-ahead cannot run there. */
private fun offHere(): String =
    ApplicationProvider.getApplicationContext<Context>().getString(R.string.reader_prefetch_off_here)
