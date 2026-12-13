package com.smnexstudio.panelglass

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.PrivateWindowSession
import com.smnexstudio.panelglass.feature.library.HistoryScreen
import com.smnexstudio.panelglass.feature.library.LibraryScreen
import com.smnexstudio.panelglass.feature.library.LibraryViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivateWindowNavigationTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var db: PanelglassDb
    @get:Rule val rules = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            PrivateWindowSession.clearParked()
            if (::db.isInitialized) db.close()
        }
    }).around(compose)

    @Test fun keyboardGoOpensPrivateThenExitReturnsToSitesAndHistoryStillOpensInOneTap() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).build()
        val history = HistoryRepository(db)
        runBlocking { history.record("https://google.com/", "Older ordinary visit") }
        val settings = SettingsRepository(object : DataStore<Preferences> {
            override val data = MutableStateFlow<Preferences>(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        })
        val vm = ViewModelProvider(compose.activity, viewModelFactory {
            initializer { LibraryViewModel(SiteRepository(db, NavigationAllowList.none()), settings, history) }
        })[LibraryViewModel::class.java]
        lateinit var nav: NavHostController
        compose.setContent {
            PanelglassTheme {
                nav = rememberNavController()
                val origin = remember { Routes.SITES }
                NavHost(nav, startDestination = Routes.SITES) {
                    composable(Routes.SITES) {
                        LibraryScreen(onOpen = { error("Go opened an ordinary reader") }, onOpenSite = {},
                            onOpenPrivate = { url -> PrivateWindowSession.open(url); nav.openPrivateWindow() }, vm = vm)
                    }
                    composable(Routes.HISTORY) { HistoryScreen(onOpen = {}, vm = vm) }
                    composable("reader?private={private}", arguments = listOf(navArgument("private") {
                        type = NavType.StringType; defaultValue = ""
                    })) { entry ->
                        check(entry.arguments?.getString("private") == "true")
                        val page = checkNotNull(PrivateWindowSession.pageToOpen(true, ""))
                        Button(onClick = { PrivateWindowSession.stepOut(page); nav.exitPrivateWindow(origin) }) {
                            Text("Step out")
                        }
                    }
                }
            }
        }
        fun assertRoute(route: String) = compose.runOnIdle { assertEquals(route, nav.currentDestination?.route) }
        assertRoute(Routes.SITES)
        compose.onNode(hasSetTextAction()).performTextInput("بحث")
        compose.onNode(hasSetTextAction()).performImeAction()
        assertRoute("reader?private={private}")
        compose.onNodeWithText("Step out").performClick()
        assertRoute(Routes.SITES)
        compose.runOnIdle { nav.selectPanelglassTab(Routes.HISTORY) }
        assertRoute(Routes.HISTORY)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Older ordinary visit")).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { nav.selectPanelglassTab(Routes.SITES) }
        assertRoute(Routes.SITES)
    }
}
