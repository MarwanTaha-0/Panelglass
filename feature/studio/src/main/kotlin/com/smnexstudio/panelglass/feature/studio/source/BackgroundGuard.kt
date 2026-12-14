package com.smnexstudio.panelglass.feature.studio.source

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the phone will let a batch keep running after he leaves the app, and the way to the screen that changes it.
 *
 * A batch runs for as long as the pages take, and he leaves the app while it does. Android's power saving (Doze and App
 * Standby) defers an app's work once it is idle or in the background, which is a batch that stops halfway with nothing
 * said. The state that decides it is whether the app is on the device's power allowlist, and `isIgnoringBatteryOptimizations`
 * answers that without any permission of its own.
 */
@Singleton
open class BackgroundGuard @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * True when the app is on the power allowlist, or when the device does not answer the question at all.
     *
     * A phone that cannot say is not a phone to hold a batch back for: the answer is only used to decide whether to ask.
     */
    open fun mayRunInBackground(): Boolean {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { power.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
    }

    /**
     * The settings pages that turn the restriction off, most specific first.
     *
     * The first asks the system to put this app on the allowlist and shows a dialog for this app alone, which is the one
     * place he does not have to hunt for it. The second opens the list of every app that may ignore optimisations, and
     * the third the app's own details page: both are worse, and both exist because a device may refuse the first.
     */
    fun settingsChain(): List<Intent> {
        val pkg = Uri.parse("package:" + context.packageName)
        return listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg),
        )
    }

    /** Opens the first settings page this device takes; false when it takes none. */
    fun openSettings(): Boolean {
        val chain = settingsChain()
        val opens = { intent: Intent ->
            runCatching { intent.resolveActivity(context.packageManager) != null }.getOrDefault(false)
        }
        val target = firstAvailable(chain, opens) ?: chain.last()
        return runCatching {
            context.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }

    companion object {
        /** The first entry in [chain] the device will open, or null when it will open none of them. */
        fun <T> firstAvailable(chain: List<T>, canOpen: (T) -> Boolean): T? = chain.firstOrNull(canOpen)
    }
}
