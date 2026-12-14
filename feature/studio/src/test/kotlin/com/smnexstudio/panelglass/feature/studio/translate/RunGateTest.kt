package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.engine.local.LocalModelUse
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * When a Studio run gives way: the pure rules (heat, battery, charger, network, the reader, the user, in that order)
 * and the gate that applies them between pages, waking at once for the user and the reader and looking at the phone
 * again after a while for the rest.
 */
class RunGateTest {
    private val gemini = EngineId.GEMINI
    private val qwen = EngineId.QWEN15_LOCAL
    private val google = EngineId.GOOGLE

    private fun reason(
        d: DeviceState = DeviceState(), engine: EngineId = gemini, user: Boolean = false, charging: Boolean = false,
        reader: Boolean = false, autoPause: Boolean = true,
    ) = RunRules.reason(d, engine, user, charging, reader, autoPause)

    @Test fun aHealthyPhoneNeverWaits() {
        for (e in listOf(gemini, qwen, google)) assertNull(reason(engine = e))
    }

    @Test fun theUserFirstThenHeat() {
        assertEquals(PauseReason.USER, reason(DeviceState(severeThermal = true, online = false), user = true))
        assertEquals(PauseReason.HOT, reason(DeviceState(severeThermal = true, batterySaver = true)))
    }

    /** A low battery pauses a run unless the phone is charging; Battery Saver is not a pause at all. */
    @Test fun aLowBatteryWaitsUnlessCharging() {
        assertNull(reason(DeviceState(batterySaver = true)), "battery saver is not a pause: it turns on with the screen off")
        assertEquals(PauseReason.BATTERY_LOW, reason(DeviceState(batteryPercent = RunRules.LOW_BATTERY - 1)))
        assertNull(reason(DeviceState(batteryPercent = RunRules.LOW_BATTERY)), "at the threshold it runs")
        assertNull(reason(DeviceState(batterySaver = true, batteryPercent = 5, charging = true)))
    }

    /** "Only while charging" is for the on-device models, and off by default. */
    @Test fun onlyWhileChargingHoldsOnDeviceRunsOnly() {
        assertEquals(PauseReason.CHARGER, reason(engine = qwen, charging = true))
        assertEquals(PauseReason.CHARGER, reason(engine = EngineId.GEMMA4_LOCAL, charging = true))
        assertNull(reason(engine = gemini, charging = true), "a cloud engine does not wait for the charger")
        assertNull(reason(engine = google, charging = true), "nor does Google Translate")
        assertNull(reason(DeviceState(charging = true), engine = qwen, charging = true))
        assertNull(reason(engine = qwen), "off: an on-device run goes on without a charger")
    }

    /** Only an engine that needs the network waits for it. */
    @Test fun offlineHoldsCloudEnginesOnly() {
        assertEquals(PauseReason.OFFLINE, reason(DeviceState(online = false), engine = gemini))
        assertNull(reason(DeviceState(online = false), engine = qwen))
        assertNull(reason(DeviceState(online = false), engine = google), "ML Kit translates on the device")
    }

    /** The reader using the on-device model holds an on-device run; a cloud run does not share the model. */
    @Test fun theReaderHoldsOnDeviceRunsOnly() {
        assertEquals(PauseReason.READER, reason(engine = qwen, reader = true))
        assertNull(reason(engine = gemini, reader = true))
    }

    /**
     * Settings › Studio's switch covers the phone's own strain and nothing else: with it off, heat and a low battery stop
     * holding a run, while his own pause, the network and the reader still do.
     */
    @Test fun thePhonesStrainIsWaitedOnlyWhileTheSwitchIsOn() {
        assertEquals(PauseReason.HOT, reason(DeviceState(severeThermal = true)))
        assertNull(reason(DeviceState(severeThermal = true), autoPause = false))
        assertNull(reason(DeviceState(batterySaver = true), autoPause = false))
        assertNull(reason(DeviceState(batteryPercent = RunRules.LOW_BATTERY - 1), autoPause = false))
        assertEquals(PauseReason.USER, reason(DeviceState(severeThermal = true), user = true, autoPause = false))
        assertEquals(PauseReason.OFFLINE, reason(DeviceState(online = false), autoPause = false))
        assertEquals(PauseReason.READER, reason(engine = qwen, reader = true, autoPause = false))
    }

    // ---- the gate -----------------------------------------------------------------------------------------------

    private var device = DeviceState()
    private val use = LocalModelUse()
    private val settings = SettingsRepository(MemoryDataStore())
    private val gate = StudioRunGate(object : DeviceProbe { override fun now() = device }, settings, use)
        .apply { pollMs = 30 }

    /**
     * His pause belongs to the batch: a chapter he starts by hand is not held by it, and the batch's pause is still
     * there when that chapter ends.
     *
     * The gate had one pause for everything. A chapter started from the chapter screen cleared it so that his own
     * chapter was never held by a pause left over from before - and with a batch going, that pause was the batch's:
     * clearing it let the batch carry on translating while the sheet still drew it as paused.
     */
    @Test fun theBatchesPauseHoldsTheBatchAndNotAChapterOfHisOwn() = runBlocking {
        gate.setUserPaused(true)
        val seen = mutableListOf<PauseReason?>()
        val batchRun = async(Dispatchers.Default) { gate.await(gemini, batch = true) { synchronized(seen) { seen += it } } }
        withTimeout(5_000) { while (synchronized(seen) { seen.isEmpty() }) delay(10) }
        assertEquals(listOf(PauseReason.USER), synchronized(seen) { seen.toList() }, "the batch is held")

        // The same moment, a chapter of his own: it is not the batch's, so nothing holds it.
        val mine = mutableListOf<PauseReason?>()
        withTimeout(5_000) { gate.await(gemini, batch = false) { synchronized(mine) { mine += it } } }
        assertTrue(synchronized(mine) { mine.isEmpty() }, "his own chapter is not held by the batch's pause")
        assertTrue(gate.userPaused.value, "and the batch's pause is still there")

        gate.setUserPaused(false)
        withTimeout(5_000) { batchRun.await() }
        assertEquals(listOf(PauseReason.USER, null), seen)
    }

    @Test fun anOpenGateReturnsAtOnceWithoutReporting() = runBlocking {
        val seen = mutableListOf<PauseReason?>()
        gate.await(gemini, batch = true) { seen += it }
        assertTrue(seen.isEmpty())
    }

    /** The user's pause holds the run until Resume, reported going in and out. */
    @Test fun theUsersPauseHoldsUntilResume() = runBlocking {
        val seen = mutableListOf<PauseReason?>()
        gate.setUserPaused(true)
        val waiting = async(Dispatchers.Default) { gate.await(gemini, batch = true) { synchronized(seen) { seen += it } } }
        withTimeout(5_000) { while (synchronized(seen) { seen.isEmpty() }) delay(10) }
        assertEquals(listOf(PauseReason.USER), synchronized(seen) { seen.toList() })
        gate.setUserPaused(false)
        withTimeout(5_000) { waiting.await() }
        assertEquals(listOf(PauseReason.USER, null), seen)
    }

    /** A hot phone is looked at again until it cools; the reason changes are reported as they come. */
    @Test fun heatIsWaitedOutAndReasonsFollowThePhone() = runBlocking {
        val seen = mutableListOf<PauseReason?>()
        device = DeviceState(severeThermal = true)
        val waiting = async(Dispatchers.Default) { gate.await(gemini, batch = true) { synchronized(seen) { seen += it } } }
        withTimeout(5_000) { while (synchronized(seen) { seen.isEmpty() }) delay(10) }
        device = DeviceState(batteryPercent = 5)
        withTimeout(5_000) { while (synchronized(seen) { PauseReason.BATTERY_LOW !in seen }) delay(10) }
        device = DeviceState()
        withTimeout(5_000) { waiting.await() }
        assertEquals(PauseReason.HOT, seen.first())
        assertTrue(PauseReason.BATTERY_LOW in seen)
        assertNull(seen.last())
    }

    /** The switch reaches the gate: with it off, a hot phone with a nearly flat battery does not hold the run at all. */
    @Test fun theGateLetsAHotPhoneGoWhileTheSwitchIsOff() = runBlocking {
        settings.setStudioAutoPause(false)
        device = DeviceState(severeThermal = true, batteryPercent = 5)
        val seen = mutableListOf<PauseReason?>()
        gate.await(gemini, batch = true) { seen += it }
        assertTrue(seen.isEmpty(), "nothing to report: the run goes on")
    }

    @Test fun theReaderLeavingWakesAnOnDeviceRun() = runBlocking {
        use.reader.value = true
        gate.pollMs = 60_000 // only the reader's change can end this wait in time
        val seen = mutableListOf<PauseReason?>()
        val waiting = async(Dispatchers.Default) { gate.await(qwen, batch = true) { synchronized(seen) { seen += it } } }
        // Wait for the gate to say it is held by the reader, so the flip below is what wakes it. A fixed delay let the
        // wait start after the flip, see an idle reader and return at once, passing without a wake ever happening.
        withTimeout(5_000) { while (synchronized(seen) { seen.isEmpty() }) delay(10) }
        assertEquals(listOf(PauseReason.READER), synchronized(seen) { seen.toList() })
        use.reader.value = false
        withTimeout(5_000) { waiting.await() }
        assertEquals(listOf(PauseReason.READER, null), synchronized(seen) { seen.toList() })
    }
}
