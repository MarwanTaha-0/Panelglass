package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The thread counts Settings › Models offers, and what a stored one reads back as. */
class CpuThreadsTest {

    @Test fun automaticComesFirstAndTheRestFollowInOrder() {
        assertEquals(listOf(null, 2, 3, 4, 6, 8), CpuThreads.offered(8))
        assertEquals(null, CpuThreads.offered(8).first(), "Automatic is the first choice, and it is null")
    }

    /** A phone is offered only the counts it has the cores for: a four-core phone is not offered six threads. */
    @Test fun onlyTheCountsThePhoneCanRunAreOffered() {
        assertEquals(listOf(null, 2, 3, 4), CpuThreads.offered(4))
        assertEquals(listOf(null, 2, 3, 4, 6), CpuThreads.offered(6))
        assertEquals(listOf(null), CpuThreads.offered(1), "a single-core phone is offered Automatic and nothing else")
    }

    /** The thread count reaches the CPU backend only, so it matters only where the choice puts the model on the CPU. */
    @Test fun threadsMatterOnlyWhereTheModelRunsOnTheCpu() {
        assertTrue(QwenBackend.CPU.runsOnCpu(autoOnCpu = false))
        assertTrue(QwenBackend.AUTO.runsOnCpu(autoOnCpu = true))
        assertFalse(QwenBackend.AUTO.runsOnCpu(autoOnCpu = false))
        assertFalse(QwenBackend.GPU.runsOnCpu(autoOnCpu = true), "the GPU has no thread count to set")
    }

    /** A stored count the runtime cannot take reads as Automatic, rather than reaching the engine as a number. */
    @Test fun aStoredCountOutsideWhatTheRuntimeTakesIsAutomatic() {
        assertEquals(4, CpuThreads.stored(4))
        assertNull(CpuThreads.stored(null))
        assertNull(CpuThreads.stored(0))
        assertNull(CpuThreads.stored(-2))
        assertNull(CpuThreads.stored(CpuThreads.MAX + 1))
    }
}
