package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

private const val ADDRESS = "https://mangadex.org/title/6f2a1c"

/**
 * The reader's bar measured, not only photographed.
 *
 * The bar is the reader's whole direction in one row: the way out at the reading start, the address pill after it, the
 * menu at the far end, and inside the pill the shield at the pill's own start, in front of the address. In an Arabic
 * window the way out has to sit at the right edge, the menu at the left one, and the shield to the right of the address
 * it guards; the same bar in English has to be the mirror image. The address itself stays left to right in both, which
 * `AddressDirectionTest` holds, so the two tests together say the bar is mirrored and the address inside it is not.
 *
 * What is drawn here is the reader's real top bar. The screen below it is a `WebView` and a view model that needs the
 * engine registry, the language packs, the page translator and the warm-up, so the reader's whole screen is not
 * reachable from a unit test; its bar is, and the bar is where the direction shows.
 *
 * Two classes because the qualifier has to sit on the class for the frame to read the language and direction it names.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class ReaderBarArabicRtlTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theReadersBarIsLaidOutRightToLeft() {
        compose.setContent { TheReaderBar() }
        compose.waitForIdle()
        val middle = compose.activity.window.decorView.width / 2f
        val back = compose.onNodeWithContentDescription(string(UiR.string.cd_back)).fetchSemanticsNode()
        val menu = compose.onNodeWithContentDescription(string(UiR.string.cd_more)).fetchSemanticsNode()
        val shield = compose.onNodeWithContentDescription(string(UiR.string.reader_adblock_turn_off)).fetchSemanticsNode()
        val address = compose.onNodeWithText(ADDRESS).fetchSemanticsNode()
        assertTrue(
            "the way out has to sit at the right edge; it starts at ${back.left()} of a $middle px middle",
            back.left() > middle,
        )
        assertTrue("the menu has to sit at the left end; it starts at ${menu.left()}", menu.left() < middle)
        assertTrue(
            "the shield has to sit to the right of the address it guards; shield ${shield.left()}, address ${address.left()}",
            shield.left() > address.left(),
        )
        compose.activity.save("reader-bar-ar")
    }

    private fun string(id: Int): String = compose.activity.getString(id)
}

/** The same bar in English: the pair proves the measurement is the direction, not the shape of the row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class ReaderBarEnglishRtlTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theReadersBarIsLaidOutLeftToRight() {
        compose.setContent { TheReaderBar() }
        compose.waitForIdle()
        val middle = compose.activity.window.decorView.width / 2f
        val back = compose.onNodeWithContentDescription(string(UiR.string.cd_back)).fetchSemanticsNode()
        val menu = compose.onNodeWithContentDescription(string(UiR.string.cd_more)).fetchSemanticsNode()
        val shield = compose.onNodeWithContentDescription(string(UiR.string.reader_adblock_turn_off)).fetchSemanticsNode()
        val address = compose.onNodeWithText(ADDRESS).fetchSemanticsNode()
        assertTrue("the way out has to sit at the left edge; it starts at ${back.left()}", back.left() < middle)
        assertTrue("the menu has to sit at the right end; it starts at ${menu.left()}", menu.left() > middle)
        assertTrue(
            "the shield has to sit to the left of the address it guards; shield ${shield.left()}, address ${address.left()}",
            shield.left() < address.left(),
        )
        compose.activity.save("reader-bar-en")
    }

    private fun string(id: Int): String = compose.activity.getString(id)
}

/** The reader's own bar, in the reader's own frame: ink ground, translation on, ad blocking on. */
@Composable
private fun TheReaderBar() {
    ReaderLocalizedFrame(AppTheme.DEFAULT) {
        Box(Modifier.fillMaxSize().background(Tokens.Ink)) {
            ReaderTopBar(
                privateWindow = false,
                url = ADDRESS,
                onUrlChange = {},
                onGo = {},
                adBlockEnabled = true,
                onToggleAdBlock = {},
                menuOpen = false,
                onMenuOpen = {},
                onMenuDismiss = {},
                onBack = {},
            ) {}
        }
    }
}

/** A node's own left edge in the window, in pixels: where the layout put it, not where it was asked to go. */
private fun SemanticsNode.left(): Float = positionInRoot.x

/** The window is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
private fun ComponentActivity.save(name: String) {
    val dir = File("build/screenshots").apply { mkdirs() }
    val view: View = window.decorView
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
