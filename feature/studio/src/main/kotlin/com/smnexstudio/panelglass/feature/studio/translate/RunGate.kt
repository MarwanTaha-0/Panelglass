package com.smnexstudio.panelglass.feature.studio.translate

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.engine.local.LocalModelUse
import com.smnexstudio.panelglass.core.model.EngineId
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import com.smnexstudio.panelglass.core.ui.R as UiR

/** Why a Studio run is waiting between pages. */
enum class PauseReason {
    /** The user paused it (the notification or the chapter screen). */
    USER,
    /** The phone reports a severe thermal state. */
    HOT,
    /** An on-device run with Settings' "only while charging" on, and no charger. */
    CHARGER,
    /** Battery Saver is on and the phone is not charging. */
    BATTERY_SAVER,
    /** The battery is below [RunRules.LOW_BATTERY] % and the phone is not charging. */
    BATTERY_LOW,
    /** A cloud engine with no network. */
    OFFLINE,
    /** The reader is translating the screen with the on-device model the run needs. */
    READER,
}

/**
 * The words for one pause, in one place for every surface that shows it.
 *
 * The notification has always said why a run waits; the progress sheet said nothing, and the Running tab called a batch
 * the phone had held "Working". One sentence for one pause, so the three cannot disagree about what the batch is doing.
 */
internal fun pauseTextRes(reason: PauseReason): Int = when (reason) {
    PauseReason.USER -> UiR.string.studio_paused
    PauseReason.HOT -> UiR.string.studio_paused_hot
    PauseReason.CHARGER -> UiR.string.studio_paused_charger
    PauseReason.BATTERY_SAVER -> UiR.string.studio_paused_saver
    PauseReason.BATTERY_LOW -> UiR.string.studio_paused_battery
    PauseReason.OFFLINE -> UiR.string.studio_paused_offline
    PauseReason.READER -> UiR.string.studio_paused_reader
}

/** [pauseTextRes] as a string, in a composition: the battery line names the level the run waits for. */
@Composable
internal fun pauseText(reason: PauseReason): String {
    val id = pauseTextRes(reason)
    return if (reason == PauseReason.BATTERY_LOW) stringResource(id, RunRules.LOW_BATTERY) else stringResource(id)
}

/** What the phone is like right now, as far as a run cares. */
data class DeviceState(
    val severeThermal: Boolean = false,
    val batterySaver: Boolean = false,
    /** 0–100. */
    val batteryPercent: Int = 100,
    val charging: Boolean = false,
    val online: Boolean = true,
)

/**
 * When a Studio run waits. It runs for as long as the user lets it, so it gives way to the phone: to heat, to a low
 * battery, to the reader. Pure: the conditions come in, the first reason that applies (in [PauseReason]'s order) goes
 * out, or null to carry on.
 */
object RunRules {
    const val LOW_BATTERY = 15

    /**
     * [autoPause] is Settings › Studio's switch: with it off, the phone's own heat and battery no longer hold a run, and
     * only the pauses he started himself (and the ones his own settings ask for) still do.
     */
    fun reason(
        device: DeviceState, engine: EngineId, userPaused: Boolean, onlyWhileCharging: Boolean, readerUsesModel: Boolean,
        autoPause: Boolean = true,
    ): PauseReason? = when {
        userPaused -> PauseReason.USER
        autoPause && device.severeThermal -> PauseReason.HOT
        engine.isLocalLlm && onlyWhileCharging && !device.charging -> PauseReason.CHARGER
        autoPause && device.batteryPercent < LOW_BATTERY && !device.charging -> PauseReason.BATTERY_LOW
        // Battery Saver is not one of the pauses. It is the phone asking for less work, and it turns on with the screen
        // off, so a batch he started and then left alone was stopping after a quarter of an hour and asking whether to
        // carry on. What protects the phone is the heat, the level and his own charger setting, and those stay.
        // Gemini and the other cloud engines need the network; the on-device ones (ML Kit too) do not.
        engine.needsKey && !device.online -> PauseReason.OFFLINE
        engine.isLocalLlm && readerUsesModel -> PauseReason.READER
        else -> null
    }
}

/**
 * Where a run waits between pages. [await] returns at once when nothing stops the run; otherwise it reports the reason
 * through `paused`, waits until none is left, and reports null.
 */
interface RunGate {
    suspend fun await(engine: EngineId, batch: Boolean, paused: suspend (PauseReason?) -> Unit)

    /**
     * The batch's pause: the notification's Pause and the batch sheet's, effective at the next page of a batch run.
     *
     * It is the batch's alone. A chapter he starts by hand is not held by it, and a chapter he starts by hand does not
     * clear it either - which is what used to happen, so a paused batch carried on translating while the sheet still
     * drew it as paused.
     */
    val userPaused: StateFlow<Boolean>
    fun setUserPaused(paused: Boolean)

    /** A chapter he started by hand: its own pause, which the batch's pause never sets and never clears. */
    val ownPaused: StateFlow<Boolean>
    fun setOwnPaused(paused: Boolean)

    companion object {
        /** Never waits: tests, and the translator before Hilt has bound the real gate. */
        val OPEN = object : RunGate {
            override val userPaused = MutableStateFlow(false)
            override val ownPaused = MutableStateFlow(false)
            override suspend fun await(engine: EngineId, batch: Boolean, paused: suspend (PauseReason?) -> Unit) = Unit
            override fun setUserPaused(paused: Boolean) = Unit
            override fun setOwnPaused(paused: Boolean) = Unit
        }
    }
}

/**
 * The real gate: the user's pause, Settings' "only while charging", the reader's use of the on-device model, and the
 * phone's heat, battery and network. The phone is read when a page is about to start and, while waiting, every
 * [pollMs] (no listener stays registered between runs); the user's pause and the reader wake the wait at once.
 */
@Singleton
class StudioRunGate @Inject constructor(
    private val device: DeviceProbe,
    private val settings: SettingsRepository,
    private val localModelUse: LocalModelUse,
) : RunGate {
    private val _userPaused = MutableStateFlow(false)
    override val userPaused: StateFlow<Boolean> = _userPaused.asStateFlow()

    private val _ownPaused = MutableStateFlow(false)
    override val ownPaused: StateFlow<Boolean> = _ownPaused.asStateFlow()

    /** How often a waiting run looks at the phone again; tests shorten it. */
    internal var pollMs = POLL_MS

    override fun setUserPaused(paused: Boolean) { _userPaused.value = paused }
    override fun setOwnPaused(paused: Boolean) { _ownPaused.value = paused }

    /** The pause that holds this run: the batch's for a batch, his own for a chapter he started by hand. */
    private fun pausedNow(batch: Boolean): Boolean = if (batch) _userPaused.value else _ownPaused.value

    private suspend fun reason(engine: EngineId, batch: Boolean): PauseReason? {
        val s = settings.current()
        return RunRules.reason(
            device.now(), engine, pausedNow(batch), s.studioOnlyWhileCharging, localModelUse.reader.value, s.studioAutoPause,
        )
    }

    override suspend fun await(engine: EngineId, batch: Boolean, paused: suspend (PauseReason?) -> Unit) {
        var why = reason(engine, batch) ?: return
        while (true) {
            paused(why)
            // Woken by the user or the reader at once; heat, battery and network are looked at again after a while.
            //
            // The wait ends on a *change from what the two signals said here*, not on their next emission: a StateFlow
            // hands a new collector its current value, so waiting for the next emission throws that value away. A reader
            // who left in the moment between the read above and this subscription would then go unheard until the next
            // poll, and the run would stay held for a reason that is already gone.
            val user = pausedNow(batch)
            val reader = localModelUse.reader.value
            withTimeoutOrNull(pollMs) {
                merge(_userPaused, _ownPaused, localModelUse.reader)
                    .first { pausedNow(batch) != user || localModelUse.reader.value != reader }
            }
            why = reason(engine, batch) ?: break
        }
        paused(null)
    }

    companion object {
        const val POLL_MS = 10_000L
    }
}

/** The phone's state, read when asked. A seam: tests and the JVM have no thermal service or battery. */
interface DeviceProbe {
    fun now(): DeviceState
}

/** [DeviceProbe] from the system services: thermal status, the battery's sticky broadcast, the active network. */
class AndroidDeviceProbe @Inject constructor(@ApplicationContext private val context: Context) : DeviceProbe {
    // No Build guard on the thermal status: the app's floor is API 31, and the status arrived in API 29.
    override fun now(): DeviceState {
        val power = context.getSystemService(PowerManager::class.java)
        val battery: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        return DeviceState(
            severeThermal = (power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >= PowerManager.THERMAL_STATUS_SEVERE,
            batterySaver = power?.isPowerSaveMode == true,
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else 100,
            charging = plugged,
            online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        )
    }
}
