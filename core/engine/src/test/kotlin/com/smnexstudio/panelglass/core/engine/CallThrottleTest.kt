package com.smnexstudio.panelglass.core.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The per-minute budget: a set number of calls start, and only the one over the budget waits - never every call.
 *
 * The window is shortened here so the test does not sleep a real minute; the arithmetic is the same one a minute uses.
 */
class CallThrottleTest {
    @Test
    fun theBudgetLetsItsNumberThroughWithoutWaiting() = runBlocking {
        val throttle = CallThrottle().apply { windowMs = 400 }
        val started = System.currentTimeMillis()
        repeat(3) { throttle.acquire(3) }
        val spent = System.currentTimeMillis() - started
        assertTrue(spent < 200, "three calls under a budget of three waited ${spent}ms")
    }

    @Test
    fun theCallOverTheBudgetWaitsForTheWindowToOpen() = runBlocking {
        val throttle = CallThrottle().apply { windowMs = 300 }
        repeat(2) { throttle.acquire(2) }
        val started = System.currentTimeMillis()
        throttle.acquire(2)
        val waited = System.currentTimeMillis() - started
        assertTrue(waited >= 200, "the call over the budget did not wait: ${waited}ms")
    }

    @Test
    fun offCostsNothingAtAll() = runBlocking {
        val throttle = CallThrottle().apply { windowMs = 60_000 }
        val started = System.currentTimeMillis()
        // Zero and below are "no limit": every call goes straight through, however many.
        repeat(500) { throttle.acquire(0) }
        repeat(5) { throttle.acquire(-1) }
        assertEquals(true, System.currentTimeMillis() - started < 500, "a limit of zero waited on something")
    }
}
