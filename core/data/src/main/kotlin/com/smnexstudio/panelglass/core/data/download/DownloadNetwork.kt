package com.smnexstudio.panelglass.core.data.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Which networks model and language-pack downloads may use (Settings › Models & downloads › Download over Wi-Fi
 * only, `Settings.downloadWifiOnly`, Wi-Fi only by default). Kept in step with the setting by `PanelglassApp`; read
 * when a download is queued ([SystemDownloads.start], the ML Kit pack manager), so one already queued keeps the
 * networks it was queued with.
 */
object DownloadNetwork {
    @Volatile var wifiOnly: Boolean = true

    private var manager: ConnectivityManager? = null

    /** Called once by the app: this object answers what the phone is on without holding a Context of its own. */
    fun bind(context: Context) { manager = context.getSystemService(ConnectivityManager::class.java) }

    /**
     * Whether the phone has a connection at all now. Read when a download is asked for, not remembered: a pack is
     * fetched over minutes, and the phone may be on a different network by the end. A phone that cannot be asked
     * answers yes, so a gap in what the app can see never blocks a download.
     */
    val online: Boolean get() = runCatching {
        val cm = manager ?: return@runCatching true
        cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    /** Whether that connection is mobile data now, which is what "Wi-Fi only" refuses. */
    val metered: Boolean get() = runCatching { manager?.isActiveNetworkMetered == true }.getOrDefault(false)
}
