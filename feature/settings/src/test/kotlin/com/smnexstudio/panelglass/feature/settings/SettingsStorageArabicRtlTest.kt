package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.TextUtils
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * Settings › Storage measured, not only photographed.
 *
 * The page is a stack of rows that all read start-to-end: a colour dot at the reading start, the name and its size
 * under it, the figure at the far end. In an Arabic window the dot has to be at the right edge and the row's name has to
 * start there with it, so a row laid out left to right moves the name to the wrong half of the screen and this goes red.
 * The same page in English has to be the mirror image, which is what makes the measurement about the direction rather
 * than about the row's own shape.
 *
 * Two classes because the qualifier has to sit on the class for the frame to read the language and direction it names.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class SettingsStorageArabicRtlTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The rig closes after the frame is gone: closing the database under a screen that is still reading it fails the
    // next test instead of this one.
    @get:Rule val rules: RuleChain =
        RuleChain.outerRule(object : ExternalResource() { override fun after() = rig.close() }).around(compose)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SettingsRig

    @Test
    fun theStorageRowsAreLaidOutRightToLeft() {
        rig = SettingsRig(context)
        compose.setContent { TheSettingsScreen(rig.vm()) }
        compose.waitForIdle()
        compose.onNodeWithText(string(UiR.string.settings_storage)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val middle = compose.activity.window.decorView.width / 2f
        val models = compose.onNodeWithText(string(UiR.string.set_storage_models), useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(
            "the row's name has to start at the right edge; it runs ${models.left()}..${models.right()} of a $middle px middle",
            models.right() > middle,
        )
        compose.activity.save("settings-storage-ar")
    }

    private fun string(id: Int): String = compose.activity.getString(id)
}

/** The same page in English: the pair proves the measurement is the direction, not the shape of the row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class SettingsStorageEnglishRtlTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain =
        RuleChain.outerRule(object : ExternalResource() { override fun after() = rig.close() }).around(compose)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SettingsRig

    @Test
    fun theStorageRowsAreLaidOutLeftToRight() {
        rig = SettingsRig(context)
        compose.setContent { TheSettingsScreen(rig.vm()) }
        compose.waitForIdle()
        compose.onNodeWithText(string(UiR.string.settings_storage)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val middle = compose.activity.window.decorView.width / 2f
        val models = compose.onNodeWithText(string(UiR.string.set_storage_models), useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("the row's name has to start at the left edge; it starts at ${models.left()}", models.left() < middle)
        compose.activity.save("settings-storage-en")
    }

    private fun string(id: Int): String = compose.activity.getString(id)
}

/**
 * The page the way the app draws it: the theme, and the direction the frame's own locale asks for.
 *
 * Robolectric's window stays left to right even under an Arabic qualifier, so the direction is read from the
 * configuration's locale rather than pinned to a constant.
 */
@Composable
private fun TheSettingsScreen(vm: SettingsViewModel) {
    val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
    }
}

/** A node's own left edge in the window, in pixels: where the layout put it, not where it was asked to go. */
private fun SemanticsNode.left(): Float = positionInRoot.x

/** A node's own right edge in the window, in pixels. */
private fun SemanticsNode.right(): Float = positionInRoot.x + size.width

/** The window is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
private fun ComponentActivity.save(name: String) {
    val dir = File("build/screenshots").apply { mkdirs() }
    val view: View = window.decorView
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
