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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import com.smnexstudio.panelglass.core.ui.PrivateWindowSession
import com.smnexstudio.panelglass.core.ui.themeBackground
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The whole Sites window in the two states that matter for the return bar: nothing parked, and a session parked.
 *
 * The parked state is the one he asked about: the entry button and the return bar sit two lines apart, and both carried
 * the same picture. Drawn through the provider that sets the direction from the frame's own locale, because Robolectric
 * leaves the window left to right under an Arabic qualifier.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h720dp-xxhdpi")
class SitesScreenArabicFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var vm: LibraryViewModel

    private fun setUpScreen() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val sites = SiteRepository(db, NavigationAllowList.onDisk(context))
        val settings = SettingsRepository(object : DataStore<Preferences> {
            private val state = MutableStateFlow<Preferences>(emptyPreferences())
            override val data: Flow<Preferences> get() = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = state.updateAndGet { transform(it) }
        })
        runBlocking {
            sites.add(Site(name = "MangaDex", url = "https://mangadex.org/"))
            sites.add(Site(name = "Inkwell", url = "https://comics.example.org/"))
        }
        vm = LibraryViewModel(sites, settings, HistoryRepository(db))
    }

    @After fun tearDown() {
        PrivateWindowSession.clearParked()
        db.close()
    }

    private fun draw(name: String) {
        compose.waitForIdle()
        val view: View = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun TheScreen() {
        val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            PanelglassTheme(AppTheme.DEFAULT) {
                Column(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT)) {
                    LibraryScreen(onOpen = {}, onOpenSite = {}, onOpenPrivate = {}, vm = vm)
                }
            }
        }
    }

    @Test
    fun nothingParked() {
        setUpScreen()
        compose.setContent { TheScreen() }
        draw("sites-1-nothing-parked-ar")
    }

    @Test
    fun aSessionParked() {
        setUpScreen()
        PrivateWindowSession.stepOut("https://mangadex.org/chapter/6f2a1c")
        compose.setContent { TheScreen() }
        draw("sites-2-session-parked-ar")
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h720dp-xxhdpi")
class SitesScreenEnglishFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var vm: LibraryViewModel

    private fun setUpScreen() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val sites = SiteRepository(db, NavigationAllowList.onDisk(context))
        val settings = SettingsRepository(object : DataStore<Preferences> {
            private val state = MutableStateFlow<Preferences>(emptyPreferences())
            override val data: Flow<Preferences> get() = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = state.updateAndGet { transform(it) }
        })
        runBlocking {
            sites.add(Site(name = "MangaDex", url = "https://mangadex.org/"))
            sites.add(Site(name = "Inkwell", url = "https://comics.example.org/"))
        }
        vm = LibraryViewModel(sites, settings, HistoryRepository(db))
    }

    @After fun tearDown() {
        PrivateWindowSession.clearParked()
        db.close()
    }

    private fun draw(name: String) {
        compose.waitForIdle()
        val view: View = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun TheScreen() {
        val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            PanelglassTheme(AppTheme.DEFAULT) {
                Column(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT)) {
                    LibraryScreen(onOpen = {}, onOpenSite = {}, onOpenPrivate = {}, vm = vm)
                }
            }
        }
    }

    @Test
    fun nothingParked() {
        setUpScreen()
        compose.setContent { TheScreen() }
        draw("sites-1-nothing-parked-en")
    }

    @Test
    fun aSessionParked() {
        setUpScreen()
        PrivateWindowSession.stepOut("https://mangadex.org/chapter/6f2a1c")
        compose.setContent { TheScreen() }
        draw("sites-2-session-parked-en")
    }
}
