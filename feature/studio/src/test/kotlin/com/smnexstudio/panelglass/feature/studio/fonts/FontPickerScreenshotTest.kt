package com.smnexstudio.panelglass.feature.studio.fonts

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.smnexstudio.panelglass.core.model.CatalogueFontState
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.UserFont
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.core.ui.fonts.FontBrowser
import com.smnexstudio.panelglass.core.ui.fonts.FontChoices
import com.smnexstudio.panelglass.core.ui.fonts.FontDownloads
import com.smnexstudio.panelglass.core.ui.fonts.LocalFontDownloads
import com.smnexstudio.panelglass.feature.studio.LocalizedFrame
import com.smnexstudio.panelglass.core.ui.R as UiR
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
class FontPickerScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theArabicPickerShowsTransferStatesAndAnExistingLocalFace() = capturePicker("ar")

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theEnglishPickerShowsTransferStatesAndAnExistingLocalFace() = capturePicker("en")

    /**
     * With "download over Wi-Fi only" on, a row that offers a download does not claim it will use his data: the transfer
     * waits for Wi-Fi instead. The sentence is only true when the switch lets the download use that connection.
     */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun thePickerDoesNotClaimMobileDataWhenTheSwitchHoldsDownloadsForWifi() {
        val activity = compose.activity
        val oldDir = StudioFonts.userDir
        StudioFonts.init(activity)
        val states = MutableStateFlow<Map<String, CatalogueFontState>>(emptyMap())
        val downloads = FontDownloads(states, { _, _, _ -> }, { _, _, _ -> }, {}, metered = { true }, wifiOnly = { true })
        try {
            compose.setContent {
                LocalizedFrame {
                    CompositionLocalProvider(LocalFontDownloads provides downloads) {
                        FontBrowser(
                            null, Lang.AR, FontRole.DIALOGUE,
                            FontChoices(listOf("cat:amiri"), null, {}, {}),
                            onFont = {}, onBack = {},
                        )
                    }
                }
            }
            compose.waitForIdle()
            compose.onNodeWithContentDescription(activity.getString(UiR.string.cd_font_download, "Amiri")).assertExists()
            assertTrue(
                "a row says the download will use mobile data while the switch holds it for Wi-Fi",
                compose.onAllNodesWithText(activity.getString(UiR.string.font_download_uses_data))
                    .fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            StudioFonts.userDir = oldDir
        }
    }

    private fun capturePicker(language: String) {
        val activity = compose.activity
        val oldDir = StudioFonts.userDir
        StudioFonts.init(activity)
        val temporary = File(activity.cacheDir, "font-picker-screenshot").apply { mkdirs() }
        StudioFonts.userDir = temporary
        val local = UserFont("user:fixture", "My Amiri", "Amiri", mapOf("regular" to "fixture.ttf"), setOf("arabic"))
        // Use a real bundled TTF to draw the local row, with an imported family's name supplied by the test.
        activity.assets.open("fonts/tajawal/Tajawal-Regular.ttf").use { from ->
            File(temporary, "fixture.ttf").outputStream().use { from.copyTo(it) }
        }
        StudioFonts.setUserFonts(listOf(local))
        val states = MutableStateFlow<Map<String, CatalogueFontState>>(mapOf(
            // Queued and held for Wi-Fi: the row has to say what it waits for, and offer to start now.
            "cat:noto_naskh_arabic" to CatalogueFontState.WaitingForWifi,
            "cat:scheherazade_new" to CatalogueFontState.Failed,
            // A family already on the phone, which is the row that offers the delete.
            "cat:amiri" to CatalogueFontState.Ready,
        ))
        var requested: String? = null
        var requestedNow: String? = null
        var selected: String? = null
        // On mobile data with the Wi-Fi-only switch off, so the row that offers a download is the row that says it will use
        // his data: that sentence is part of the picture, and a row held for Wi-Fi shows the wait and the way past it.
        val downloads = FontDownloads(
            states, { font, _, _ -> requested = font.id }, { font, _, _ -> requestedNow = font.id }, {},
            metered = { true }, wifiOnly = { false },
        )
        try {
            compose.setContent {
                LocalizedFrame {
                    CompositionLocalProvider(LocalFontDownloads provides downloads) {
                        FontBrowser(
                            null, Lang.AR, FontRole.DIALOGUE,
                            FontChoices(listOf("cat:amiri", "cat:lateef", "cat:noto_naskh_arabic", "cat:scheherazade_new"), null, {}, {}),
                            onFont = { selected = it }, onBack = {},
                        )
                    }
                }
            }
            compose.waitForIdle()
            if (language == "ar") {
                compose.onNodeWithText("37 خطًا").assertExists()
                compose.onNodeWithText("موجود عندك").assertExists()
            } else {
                compose.onNodeWithText("On this device").assertExists()
            }
            // A family that is not on the phone still draws its own sentence: the row's sample line is the family's
            // preview face, while the row's name stays in the interface typeface.
            assertNotNull(
                "Amiri has no dialogue preview, so no row can draw in its own face",
                StudioFonts.previewFace("cat:amiri", FontRole.DIALOGUE),
            )
            assertTrue(
                "no row drew the dialogue sample, so the previews are not reaching the picker",
                compose.onAllNodesWithText(StudioFonts.sample(Lang.AR, FontRole.DIALOGUE)).fetchSemanticsNodes().isNotEmpty(),
            )
            // The row's button names its family: without it a screen reader hears the same "Download" on every row and
            // cannot say which font it is about to fetch, or which one it is about to delete.
            compose.onNodeWithContentDescription(activity.getString(UiR.string.cd_font_download, "Lateef")).assertExists()
            compose.onNodeWithContentDescription(activity.getString(UiR.string.cd_font_delete, "Amiri")).assertExists()
            // On mobile data, the row that offers the download says so before the tap: his rule is that a font may use
            // any connection, so the cost is stated rather than taken away.
            assertTrue(
                "a row offering a download on mobile data does not say so",
                compose.onAllNodesWithText(activity.getString(UiR.string.font_download_uses_data))
                    .fetchSemanticsNodes().isNotEmpty(),
            )
            // A transfer held for Wi-Fi is not a dead button: the row says what it waits for and offers the way past it.
            assertTrue(
                "a row held for Wi-Fi does not say what it is waiting for",
                compose.onAllNodesWithText(activity.getString(UiR.string.download_waiting_wifi))
                    .fetchSemanticsNodes().isNotEmpty(),
            )
            compose.onAllNodesWithText(activity.getString(UiR.string.font_download_now))[0]
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle { assertEquals("cat:noto_naskh_arabic", requestedNow) }
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File("build/screenshots").apply { mkdirs() }.resolve("studio-catalogue-picker-$language.png").outputStream()
                .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()

            compose.onNodeWithText("Lateef").performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle {
                assertEquals("cat:lateef", requested)
                assertNull("the unavailable row must not apply a fallback", selected)
            }
            compose.onNodeWithText("Amiri").performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle { assertEquals(local.id, selected) }
        } finally {
            StudioFonts.setUserFonts(emptyList())
            StudioFonts.userDir = oldDir
            temporary.deleteRecursively()
        }
    }
}
