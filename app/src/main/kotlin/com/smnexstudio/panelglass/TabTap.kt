package com.smnexstudio.panelglass

/**
 * What a tap on the bottom bar means, given the screens currently on the stack and the tab tapped.
 *
 * Three answers, and the bar used to have two: it went back to a screen of the tapped tab when one was under the top,
 * and otherwise opened the tab. When the tapped tab was *already* the top it opened it again, and a re-open of a tab
 * that is already showing does nothing visible - a tap the screen swallows, which is why getting back to a tab could
 * take two.
 *
 * A route counts as the tab it belongs to when it is the tab's own route or a screen under it (`studio/manga/12` is the
 * Studio's). The stack is passed in as routes, top last, so this is answered without a NavController and can be tested.
 */
internal sealed interface TabTap {
    /** The tapped tab is already the screen on top: nothing to do, and nothing to swallow. */
    data object AlreadyThere : TabTap

    /** A screen of the tapped tab is under the top: go back to it rather than opening the tab a second time. */
    data class BackTo(val route: String) : TabTap

    /** No screen of the tapped tab is open: open it. */
    data object Open : TabTap
}

/** The tab a route belongs to: `studio/manga/12?x=1` belongs to `studio`. */
internal fun tabOf(route: String): String = route.substringBefore('?').substringBefore('/')

internal fun tabTap(stack: List<String>, tab: String): TabTap {
    val top = stack.lastOrNull()
    if (top != null && tabOf(top) == tab) return TabTap.AlreadyThere
    // The nearest screen of that tab under the top is the one to return to: a tab's own root if it is there, else the
    // screen he was on in it, which is what "the Studio tab" means once a chapter is open.
    val below = stack.dropLast(1).lastOrNull { tabOf(it) == tab } ?: return TabTap.Open
    return TabTap.BackTo(below)
}
