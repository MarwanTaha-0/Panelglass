package com.smnexstudio.panelglass

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController

internal fun NavHostController.openPrivateWindow() {
    navigate(Routes.privateWindow()) { launchSingleTop = true }
}

/** Sites is home; an ordinary pop can uncover History or a restored tab stack instead. */
internal fun NavHostController.returnToSites() {
    if (currentDestination?.route == Routes.SITES) return
    if (!popBackStack(Routes.SITES, inclusive = false)) {
        navigate(Routes.SITES) {
            popUpTo(graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
}

/** System Back on a top-level tab returns home. Nested screens retain their own local Back behavior. */
@Composable
internal fun SitesTabBack(nav: NavHostController, route: String?) {
    BackHandler(enabled = route in setOf(Routes.HISTORY, Routes.RUNNING, Routes.STUDIO)) {
        nav.returnToSites()
    }
}

internal fun NavHostController.selectPanelglassTab(route: String) {
    when (val tap = tabTap(currentBackStack.value.mapNotNull { it.destination.route }, route)) {
        TabTap.AlreadyThere -> Unit
        is TabTap.BackTo -> currentBackStack.value.lastOrNull { it.destination.route == tap.route }?.let {
            popBackStack(it.destination.id, inclusive = false)
        }
        TabTap.Open -> navigate(if (route == "settings") Routes.settings() else route) {
            popUpTo(graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}
