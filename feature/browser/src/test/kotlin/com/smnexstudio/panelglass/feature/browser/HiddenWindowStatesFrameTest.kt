package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The four states of the hidden-window control, one above the other, each labelled, so he can look at all four at once
 * instead of comparing four separate pictures.
 *
 * The labels are the states as he named them, in the frame's own language; they are captions for the picture, not app
 * copy, which is why they live here. The fifth row is the case his rule adds: a page that accepts normal preparation
 * has no button at all, and a picture of that absence is the only way to show it.
 *
 * Two classes because the locale qualifiers have to sit on the class: on a method the frame keeps the window's own
 * language and direction, and would prove nothing about what he reads.
 */
@Composable
private fun Row(offer: HiddenWindowOffer, label: String, note: String?) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Text(label, color = Tokens.Ink, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 2.dp))
        Box(Modifier.fillMaxWidth().background(Tokens.Ink)) {
            ReaderBarActive(
                working = false, error = null, scanStep = null, scanSteps = 0, patchCount = 3,
                engineLabel = "Google · AR", note = note, hiddenWindow = offer,
                onCancelScan = {}, onStop = {},
            )
        }
    }
}

private const val NOTE_AR = "صفحة بلا مصدر للصورة"
private const val NOTE_EN = "a page with no image to fetch"

private fun save(name: String, view: View) {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h560dp-xxhdpi")
class HiddenWindowStatesArabicFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theFourStatesReadRightToLeft() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ReaderLocalizedFrame(AppTheme.DEFAULT) {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text("حالات زر النافذة المخفية", color = Tokens.Ink, fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp, bottom = 10.dp))
                    Row(HiddenWindowOffer.REFUSED, "١ · غير قابل للتفعيل (باهت)", NOTE_AR)
                    Row(HiddenWindowOffer.OFFERED, "٢ · غير مفعل", NOTE_AR)
                    Row(HiddenWindowOffer.TESTING, "٣ · لودينج جاري التفعيل (اختبار على أول صفحة)", NOTE_AR)
                    Row(HiddenWindowOffer.WORKING, "٤ · مفعل", NOTE_AR)
                    Row(HiddenWindowOffer.NONE, "الصفحة بتقبل التحضير العادي: مفيش زر خالص", note = null)
                }
            }
        }
        compose.mainClock.advanceTimeBy(320)
        save("hidden-window-states-ar", compose.activity.window.decorView)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h560dp-xxhdpi")
class HiddenWindowStatesEnglishFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theFourStatesReadLeftToRight() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ReaderLocalizedFrame(AppTheme.DEFAULT) {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text("States of the hidden-window button", color = Tokens.Ink, fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp, bottom = 10.dp))
                    Row(HiddenWindowOffer.REFUSED, "1 · Unavailable (dimmed)", NOTE_EN)
                    Row(HiddenWindowOffer.OFFERED, "2 · Off", NOTE_EN)
                    Row(HiddenWindowOffer.TESTING, "3 · Loading, activating (testing on the first page)", NOTE_EN)
                    Row(HiddenWindowOffer.WORKING, "4 · On", NOTE_EN)
                    Row(HiddenWindowOffer.NONE, "Page accepts normal preparation: no button at all", note = null)
                }
            }
        }
        compose.mainClock.advanceTimeBy(320)
        save("hidden-window-states-en", compose.activity.window.decorView)
    }
}
