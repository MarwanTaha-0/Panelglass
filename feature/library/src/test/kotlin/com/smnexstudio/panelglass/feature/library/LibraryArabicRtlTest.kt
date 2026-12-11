package com.smnexstudio.panelglass.feature.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.TextUtils
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.themeBackground
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/** The one saved site the screen is asked to draw, so its name and its pin are one node each in the frame. */
private const val SITE = "MangaDex"

/**
 * The Sites screen measured, not only photographed.
 *
 * The frames that came before this one were not evidence: the harness drew them, so an Arabic picture proved the harness
 * could force a direction, not that the screen reads right to left. Each test here asks the laid-out nodes where they
 * are and fails when a screen is laid out left to right: the site's name has to start at the right edge and its pin has
 * to sit at the left one, and the same screen in English has to be the mirror image. A screen that pins itself to the
 * left - a `Row` given a left `padding` instead of a start one, a fixed `TopLeft` alignment - moves both and goes red.
 *
 * Two classes because the qualifier has to sit on the class for the frame to read the language and direction it names.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class LibrarySitesArabicRtlTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SitesRig

    /** Guarded: a setup that failed leaves nothing to close, and the real failure should be the one reported. */
    @After fun closeTheDatabase() {
        if (::rig.isInitialized) rig.db.close()
    }

    @Test
    fun aSavedSiteIsLaidOutRightToLeft() {
        rig = SitesRig(context)
        compose.setContent { TheSitesScreen(rig.vm) }
        compose.waitForIdle()
        val middle = compose.activity.window.decorView.width / 2f
        val name = compose.onNodeWithText(SITE, useUnmergedTree = true).fetchSemanticsNode()
        val pin = compose.onNodeWithContentDescription(compose.activity.getString(UiR.string.cd_pin)).fetchSemanticsNode()
        assertTrue(
            "the name has to start at the right edge; it runs ${name.left()}..${name.right()} of a $middle px middle",
            name.right() > middle,
        )
        assertTrue(
            "the pin has to sit at the left end; it starts at ${pin.left()} of a $middle px middle",
            pin.left() < middle,
        )
        compose.activity.save("library-sites-ar")
    }
}

/** The same screen in English: the pair proves the measurement is the direction, not the shape of the row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class LibrarySitesEnglishRtlTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SitesRig

    /** Guarded: a setup that failed leaves nothing to close, and the real failure should be the one reported. */
    @After fun closeTheDatabase() {
        if (::rig.isInitialized) rig.db.close()
    }

    @Test
    fun aSavedSiteIsLaidOutLeftToRight() {
        rig = SitesRig(context)
        compose.setContent { TheSitesScreen(rig.vm) }
        compose.waitForIdle()
        val middle = compose.activity.window.decorView.width / 2f
        val name = compose.onNodeWithText(SITE, useUnmergedTree = true).fetchSemanticsNode()
        val pin = compose.onNodeWithContentDescription(compose.activity.getString(UiR.string.cd_pin)).fetchSemanticsNode()
        assertTrue("the name has to start at the left edge; it starts at ${name.left()}", name.left() < middle)
        assertTrue("the pin has to sit at the right end; it starts at ${pin.left()}", pin.left() > middle)
        compose.activity.save("library-sites-en")
    }
}

/**
 * The real screen over an in-memory database, with one site saved, so the card is the one the app draws rather than a
 * copy of it.
 */
private class SitesRig(context: Context) {
    val db: PanelglassDb = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
    val vm: LibraryViewModel

    init {
        val sites = SiteRepository(db, NavigationAllowList.onDisk(context))
        val settings = SettingsRepository(object : DataStore<Preferences> {
            private val state = MutableStateFlow<Preferences>(emptyPreferences())
            override val data: Flow<Preferences> get() = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = state.updateAndGet { transform(it) }
        })
        runBlocking { sites.add(Site(name = SITE, url = "https://mangadex.org/")) }
        vm = LibraryViewModel(sites, settings, HistoryRepository(db))
    }
}

/**
 * The screen the way the app draws it: the theme, and the direction the frame's own locale asks for.
 *
 * Robolectric's window stays left to right even under an Arabic qualifier, so the direction is read from the
 * configuration's locale rather than pinned to a constant: an Arabic frame comes out right to left and an English one
 * left to right, and neither can inherit the other's.
 */
@Composable
private fun TheSitesScreen(vm: LibraryViewModel) {
    val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        PanelglassTheme(AppTheme.DEFAULT) {
            Column(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT)) {
                LibraryScreen(onOpen = {}, onOpenSite = {}, onOpenPrivate = {}, vm = vm)
            }
        }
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
