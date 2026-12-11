package com.smnexstudio.panelglass.core.engine.mt

import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * One page does not start a native translation per bubble at once. A fake translator counts how many calls are in
 * flight; the cap has to hold the peak at MAX_PARALLEL however many items the page holds.
 */
class ConcurrencyCapTest {

    private class Counting : PairTranslator {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        override suspend fun prepare() {}
        override suspend fun translate(text: String): String {
            val now = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, now) }
            delay(5)
            active.decrementAndGet()
            return "T:$text"
        }
    }

    private fun items(n: Int) = (0 until n).map { RegionItem(it, "p", RegionKind.ENCLOSED, "t$it") }

    @Test fun theBubbleEngineHoldsItsCap() = runTest {
        val engine = GoogleTranslateEngine()
        val fake = Counting()
        engine.translatorFactory = { _, _ -> fake }
        val out = engine.translate(TranslateRequest(items(40), Lang.JA, Lang.AR))
        assertEquals(40, out.size)
        assertTrue(fake.peak.get() <= GoogleTranslateEngine.MAX_PARALLEL, "peak was ${fake.peak.get()}")
    }

    @Test fun thePageTranslatorHoldsItsCap() = runTest {
        val translator = PageTranslator()
        val fake = Counting()
        translator.translatorFactory = { _, _ -> fake }
        val out = translator.translate("ja", "ar", (0 until 40).map { "line $it" })
        assertEquals(40, out.size)
        assertTrue(fake.peak.get() <= PageTranslator.MAX_PARALLEL, "peak was ${fake.peak.get()}")
    }
}
