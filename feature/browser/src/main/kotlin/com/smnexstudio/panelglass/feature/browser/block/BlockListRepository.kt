package com.smnexstudio.panelglass.feature.browser.block

import com.smnexstudio.panelglass.core.data.block.BlockListOutcome
import com.smnexstudio.panelglass.core.data.block.BlockListUpdater
import android.content.Context
import android.net.ConnectivityManager
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.work.StopSignal
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches the block lists at runtime and merges them: an ad/tracker list (AdGuard DNS filter, StevenBlack's
 * unified hosts when AdGuard cannot be reached) and HaGeZi's pop-up ads list (the popunder and redirect networks
 * reader sites run, most of which the ad list does not name). Each source is cached on disk on its own
 * (`filesDir/blocklist/<name>.txt`), so a source that fails to refresh keeps its last good copy instead of dropping
 * out of the merge. Refreshed once a day; nothing is bundled in assets, so the lists never ship stale.
 */
@Singleton
class BlockListRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttp: OkHttpClient,
    private val settings: SettingsRepository,
) : BlockListUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val dir = File(context.filesDir, "blocklist")
    /** The single cache file of earlier versions: it held the ad list, so it seeds that source once. */
    private val legacyFile = File(context.filesDir, "blocklist.txt")

    private val _list = MutableStateFlow(BlockList.EMPTY)
    val list: StateFlow<BlockList> = _list

    private val _cosmetic = MutableStateFlow(CosmeticRules.EMPTY)
    /** The element-hiding rules (`##`): their own source, their own switch, and never part of the host merge. */
    val cosmetic: StateFlow<CosmeticRules> = _cosmetic

    private val _updatedAt = MutableStateFlow(0L)
    // Unused in the app: only a test reads it. Kept beside list and cosmetic as what the repository holds.
    val updatedAt: StateFlow<Long> = _updatedAt

    private val fetchOkHttp by lazy {
        okHttp.newBuilder()
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    private fun cacheOf(source: Source) = File(dir, source.name + ".txt")

    /** The clock a cached list's age is measured with; tests set it. */
    internal var now: () -> Long = System::currentTimeMillis

    /**
     * Loads the cached lists immediately and refreshes in the background when one is stale or missing.
     *
     * The refresh is a few megabytes of text from three hosts, and nothing else in this app spends that on mobile data
     * without being asked: on a metered connection it waits for Wi-Fi, and the copy he already has goes on working. The
     * first fetch is the exception - with no list at all there is nothing to keep working, so it runs on whatever
     * network is there. Settings' own Update is his tap and is not held by this.
     */
    fun ensureLoaded() {
        scope.launch {
            preloadNow()
            val at = now()
            val stale = SOURCES.any { at - cacheOf(it).lastModified() > REFRESH_MS }
            if (stale && (!hasCache() || !metered())) refresh()
        }
    }

    /** Whether any source was ever downloaded: until one is, the merge holds no hosts at all. */
    private fun hasCache(): Boolean = SOURCES.any { cacheOf(it).isFile }

    /**
     * Whether the phone is on a metered connection now; a phone that will not say is treated as unmetered.
     *
     * A seam for the same reason [now] is one: a test that is about the refresh has no connection of its own to
     * describe, and what the platform reports in a test is an artefact of the test runner rather than an answer.
     */
    internal var metered: () -> Boolean = {
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
            cm.activeNetwork != null && cm.isActiveNetworkMetered
        }.getOrDefault(false)
    }

    /**
     * Parses the cached lists now, once per process, without waiting for them.
     *
     * The parse is every source's text - a few megabytes each - read into a host set: seconds of work. It used to
     * happen inside the first reader's open, on the way to a page; the app asks for it at start instead. A reader that
     * gets there first asks for the same work and waits for it exactly as it did before.
     */
    fun preload() {
        if (_list.value.size > 0) return
        scope.launch { preloadNow() }
    }

    private suspend fun preloadNow() {
        mutex.withLock {
            if (_list.value.size == 0) {
                migrateLegacy()
                try { publish() } catch (_: Exception) {}
            }
        }
    }

    private fun migrateLegacy() {
        val ads = cacheOf(SOURCES.first())
        if (legacyFile.isFile && !ads.isFile) {
            dir.mkdirs()
            if (!legacyFile.renameTo(ads)) legacyFile.delete()
        } else legacyFile.delete()
    }

    /** Parses and merges every cached source into [list]. Call with [mutex] held. */
    private fun publish() {
        var merged = BlockList.EMPTY
        var newest = 0L
        var cosmetic = CosmeticRules.EMPTY
        for (source in SOURCES) {
            val f = cacheOf(source)
            if (!f.isFile) continue
            if (source.cosmetic) cosmetic = f.bufferedReader().use { CosmeticRules.parse(it) }
            else merged += f.bufferedReader().use { BlockList.parse(it) }
            newest = maxOf(newest, f.lastModified())
        }
        if (merged.size > 0) _list.value = merged
        if (cosmetic.size > 0) _cosmetic.value = cosmetic
        _updatedAt.value = newest
    }

    /** The fetch under way, shared by everyone who asks while it runs. */
    private var inFlight: Deferred<Boolean>? = null
    private val inFlightLock = Any()

    /**
     * Settings > Sites > Block lists > Update: a fetch of his own, which he can stop.
     *
     * Not the shared one: the daily refresh has no stop to read, so joining it would put a Cancel button on a fetch
     * that cannot be stopped, and a button that does nothing is worse than no button. The two cannot fight over the
     * cache either - every write lands through the mutex as a temporary file renamed into place, which is the same
     * path a single fetch uses.
     */
    override suspend fun updateNow(stop: StopSignal): BlockListOutcome {
        val changed = refreshSources(stop)
        // Asked before "changed" is read: a stop that landed after the ad list and before the pop-up list did change
        // one of the two, and calling that "updated" would leave him thinking both had arrived.
        return when {
            stop.asked() -> BlockListOutcome.STOPPED
            changed -> BlockListOutcome.UPDATED
            else -> BlockListOutcome.FAILED
        }
    }

    /**
     * Fetches every source; true when at least one fresh list replaced its cache. ensureLoaded is called from the
     * warm-up and from every reader, so one fetch runs at a time: a caller arriving while one runs (the Update button
     * during the daily refresh) waits for it and gets its answer, rather than a "failed" for a fetch that is working.
     */
    suspend fun refresh(): Boolean = synchronized(inFlightLock) {
        inFlight?.takeIf { it.isActive } ?: scope.async { refreshSources() }.also { inFlight = it }
    }.await()

    private suspend fun refreshSources(stop: StopSignal = StopSignal()): Boolean {
        var changed = false
        for (source in SOURCES) {
            // Asked here, before a source is fetched and not inside one: a source is one download that either lands
            // whole or not at all, so this is the point a stop leaves the cache as consistent as a finished run would.
            if (stop.asked()) return changed
            for (url in source.urls) {
                if (stop.asked()) return changed
                val text = fetch(url) ?: continue
                if (!isRealList(source, text)) continue
                mutex.withLock {
                    dir.mkdirs()
                    val tmp = File(dir, source.name + ".tmp")
                    tmp.writeText(text)
                    // A rename onto an existing file fails on some file systems (as PatchCache handles): replace it.
                    val target = cacheOf(source)
                    if (tmp.renameTo(target) || (target.delete() && tmp.renameTo(target))) changed = true else tmp.delete()
                }
                break
            }
        }
        if (!changed) return false
        mutex.withLock {
            // publish() reads every source back from disk, and this runs in a scope with no exception handler: a cache
            // file that vanished between the rename and this read would be an uncaught exception and the app closing.
            // The lists keep what they already hold and the next refresh rewrites the file.
            runCatching { publish() }
            settings.setBlockListUpdatedAt(_updatedAt.value)
        }
        return true
    }

    /** The list's text, or null. A body over [MAX_BYTES] is refused rather than read whole into memory. */
    private fun fetch(url: String): String? = try {
        fetchOkHttp.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val body = r.body?.takeIf { r.isSuccessful && it.contentLength() <= MAX_BYTES } ?: return null
            val source = body.source()
            // request() buffers until it has that many bytes or the body ends: true means the body is too large.
            if (source.request(MAX_BYTES + 1)) null else source.buffer.readUtf8()
        }
    } catch (_: Exception) { null }

    /**
     * A reply is kept only when it is the list it claims to be: a host list with at least [Source.minHosts] hosts, or a
     * rule list with at least [Source.minSelectors] element-hiding rules. An error page served as 200 is neither.
     */
    private fun isRealList(source: Source, text: String): Boolean =
        if (source.cosmetic) CosmeticRules.parse(text).size >= source.minSelectors
        else BlockList.parse(text).size >= source.minHosts

    /**
     * One list: [urls] are tried in order and the first that parses to at least [minHosts] hosts wins. A [cosmetic]
     * source is read for its `##` rules only; its host rules are not this reader's request blocker to change.
     */
    class Source(
        val name: String,
        val urls: List<String>,
        val minHosts: Int,
        val cosmetic: Boolean = false,
        val minSelectors: Int = 0,
    )

    companion object {
        const val REFRESH_MS = 24L * 60 * 60 * 1000
        /** Far above any real list (AdGuard's DNS filter is a few MB). */
        const val MAX_BYTES = 32L * 1024 * 1024
        val SOURCES = listOf(
            Source(
                "ads",
                listOf(
                    "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
                    "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
                ),
                minHosts = 1000,
            ),
            Source("popups", listOf("https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/popupads.txt"), minHosts = 1000),
            // The element-hiding rules. None of the three lists above carries any (measured: the DNS filter and HaGeZi's
            // pop-up list are host lists, and AdGuard's element rules live in its separate filter), so a sheet built from
            // what was already downloaded would hide nothing. EasyList is the classic generic set; AdGuard's base filter
            // is the fallback.
            Source(
                "cosmetic",
                listOf(
                    "https://easylist.to/easylist/easylist.txt",
                    "https://filters.adtidy.org/extension/ublock/filters/2.txt",
                ),
                minHosts = 0,
                cosmetic = true,
                minSelectors = 500,
            ),
        )
    }
}
