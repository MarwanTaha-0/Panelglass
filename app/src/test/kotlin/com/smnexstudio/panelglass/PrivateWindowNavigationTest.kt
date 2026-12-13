package com.smnexstudio.panelglass

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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
import androidx.navigation.compose.currentBackStackEntryAsState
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
import com.smnexstudio.panelglass.core.ui.R as UiR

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

    @Test fun keyboardGoIsOrdinaryAndPrivateExitAndTabBackReturnDirectlyToSites() {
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
                val backStack by nav.currentBackStackEntryAsState()
                NavHost(nav, startDestination = Routes.SITES) {
                    composable(Routes.SITES) {
                        LibraryScreen(onOpen = { url -> nav.navigate(Routes.reader(url)) }, onOpenSite = {},
                            onOpenPrivate = { url -> PrivateWindowSession.open(url); nav.openPrivateWindow() }, vm = vm)
                    }
                    composable(Routes.HISTORY) { HistoryScreen(onOpen = {}, vm = vm) }
                    composable(Routes.RUNNING) { Text("Running tab") }
                    composable(Routes.READER, arguments = listOf("url", "engine", "src", "tgt", "start", "site", "ext", "private").map {
                        navArgument(it) { type = NavType.StringType; defaultValue = "" }
                    }) { entry ->
                        val private = entry.arguments?.getString("private") == "true"
                        Button(onClick = {
                            if (private) PrivateWindowSession.stepOut(checkNotNull(PrivateWindowSession.pageToOpen(true, "")))
                            nav.returnToSites()
                        }) { Text(if (private) "Step out" else "Leave ordinary reader") }
                    }
                }
                SitesTabBack(nav, backStack?.destination?.route)
            }
        }
        fun assertRoute(route: String) = compose.runOnIdle { assertEquals(route, nav.currentDestination?.route) }
        assertRoute(Routes.SITES)
        compose.runOnIdle { nav.selectPanelglassTab(Routes.HISTORY) }
        assertRoute(Routes.HISTORY)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Older ordinary visit")).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertRoute(Routes.SITES)

        compose.onNode(hasSetTextAction()).performTextInput("بحث")
        compose.onNode(hasSetTextAction()).performImeAction()
        assertRoute(Routes.READER)
        compose.runOnIdle {
            val args = checkNotNull(nav.currentBackStackEntry?.arguments)
            assertEquals("", args.getString("private"))
            val address = android.net.Uri.parse(checkNotNull(args.getString("url")))
            assertEquals("www.google.com", address.host)
            assertEquals("بحث", address.getQueryParameter("q"))
        }
        compose.onNodeWithText("Leave ordinary reader").performClick()
        assertRoute(Routes.SITES)
        compose.onNodeWithContentDescription(context.getString(UiR.string.cd_private_closed)).performClick()
        assertRoute(Routes.READER)
        compose.runOnIdle { assertEquals("true", nav.currentBackStackEntry?.arguments?.getString("private")) }
        compose.onNodeWithText("Step out").performClick()
        assertRoute(Routes.SITES)
        compose.runOnIdle { nav.selectPanelglassTab(Routes.HISTORY) }
        assertRoute(Routes.HISTORY)
        compose.runOnIdle { nav.selectPanelglassTab(Routes.RUNNING) }
        assertRoute(Routes.RUNNING)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertRoute(Routes.SITES)
    }
}
