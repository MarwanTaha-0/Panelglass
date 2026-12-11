package com.smnexstudio.panelglass.core.data.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The one-answer-per-series cache, used the way the app uses it: from several threads at once.
 *
 * [OnlineCovers] is a singleton read and written on `Dispatchers.IO`, so two searches - a series' covers and the
 * library's grid - are in this map at the same time. A plain `HashMap` resized under two writers loses entries or hands
 * one series' answer back for another's name, and the screen then shows the wrong covers with no sign that anything
 * went wrong.
 */
class OnlineCoversCacheTest {

    private fun cache(covers: OnlineCovers): Map<String, List<OnlineCover>> {
        val field = OnlineCovers::class.java.getDeclaredField("remembered")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return field.get(covers) as Map<String, List<OnlineCover>>
    }

    @Test fun theCacheIsBuiltForMoreThanOneThread() {
        val map = cache(OnlineCovers())
        assertTrue(
            "the cache is a ${map.javaClass.name}: two searches at once can corrupt it",
            map is ConcurrentHashMap<*, *>,
        )
    }

    @Test fun everySeriesKeepsItsOwnAnswerUnderConcurrentWrites() {
        val covers = OnlineCovers()
        val map = cache(covers)
        val threads = 8
        val each = 500
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        repeat(threads) { t ->
            pool.execute {
                start.await()
                repeat(each) { i ->
                    val name = "series-$t-$i"
                    @Suppress("UNCHECKED_CAST")
                    (map as MutableMap<String, List<OnlineCover>>)[name] = emptyList()
                }
                done.countDown()
            }
        }
        start.countDown()
        assertTrue("the writers did not finish", done.await(60, TimeUnit.SECONDS))
        pool.shutdown()

        val expected = (0 until threads).flatMap { t -> (0 until each).map { "series-$t-$it" } }
        assertEquals("entries were lost under concurrent writes", expected.size, expected.count { map.containsKey(it) })
    }
}
