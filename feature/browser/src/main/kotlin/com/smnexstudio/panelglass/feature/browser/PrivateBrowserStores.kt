package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebViewFeature
import com.smnexstudio.panelglass.core.data.cache.PatchCache

/**
 * The one place that decides which kind of private window this device gets.
 *
 * Two things are decided here and nowhere else, so no screen can drift from the other:
 *
 * 1. Which store the window uses. The check is `WebViewFeature.isFeatureSupported(MULTI_PROFILE)` and it is made on
 *    every open, not once at startup and remembered: the answer changes when the user updates Android System WebView,
 *    and a remembered answer would keep a freshly updated phone on the shared jar until the next launch.
 * 2. What the window tells the user when the device has no profiles. [Choice.needsWebViewUpdate] is the screen's cue to
 *    show the update message and its button ([WEBVIEW_PLAY_URI]); the words are the screen's, the decision is here.
 *
 * The window still opens on such a device. That is deliberate: the fallback is a real one (the shared jar, cleared at
 * the open and again at the close), so a phone that cannot update is not locked out of the feature, it just gets the
 * weaker promise with the offer to fix it.
 */
object PrivateBrowserStores {

    /** The name the private window's profile is given. One name, so a leftover is always the same one to delete. */
    const val PROFILE_NAME: String = "private-window"

    /**
     * Android System WebView on Play, for the button the update message carries.
     *
     * The package is the Play build of WebView. On a phone where WebView is the AOSP build this resolves to nothing,
     * which is why the screen must also let the user carry on with the window instead of trapping them on the button.
     */
    const val WEBVIEW_PLAY_URI: String = "market://details?id=com.google.android.webview"

    /**
     * The store for this device, and whether the user should be offered the WebView update that would make the private
     * window a profile of its own.
     */
    data class Choice(
        val store: PrivateBrowserStore,
        val needsWebViewUpdate: Boolean,
    )

    /**
     * Picks the store for this open.
     *
     * [multiProfileSupported] is a parameter with the real check as its default, so the decision can be tested without a
     * device; the default is the only place the platform is asked.
     */
    fun forDevice(
        context: Context,
        patches: PatchCache,
        currentWebView: () -> WebView? = { null },
        multiProfileSupported: () -> Boolean = { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) },
    ): Choice = storeFor(
        multiProfileSupported = multiProfileSupported,
        shared = { SharedBrowserStore.real(context, patches, currentWebView) },
        profile = { ProfileBrowserStore.real(context, patches, PROFILE_NAME, currentWebView) },
    )

    /**
     * The decision on its own, with the two stores supplied.
     *
     * Split out for two reasons: it is the only branch in this object, so it is the only thing worth a test, and it asks
     * the support check exactly once per call, which is what makes "checked at the moment of the open" true rather than
     * a comment.
     */
    fun storeFor(
        multiProfileSupported: () -> Boolean,
        shared: () -> PrivateBrowserStore,
        profile: () -> PrivateBrowserStore,
    ): Choice =
        if (multiProfileSupported()) {
            Choice(profile(), needsWebViewUpdate = false)
        } else {
            Choice(shared(), needsWebViewUpdate = true)
        }
}
