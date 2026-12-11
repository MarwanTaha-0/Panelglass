package com.smnexstudio.panelglass.feature.browser.block

import android.content.Context
import com.smnexstudio.panelglass.feature.browser.MemoryDataStore
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.block.BlockListOutcome
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.work.StopSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

/**
 * The runtime block lists: which source wins, what is cached, and what happens without a network. Each list URL is
 * answered by an interceptor (nothing reaches the internet). Robolectric (JUnit 4 via vintage) for filesDir and Uri.
 */
@RunWith(RobolectricTestRunner::class)
class BlockListRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var settings: SettingsRepository
    /** URL → (status, body); a URL missing here fails as if the host were unreachable. */
    private val replies = HashMap<String, Pair<Int, String>>()
    private val asked = mutableListOf<String>()
    /** Called with each URL before it is answered, so a test can ask for a stop at a chosen point of the fetch. */
    private var onRequest: ((String) -> Unit)? = null
    private val dir get() = File(context.filesDir, "blocklist")

    private val adguard = BlockListRepository.SOURCES[0].urls[0]
    private val stevenBlack = BlockListRepository.SOURCES[0].urls[1]
    private val hagezi = BlockListRepository.SOURCES[1].urls[0]
    private val easyList = BlockListRepository.SOURCES[2].urls[0]
    private val adGuardBase = BlockListRepository.SOURCES[2].urls[1]

    @Before fun setUp() {
        settings = SettingsRepository(MemoryDataStore())
    }

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        synchronized(asked) { asked += url }
        onRequest?.invoke(url)
        val (code, body) = replies[url] ?: throw IOException("unreachable: $url")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(body.toResponseBody("text/plain".toMediaType())).build()
    }.build()

    /** The repository, on a connection this test describes: unmetered, because the refresh is what these tests are about. */
    private fun repo() = BlockListRepository(context, http, settings).apply { metered = { false } }

    /** A hosts-format list of [n] invented hosts under [domain]. */
    private fun hosts(domain: String, n: Int = 1_200) = (1..n).joinToString("\n") { "0.0.0.0 h$it.$domain" }
    private fun adblock(domain: String, n: Int = 1_200) = (1..n).joinToString("\n") { "||p$it.$domain^" }

    /** An EasyList-shaped rule list: element-hiding rules, which are the only thing this source is read for. */
    private fun cosmetic(n: Int = 600) = (1..n).joinToString("\n") { "##.ad-box-$it" }

    @Test fun theAdListFallsBackToStevenBlackWhenAdGuardFails() = runBlocking<Unit> {
        replies[adguard] = 503 to "unavailable"
        replies[stevenBlack] = 200 to hosts("ads.example")
        replies[hagezi] = 200 to adblock("pop.example")
        val r = repo()
        assertTrue(r.refresh())
        val list = r.list.value
        assertTrue(list.blocksHost("h7.ads.example"))
        assertTrue(list.blocksHost("p7.pop.example"))
        assertEquals(listOf(adguard, stevenBlack, hagezi, easyList, adGuardBase), asked)
        assertTrue(File(dir, "ads.txt").isFile && File(dir, "popups.txt").isFile)
        assertEquals(r.updatedAt.value, settings.current().blockListUpdatedAt)
    }

    /** A truncated or wrong reply (an error page served as 200) never replaces a list. */
    @Test fun aListTooSmallToBeRealIsRefused() = runBlocking<Unit> {
        replies[adguard] = 200 to hosts("ads.example", n = 10)
        replies[stevenBlack] = 200 to "<html>not a list</html>"
        replies[hagezi] = 200 to adblock("pop.example", n = 999)
        assertFalse(repo().refresh())
        assertFalse(dir.exists() && dir.list()!!.isNotEmpty())
    }

    /** Offline: the last good copies are loaded and kept; nothing throws. */
    @Test fun withoutANetworkTheCachedListsAreUsedAndKept() = runBlocking<Unit> {
        dir.mkdirs()
        File(dir, "ads.txt").writeText(hosts("cached.example"))
        File(dir, "popups.txt").writeText(adblock("cachedpop.example"))
        val before = File(dir, "ads.txt").readText()
        val r = repo()
        r.ensureLoaded()
        val loaded = withTimeout(10_000) { r.list.first { it.size > 0 } }
        assertTrue(loaded.blocksHost("h3.cached.example"))
        assertFalse("nothing reachable: no refresh", r.refresh())
        assertEquals(before, File(dir, "ads.txt").readText())
        assertTrue(r.list.value.blocksHost("p3.cachedpop.example"))
    }

    /**
     * Update tapped while the daily refresh runs: it fetches for itself rather than joining, because it carries a
     * Cancel the daily fetch has no way to read, and a Cancel that cannot stop the thing it names is a lie. Both land
     * the same lists, and each source is written whole under the mutex, so neither leaves a torn file behind.
     */
    @Test fun anUpdateDuringARefreshFetchesForItselfAndBothLandTheLists() = runBlocking<Unit> {
        replies[adguard] = 200 to hosts("ads.example")
        replies[hagezi] = 200 to adblock("pop.example")
        val r = repo()
        val daily = async(Dispatchers.IO) { r.refresh() }
        val update = async(Dispatchers.IO) { r.updateNow(StopSignal()) }
        assertTrue(daily.await())
        assertEquals("the tap is not told it failed", BlockListOutcome.UPDATED, update.await())
        assertTrue(r.list.value.blocksHost("h2.ads.example"))
        assertTrue(r.list.value.blocksHost("p2.pop.example"))
    }

    /** Stopped before the first source: nothing is fetched, and every list already cached stays exactly as it was. */
    @Test fun aStopBeforeTheFirstSourceFetchesNothingAndKeepsTheCache() = runBlocking<Unit> {
        dir.mkdirs()
        File(dir, "ads.txt").writeText(hosts("kept.example"))
        File(dir, "popups.txt").writeText(adblock("keptpop.example"))
        val ads = File(dir, "ads.txt").readText()
        val popups = File(dir, "popups.txt").readText()
        replies[adguard] = 200 to hosts("fresh.example")
        replies[hagezi] = 200 to adblock("freshpop.example")
        val stop = StopSignal().apply { ask() }
        assertEquals(BlockListOutcome.STOPPED, repo().updateNow(stop))
        assertTrue("nothing was downloaded", asked.isEmpty())
        assertEquals(ads, File(dir, "ads.txt").readText())
        assertEquals(popups, File(dir, "popups.txt").readText())
    }

    /** Stopped after the ad list landed: that list keeps its fresh copy, the pop-up list keeps its old one. */
    @Test fun aStopBetweenSourcesKeepsWhatLandedAndLeavesTheRestAsItWas() = runBlocking<Unit> {
        dir.mkdirs()
        File(dir, "popups.txt").writeText(adblock("oldpop.example"))
        val oldPopups = File(dir, "popups.txt").readText()
        replies[adguard] = 200 to hosts("fresh.example")
        replies[hagezi] = 200 to adblock("newpop.example")
        val stop = StopSignal()
        // Asked while the ad list downloads, so the pop-up list is where the fetch reads the flag - the gap between
        // two sources, which is the only place a stop can land without a half-written list.
        onRequest = { if (it == adguard) stop.ask() }
        val r = repo()
        assertEquals(BlockListOutcome.STOPPED, r.updateNow(stop))
        assertTrue(File(dir, "ads.txt").readText().contains("fresh.example"))
        assertEquals(oldPopups, File(dir, "popups.txt").readText())
        assertFalse("the pop-up list was not fetched", asked.contains(hagezi))
    }

    /** One source failing keeps its own last copy in the merge while the other refreshes. */
    @Test fun aSourceThatFailsToRefreshKeepsItsLastCopy() = runBlocking<Unit> {
        dir.mkdirs()
        File(dir, "popups.txt").writeText(adblock("oldpop.example"))
        replies[adguard] = 200 to adblock("fresh.example")
        val r = repo()
        assertTrue(r.refresh())
        assertTrue(r.list.value.blocksHost("p1.fresh.example"))
        assertTrue(r.list.value.blocksHost("p1.oldpop.example"))
    }

    /** The single cache file of earlier versions seeds the ad list once. */
    @Test fun theLegacyCacheFileSeedsTheAdList() = runBlocking<Unit> {
        File(context.filesDir, "blocklist.txt").writeText(hosts("legacy.example"))
        val r = repo()
        r.ensureLoaded()
        withTimeout(10_000) { r.list.first { it.size > 0 } }
        assertTrue(r.list.value.blocksHost("h1.legacy.example"))
        assertFalse(File(context.filesDir, "blocklist.txt").exists())
        assertTrue(File(dir, "ads.txt").isFile)
    }

    /**
     * The element-hiding rules come from their own source and land in their own flow: the host matcher never sees them,
     * and a page gets the sheet without the request blocker changing at all.
     */
    @Test fun theElementHidingRulesAreTheirOwnSource() = runBlocking<Unit> {
        replies[easyList] = 200 to cosmetic()
        val r = repo()
        assertTrue(r.refresh())
        assertTrue(r.cosmetic.value.size >= 600)
        assertTrue(r.cosmetic.value.cssFor("read.example").contains(".ad-box-7"))
        assertTrue(File(dir, "cosmetic.txt").isFile)
        assertFalse("the cosmetic list is not a host list", r.list.value.blocksHost("ad-box-7"))
    }

    /** A reply too small to be the list is refused, as a truncated host list is. */
    @Test fun aCosmeticReplyTooSmallToBeRealIsRefused() = runBlocking<Unit> {
        replies[easyList] = 200 to "<html>not a list</html>"
        assertFalse(repo().refresh())
        assertFalse(File(dir, "cosmetic.txt").isFile)
    }

    @Test fun stalePartsAreRefreshedOnLoad() = runBlocking<Unit> {
        dir.mkdirs()
        val today = 1_800_000_000_000L
        File(dir, "ads.txt").apply { writeText(hosts("old.example")); setLastModified(today - BlockListRepository.REFRESH_MS - 60_000) }
        File(dir, "popups.txt").apply { writeText(adblock("pop.example")); setLastModified(today - 60_000) }
        replies[adguard] = 200 to hosts("new.example")
        val r = repo().apply { now = { today } }
        r.ensureLoaded()
        withTimeout(10_000) { r.list.first { it.blocksHost("h1.new.example") } }
        assertFalse("the refreshed list replaces the old one", r.list.value.blocksHost("h1.old.example"))
    }
}
