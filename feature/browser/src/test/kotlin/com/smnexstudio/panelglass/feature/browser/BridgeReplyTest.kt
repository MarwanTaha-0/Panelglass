package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BridgeReplyTest {
    @Test fun aSilentPageGivesUpAtThreeSeconds() = runTest {
        var asked = false
        val pending = async { awaitBridgeReply { asked = true } }
        runCurrent()
        assertTrue(asked, "the bridge was asked before the deadline")

        advanceTimeBy(2_999)
        runCurrent()
        assertFalse(pending.isCompleted, "a reply is still welcome before the deadline")

        advanceTimeBy(1)
        runCurrent()
        assertTrue(pending.isCompleted, "a silent page must stop blocking at the deadline")
        assertNull(pending.await())
    }

    @Test fun aReplyBeforeTheDeadlineWins() = runTest {
        lateinit var reply: (String?) -> Unit
        val pending = async { awaitBridgeReply { reply = it } }
        runCurrent()
        advanceTimeBy(2_999)
        reply("reply")
        runCurrent()
        assertTrue(pending.isCompleted, "the callback must finish the wait before the deadline")
        assertEquals("reply", pending.await())
        assertEquals(2_999L, currentTime)
    }

    @Test fun aRegistrationThatThrowsReturnsWithoutWaiting() = runTest {
        assertNull(awaitBridgeReply { throw IllegalStateException("the view refused the call") })
        assertEquals(0L, currentTime)
    }
}
