package com.smnexstudio.panelglass.core.data.cache

import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Patch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PatchCacheTest {
    @TempDir lateinit var dir: File

    private fun page(n: Int, bytesEach: Int) = CachedPage(1000, 1500, n, List(n) { i -> Patch(i * 1f, 2f, 3f, 4f, ByteArray(bytesEach) { (i + it).toByte() }) })

    /** The text each region was given survives the round trip: it is what a Studio batch skips the engine with. */
    @Test
    fun readingsSurviveTheRoundTrip() = runTest {
        val cache = PatchCache(dir)
        val key = cache.key("abc", Lang.JA, Lang.EN, EngineId.GEMINI, 1)
        val readings = listOf(
            CachedReading(IntRect(0, 0, 100, 50), "こんにちは", "Hello"),
            CachedReading(IntRect(10, 60, 120, 140), "ドン", "BOOM"),
        )
        cache.put(key, CachedPage(1000, 1500, 2, emptyList(), readings))
        val hit = cache.get(key)!!
        assertEquals(2, hit.readings.size)
        assertEquals(IntRect(10, 60, 120, 140), hit.readings[1].box)
        assertEquals("ドン", hit.readings[1].source)
        assertEquals("BOOM", hit.readings[1].translation)
    }

    /** A page nothing could be read on has no readings, and that is a normal entry, not a damaged one. */
    @Test
    fun anEntryWithNoReadingsRoundTrips() = runTest {
        val cache = PatchCache(dir)
        val key = cache.key("old", Lang.JA, Lang.EN, EngineId.GEMINI, 1)
        cache.put(key, page(1, 8))
        val hit = cache.get(key)!!
        assertEquals(1, hit.patches.size)
        assertTrue(hit.readings.isEmpty())
    }

    @Test
    fun roundTripPreservesGeometryAndBytes() = runTest {
        val cache = PatchCache(dir)
        val key = cache.key("abc", Lang.JA, Lang.EN, EngineId.GEMINI, 1)
        cache.put(key, page(3, 64))
        val hit = cache.get(key)
        assertNotNull(hit)
        assertEquals(1000, hit!!.width); assertEquals(1500, hit.height); assertEquals(3, hit.regionCount)
        assertEquals(3, hit.patches.size)
        assertEquals(2f, hit.patches[2].xPct)
        assertTrue(hit.patches[1].webp.contentEquals(ByteArray(64) { (1 + it).toByte() }))
    }

    @Test
    fun keyIncludesEveryDimensionThatChangesRendering() = runTest {
        val cache = PatchCache(dir)
        val a = cache.key("h", Lang.JA, Lang.EN, EngineId.GEMINI, 1)
        assertTrue(a != cache.key("h", Lang.JA, Lang.EN, EngineId.GEMINI, 2))
        assertTrue(a != cache.key("h", Lang.JA, Lang.ES, EngineId.GEMINI, 1))
        assertTrue(a != cache.key("h", Lang.JA, Lang.EN, EngineId.GOOGLE, 1))
        assertTrue(a != cache.key("h", Lang.JA, Lang.EN, EngineId.GEMINI, 1, "cat:bangers"), "another font draws the page again")
        assertTrue(cache.key("h", Lang.JA, Lang.EN, EngineId.GEMINI, 1, "cat:bangers") != cache.key("h", Lang.JA, Lang.EN, EngineId.GEMINI, 1, "cat:kalam"))
        assertNull(cache.get(cache.key("h", Lang.KO, Lang.EN, EngineId.GEMINI, 1)))
    }

    @Test
    fun evictsLeastRecentlyUsedWhenOverBudget() = runTest {
        // A clock a second per tick: the LRU order never depends on the file system's mtime resolution or on sleeps.
        var clock = 1_700_000_000_000L
        val cache = PatchCache(dir, maxBytes = 10_000, now = { clock += 1_000; clock })
        val keys = (0 until 8).map { cache.key("img$it", Lang.JA, Lang.EN, EngineId.GOOGLE, 1) }
        for ((i, k) in keys.withIndex()) {
            cache.put(k, page(1, 2_000))
            if (i == 3 || i == 6) cache.get(keys[0]) // keep touching the first so it stays recent
        }
        assertTrue(cache.sizeBytes() <= 10_000)
        assertNotNull(cache.get(keys[0]))
        assertNotNull(cache.get(keys[7]))
        assertNull(cache.get(keys[1]))
        assertNull(cache.get(keys[4]))
    }

    @Test
    fun corruptFileIsDroppedNotThrown() = runTest {
        val cache = PatchCache(dir)
        val key = cache.key("x", Lang.JA, Lang.EN, EngineId.GOOGLE, 1)
        cache.put(key, page(1, 8))
        dir.listFiles()!!.first { it.name.endsWith(".pg") }.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(cache.get(key))
    }

    /** The folder's own name is the only record of which version wrote the pages inside it. */
    @Test
    fun theCacheFolderCarriesThePipelineVersion() {
        assertEquals("patches-v15", PatchCache.folder(dir, PatchCache.SHARED_PREFIX, 15).name)
        assertEquals("patches-private-v15", PatchCache.folder(dir, PatchCache.PRIVATE_PREFIX, 15).name)
    }

    /**
     * A bump abandons the folder the last version wrote into, and nothing inside it says so: its files are named after
     * a hash of a key that carries the version. The sweep finds the folder by its name and takes it whole, and takes
     * nothing else with it - not the version in force, and not the other store's folders beside it.
     */
    @Test
    fun aBumpsFolderIsDeletedAndNothingElseIs() {
        fun mk(name: String) { File(dir, name).mkdirs(); File(File(dir, name), "page.pg").writeBytes(byteArrayOf(1)) }
        listOf("patches-v14", "patches-v15", "patches-private", "patches-private-v15", "patches", "unrelated").forEach(::mk)

        PatchCache.sweepOldVersions(dir, PatchCache.SHARED_PREFIX, 15)
        assertEquals(
            setOf("patches-v15", "patches-private", "patches-private-v15", "unrelated"),
            dir.listFiles()!!.map { it.name }.toSet(),
        )

        PatchCache.sweepOldVersions(dir, PatchCache.PRIVATE_PREFIX, 15)
        assertEquals(setOf("patches-v15", "patches-private-v15", "unrelated"), dir.listFiles()!!.map { it.name }.toSet())
    }

    /** A damaged length field must not size an allocation: the record is dropped and its file deleted. */
    @Test
    fun oversizedLengthIsRefusedAndDeleted() = runTest {
        val cache = PatchCache(dir)
        val key = cache.key("y", Lang.JA, Lang.EN, EngineId.GOOGLE, 1)
        cache.put(key, page(1, 8))
        val file = dir.listFiles()!!.first { it.name.endsWith(".pg") }
        val bytes = file.readBytes()
        // Header: magic, w, h, regionCount, n (5 ints); patch: 4 floats, then the length int at offset 36.
        java.nio.ByteBuffer.wrap(bytes).putInt(36, Int.MAX_VALUE)
        file.writeBytes(bytes)
        assertNull(cache.get(key))
        assertTrue(!file.exists())
    }

    /**
     * The phone's clock set back after the cache was filled.
     *
     * LRU order is the files' mtimes, so every page written after the change looked older than the pages already on
     * disk: the page he had just read was the first one evicted and the stale ones stayed, which is a cache that stops
     * serving what it is being filled with. A stamp that never goes below the one before it is what keeps the newest
     * write the newest, whatever the clock says.
     */
    @Test
    fun aClockSetBackwardsDoesNotMakeTheNewestPageTheOldest() = runTest {
        var clock = 1_700_000_000_000L
        // Each look at the clock is a second earlier than the last: a phone whose clock is being put back as the app runs.
        val cache = PatchCache(dir, maxBytes = 10_000, now = { clock.also { clock -= 1_000 } })
        val keys = (0 until 7).map { cache.key("img$it", Lang.JA, Lang.EN, EngineId.GOOGLE, 1) }
        for (k in keys) cache.put(k, page(1, 2_000))
        assertNull(cache.get(keys[0]), "the page written first is the one that goes")
        assertNotNull(cache.get(keys[6]), "the page written last was evicted instead")
    }
}
