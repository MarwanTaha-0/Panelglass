package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.Site

/**
 * What the reader's first page is judged by: the settings it was opened under, and the site they were resolved against.
 *
 * The two switches are the site's own answer where it has one, and the default where it does not. They are read here
 * rather than at the two places that need them, so the page, the client and the screen cannot end up disagreeing about
 * which answer the page was opened on.
 */
internal data class FirstPage(val settings: Settings, val site: Site?) {

    /** Whether this page's requests are blocked. */
    val adBlock: Boolean get() = site?.adBlockEnabled ?: settings.adBlockDefault

    /** Whether the boxes this page draws itself are hidden. */
    val hideBoxes: Boolean get() = site?.hideAdBoxes ?: settings.hideAdBoxesDefault
}

/**
 * The first page, in the order it has to happen: what the page is judged by is read and set, and only then is the page
 * asked for.
 *
 * The order is not a preference. `MangaWebViewClient` decides what to hide as a page starts, so a load issued before the
 * switches were read ran the first page on the defaults whatever the site's own answer was: a site set to "stop hiding
 * ad boxes here" still had its boxes hidden on the page the reader opened on. It is a function of its own so a test can
 * hold that order down, with no WebView and no settings file.
 *
 * A read that fails still asks for the page: there is no answer to judge it by, so the client keeps the switches it
 * already holds, which is what the reader did before the order mattered. The failure itself carries on to the caller.
 */
internal suspend fun <T> readThenLoad(read: suspend () -> T, apply: (T) -> Unit, load: () -> Unit): T {
    val value = try {
        read()
    } catch (e: Throwable) {
        load()
        throw e
    }
    apply(value)
    load()
    return value
}
