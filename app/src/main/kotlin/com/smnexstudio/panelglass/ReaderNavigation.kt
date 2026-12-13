package com.smnexstudio.panelglass

import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController

internal fun NavHostController.openPrivateWindow() {
    navigate(Routes.privateWindow()) { launchSingleTop = true }
}

internal fun NavHostController.exitPrivateWindow(origin: String?) {
    val entry = origin?.let { route -> currentBackStack.value.lastOrNull { it.destination.route == route } }
    if (entry != null) popBackStack(entry.destination.id, inclusive = false) else popBackStack()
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
