package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * The connection the phone is on, as far as prepare-ahead cares.
 *
 * [UNKNOWN] is what the platform says when it will not answer: no `ACCESS_NETWORK_STATE` permission, no active network
 * at all, or a connection whose transport it does not report. It is a distinct answer from [MOBILE] on purpose, because
 * the two lead to different decisions: one is a fact about his data, the other is a gap in what the app can see.
 */
enum class PrefetchNetwork { WIFI, ETHERNET, MOBILE, OTHER, UNKNOWN }

/**
 * Whether prepare-ahead may run on [network] under [wifiOnly].
 *
 * Only a metered mobile connection is refused, and only when the setting asks for Wi-Fi only. Everything else runs,
 * including [PrefetchNetwork.UNKNOWN]: a phone that will not say what it is on, or an app that was not allowed to ask,
 * must not lose a feature over it. This is the rule for the pages below the one he is reading; the page on screen never
 * comes through here, so a reader on mobile data still gets the chapter he opened.
 */
fun prefetchAllowed(wifiOnly: Boolean, network: PrefetchNetwork): Boolean =
    !wifiOnly || network != PrefetchNetwork.MOBILE

/**
 * What the phone is on now, or [UNKNOWN] when it cannot be established.
 *
 * `getNetworkCapabilities` throws without the permission, and a VPN whose underlying transport the platform does not
 * report has no transport this app can judge, so both end as [UNKNOWN] and [prefetchAllowed] lets the work run.
 */
fun currentPrefetchNetwork(context: Context): PrefetchNetwork {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return PrefetchNetwork.UNKNOWN
    val caps = runCatching { cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } }.getOrNull()
        ?: return PrefetchNetwork.UNKNOWN
    return when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> PrefetchNetwork.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> PrefetchNetwork.ETHERNET
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> PrefetchNetwork.MOBILE
        else -> PrefetchNetwork.OTHER
    }
}

/**
 * The hidden-window control on the connection the phone is on.
 *
 * That control exists only to prepare pages ahead, and prepare-ahead does not run on a network the setting refuses.
 * Drawn there it would be a button that does nothing: the tap records the ask, and the proof behind it never runs. So it
 * is withheld rather than drawn dead, and it comes back on its own the next time the reader is on Wi-Fi.
 */
fun hiddenWindowOfferOnNetwork(offer: HiddenWindowOffer, prepareAheadMayRun: Boolean): HiddenWindowOffer =
    if (prepareAheadMayRun) offer else HiddenWindowOffer.NONE
