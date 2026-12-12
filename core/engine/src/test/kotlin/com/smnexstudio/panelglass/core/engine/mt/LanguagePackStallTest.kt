package com.smnexstudio.panelglass.core.engine.mt

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The stall watch starts counting when the pack it watches is asked for.
 *
 * One watch served every download: a pack asked for while an older one was still waiting inherited the older one's
 * elapsed time, so a download that had just started could be marked stalled a moment later - the screen would say the
 * pack is stuck while it was on its way. The windows here are a fraction of a second; the app's are ten minutes.
 */
class LanguagePackStallTest {

    private class Packs(private val hold: Set<String>, private val finishAfter: Map<String, Long> = emptyMap()) : PackManager {
        override suspend fun downloaded(): Set<String> = emptySet()
        override suspend fun download(tag: String) {
            finishAfter[tag]?.let { delay(it) }
            if (tag in hold) awaitCancellation()
        }
        override suspend fun delete(tag: String) {}
    }

    @Test fun aFreshPackIsNotMarkedStalledByTheWatchOnTheOneBeforeIt() = runBlocking {
        val store = LanguagePackStore()
        store.stallMs = 300
        store.stallCheckMs = 50
        // ja arrives after 250 ms, most of one window; ko is asked for straight after and never arrives.
        store.manager = Packs(hold = setOf("ko"), finishAfter = mapOf("ja" to 250L))

        assertTrue(store.downloadNow(listOf("ja")), "ja arrived")
        store.download(listOf("ko"))

        delay(120)
        assertFalse(
            store.state.value.stalled,
            "a pack asked for 120 ms ago has not been waiting for a window yet",
        )
        delay(500)
        assertTrue(store.state.value.stalled, "and a pack that really does not arrive is still marked")
        store.cancel()
    }
}
