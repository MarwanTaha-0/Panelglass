package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.text.TextUtils
import android.view.View
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/**
 * The one ask for writing in the library, drawn in both directions: Arabic on the right, English on the left, with the
 * series name in Latin sitting where the sentence puts it.
 *
 * Two classes because the locale qualifiers have to be on the class: set on a single method, the frame came out in the
 * window's own direction and proved nothing about what he sees.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class CoverWriteDialogArabicScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theAskReadsRightToLeft() {
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2)).padding(16.dp)) {
                    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(24.dp)).padding(22.dp)) {
                        CoverWriteAsk("Solo Leveling", onAllow = {}, onNotNow = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        capture(compose, "cover-write-ar.png")
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class CoverWriteDialogEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theAskReadsLeftToRight() {
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2)).padding(16.dp)) {
                    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(24.dp)).padding(22.dp)) {
                        CoverWriteAsk("Solo Leveling", onAllow = {}, onNotNow = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        capture(compose, "cover-write-en.png")
    }
}

/** The dialog's own window is drawn, not the activity's: a dialog is a second window and the activity's frame is empty. */
private fun capture(rule: androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, ComponentActivity>, name: String) {
    val window = ShadowDialog.getLatestDialog()?.window ?: rule.activity.window
    // A dialog is a window of its own, so the frame's direction does not reach it and Robolectric keeps it left to
    // right. The window's own direction is set from the locale instead, which is what the phone does for it.
    val rtl = TextUtils.getLayoutDirectionFromLocale(rule.activity.resources.configuration.locales[0]) == View.LAYOUT_DIRECTION_RTL
    window.decorView.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    window.decorView.requestLayout()
    rule.waitForIdle()
    val view = window.decorView
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    val dir = File("build/screenshots").apply { mkdirs() }
    File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
