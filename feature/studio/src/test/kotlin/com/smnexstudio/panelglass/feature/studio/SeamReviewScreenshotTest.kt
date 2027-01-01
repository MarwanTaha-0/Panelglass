package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The unit's own screen as it draws: the two pictures, the two lines, the pair it joins, and its state.
 *
 * The screen's own composable (`SeamReviewContent`) is drawn from a state the way the model would hand it over, with the
 * pictures this fixture writes: the layout, the two tabs, the badge and the answers are what is checked. The composed
 * picture is the composer's to produce and is checked where it is produced, not here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h900dp-xxhdpi")
class SeamReviewScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theUnitScreenInArabic() {
        val state = SeamReviewFixture.state(File(compose.activity.cacheDir, "seam-review-ar"), failed = true)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.White)) {
                        SeamReviewContent(state, onBack = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        SeamReviewFixture.save("seam-review-ar", compose.activity.window.decorView)
    }

    /**
     * A unit whose row is gone: the screen says the pages were read again, names the pair he pressed, and does not say
     * the unit was never there.
     *
     * This is what a re-read that pruned the row leaves behind. Before, the screen had nothing but the id, so the lookup
     * came back empty and the whole screen was one line saying the unit was not found.
     */
    @Test
    fun theUnitScreenOfAChangedUnit() {
        val pages = SeamReviewFixture.pages()
        // No line: the prune that took the row took the layer with it, which is what the screen really gets. The state
        // this draws is the one seamReviewOf returns after a re-read, not one with a line put back by hand.
        val state = SeamReview(
            unit = null, above = pages[0], below = pages[1], source = "",
            changed = true, loaded = true,
        )
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.White)) {
                        SeamReviewContent(state, onBack = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        SeamReviewFixture.save("seam-review-changed-ar", compose.activity.window.decorView)

        val activity = compose.activity
        compose.onNodeWithText(activity.getString(UiR.string.studio_seam_changed)).assertExists()
        compose.onNodeWithText(activity.getString(UiR.string.studio_seam_between, "2", "3")).assertExists()
        compose.onNodeWithText(activity.getString(UiR.string.studio_seam_gone)).assertDoesNotExist()
    }
}

/** The same screen in English, left to right, with the unit that has its line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h900dp-xxhdpi")
class SeamReviewEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theUnitScreenInEnglish() {
        val state = SeamReviewFixture.state(File(compose.activity.cacheDir, "seam-review-en"), failed = false)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.White)) {
                        SeamReviewContent(state, onBack = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        SeamReviewFixture.save("seam-review-en", compose.activity.window.decorView)
    }
}

/**
 * The unit he answered as not wanted: the screen says so, and the one action left is the one that takes the answer back.
 *
 * Captured because it is the only answer on this screen that can be undone, and a button that only exists on a state the
 * other two captures never draw is a button nobody looks at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h900dp-xxhdpi")
class SeamReviewIgnoredScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theUnitScreenOfAnIgnoredUnit() {
        val state = SeamReviewFixture.state(File(compose.activity.cacheDir, "seam-review-ignored"), failed = false, ignored = true)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.White)) {
                        SeamReviewContent(state, onBack = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        SeamReviewFixture.save("seam-review-ignored", compose.activity.window.decorView)
    }
}

/** The unit, its two pages and the two pictures both captures draw: one picture per locale, the same content. */
internal object SeamReviewFixture {
    fun pages() = listOf(
        StudioPage(
            id = 2, chapterId = 7, index = 1, file = "pages/b/original.png", width = 800, height = 1200,
            stages = setOf(StudioStage.TRANSLATED, StudioStage.REVIEWED),
        ),
        StudioPage(
            id = 3, chapterId = 7, index = 2, file = "pages/c/original.png", width = 800, height = 1200,
            stages = setOf(StudioStage.TRANSLATED),
        ),
    )

    fun unit(failed: Boolean, ignored: Boolean = false) = SeamRow(
        id = 1, unitId = "seam:2:20,14,200,26", hostPageId = 2, belowPageId = 3,
        boxLeft = 20, boxTop = 14, boxRight = 220, boxBottom = 26,
        bandWidth = 240, bandRows = 40, seamRow = 20, abovePageHeight = 360,
        failed = if (failed) {
            StudioTranslator.encode(
                com.smnexstudio.panelglass.core.model.EngineFailure.Unavailable(
                    com.smnexstudio.panelglass.core.model.EngineId.GOOGLE, StudioTranslator.SEAM_NOT_READ,
                ),
            )
        } else {
            null
        },
        attempts = 1, accepted = false, ignored = ignored, sourceText = "ماذا تفعل هنا؟", at = 0,
    )

    /** The state the screen draws: the unit between pages 2 and 3, with its two pictures. */
    fun state(root: File, failed: Boolean, ignored: Boolean = false): SeamReview {
        val pages = pages()
        root.apply { deleteRecursively(); mkdirs() }
        val before = picture(File(root, "before.png"), translated = false)
        val after = picture(File(root, "after.png"), translated = true)
        return SeamReview(
            unit = unit(failed, ignored), above = pages[0], below = pages[1],
            // The way round a manhwa is read: the page is English and the line the screen shows under "translation" is
            // the Arabic one. Written the other way round, the capture showed an Arabic original and an English
            // translation, which is not a case this screen ever draws.
            source = "What are you doing here?", target = "ماذا تفعل هنا؟",
            before = before, after = after, composing = false, loaded = true,
        )
    }

    /**
     * One crop of the join: the bubble's top half on the page above and its bottom half on the page below, split by the
     * join. [translated] draws the line inside it, the way the export's strip does.
     */
    private fun picture(file: File, translated: Boolean): Bitmap {
        val w = 400
        val h = 240
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFEFE7D6.toInt())
        val ink = android.graphics.Paint().apply { color = 0xFF20242B.toInt(); isAntiAlias = true }
        val paint = android.graphics.Paint().apply { color = 0xFFF7F3EA.toInt(); isAntiAlias = true }
        // A balloon split at the join: two halves, one on each side of the line.
        canvas.drawOval(android.graphics.RectF(60f, 10f, 340f, 120f), paint)
        canvas.drawOval(android.graphics.RectF(60f, 120f, 340f, 230f), paint)
        val stroke = android.graphics.Paint(ink).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f }
        canvas.drawOval(android.graphics.RectF(60f, 10f, 340f, 120f), stroke)
        canvas.drawOval(android.graphics.RectF(60f, 120f, 340f, 230f), stroke)
        val text = android.graphics.Paint(ink).apply {
            textSize = 30f
            textAlign = android.graphics.Paint.Align.CENTER
        }
        // Before: the page as printed, in English. After: the line the export draws across the join, in Arabic.
        if (translated) {
            canvas.drawText("ماذا تفعل", w / 2f, 88f, text)
            canvas.drawText("هنا؟", w / 2f, 178f, text)
        } else {
            canvas.drawText("What are you", w / 2f, 88f, text)
            canvas.drawText("doing here?", w / 2f, 178f, text)
        }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    fun save(name: String, view: View) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
