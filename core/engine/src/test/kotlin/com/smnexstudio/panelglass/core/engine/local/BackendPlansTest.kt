package com.smnexstudio.panelglass.core.engine.local

import com.smnexstudio.panelglass.core.model.QwenBackend
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Which backends a model is tried on. Automatic is what the app always did; a manual choice is tried first and the
 * automatic order after it, so a choice that cannot load costs a notice rather than the run.
 */
class BackendPlansTest {

    @Test fun automaticIsTheGpuWithTheCpuAfterIt() {
        assertEquals(listOf("gpu", "cpu"), BackendPlans.auto(autoOnCpu = false))
    }

    /** On a phone where the model belongs on the CPU, Automatic is the CPU alone: that is the old behaviour exactly. */
    @Test fun automaticIsTheCpuAloneWhereTheModelBelongsToIt() {
        assertEquals(listOf("cpu"), BackendPlans.auto(autoOnCpu = true))
        assertEquals(listOf(listOf("cpu")), BackendPlans.attempts(QwenBackend.AUTO, autoOnCpu = true))
    }

    @Test fun theCpuChoiceIsTriedFirstAndTheAutomaticOrderAfterIt() {
        assertEquals(listOf(listOf("cpu"), listOf("gpu", "cpu")), BackendPlans.attempts(QwenBackend.CPU, autoOnCpu = false))
    }

    /** A manual CPU on a phone whose automatic order is the CPU alone has nothing else to try, and says so once. */
    @Test fun aCpuChoiceWithNothingToFallBackToIsTriedOnce() {
        assertEquals(listOf(listOf("cpu")), BackendPlans.attempts(QwenBackend.CPU, autoOnCpu = true))
    }

    /** The GPU choice already carries the CPU as its own fallback, so it is not tried twice. */
    @Test fun theGpuChoiceCarriesTheCpuAndIsNotRepeated() {
        assertEquals(listOf(listOf("gpu", "cpu")), BackendPlans.attempts(QwenBackend.GPU, autoOnCpu = false))
        assertEquals(listOf(listOf("gpu", "cpu"), listOf("cpu")), BackendPlans.attempts(QwenBackend.GPU, autoOnCpu = true))
    }

    /** What the app has to say afterwards: only a manual choice that was not honoured is a fallback. */
    @Test fun onlyAChoiceThatWasNotHonouredIsAFallback() {
        assertNull(BackendPlans.fallback(QwenBackend.CPU, "cpu"), "the CPU he asked for")
        assertEquals(BackendFallback.FROM_CPU, BackendPlans.fallback(QwenBackend.CPU, "gpu"))
        assertNull(BackendPlans.fallback(QwenBackend.GPU, "gpu"))
        assertEquals(BackendFallback.FROM_GPU, BackendPlans.fallback(QwenBackend.GPU, "cpu"))
        assertNull(BackendPlans.fallback(QwenBackend.AUTO, "cpu"), "Automatic landing on the CPU is not a fallback")
        assertNull(BackendPlans.fallback(QwenBackend.AUTO, "gpu"))
    }
}
