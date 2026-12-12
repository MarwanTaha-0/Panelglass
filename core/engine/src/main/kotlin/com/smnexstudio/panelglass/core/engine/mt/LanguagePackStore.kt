package com.smnexstudio.panelglass.core.engine.mt

import com.google.mlkit.common.model.DownloadConditions
import com.smnexstudio.panelglass.core.data.download.DownloadNetwork
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.smnexstudio.panelglass.core.model.Lang
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** The "Google Translate" (ML Kit) language packs on the phone, and the ones being fetched. Tags are ML Kit tags. */
data class PackState(
    val downloaded: Set<String> = emptySet(),
    /** Asked for and not finished yet, the one in [current] included. */
    val pending: Set<String> = emptySet(),
    /** The pack being fetched right now. */
    val current: String? = null,
    /** The last pack that failed to download, until it is asked for again. */
    val failed: String? = null,
    /**
     * The pack being fetched is held by ML Kit for Wi-Fi, because Settings allows it on Wi-Fi only and the phone is on
     * mobile data. It is a wait and not a failure, and it is the one thing that tells the two apart on a screen: ML Kit
     * says nothing while it waits.
     */
    val waitingForWifi: Boolean = false,
    /**
     * Packs are still asked for this long after the ask, with nothing arriving. ML Kit gives no progress and no reason,
     * so this is the point where a screen stops saying "downloading" and offers the ask again instead.
     */
    val stalled: Boolean = false,
) {
    fun has(tag: String): Boolean = tag == LanguagePackStore.BUILT_IN || tag in downloaded
}

/** The ML Kit model manager behind an interface so JVM tests can script it. */
interface PackManager {
    suspend fun downloaded(): Set<String>
    suspend fun download(tag: String)
    suspend fun delete(tag: String)
}

/** Which of a pair's packs may not be fetched on the fly: the engine asks before its first use of a pair. */
fun interface PackGate {
    /** The tags of [tags] that are missing and must be downloaded by the user first; empty when the pair may run. */
    suspend fun missing(tags: Collection<String>): Set<String>

    companion object {
        /** Everything allowed: what a translator uses when nothing is bound (JVM tests). */
        val OPEN = PackGate { emptySet() }
    }
}

/**
 * Downloads and deletes ML Kit translation packs (~30 MB each; English is built in).
 *
 * Japanese, Korean and Chinese are [AUTOMATIC]: fetched once after install ([ensureAutomatic]) and, should one be
 * missing, fetched on first use. Every other language is downloaded only when the user asks (Settings, or the
 * one-tap Download the reader and the Try box offer on [com.smnexstudio.panelglass.core.model.EngineFailure.PackMissing]),
 * so nobody stores Hindi, Spanish or Arabic without using them. Downloads run one at a time in the store's own scope,
 * so leaving a screen does not cancel them.
 */
@Singleton
class LanguagePackStore @Inject constructor() : PackGate {
    var manager: PackManager = MlKitPackManager()

    /** Removes this app's still-waiting downloads whose address holds the given text; bound to the system downloads. */
    var dropWaiting: (String) -> Int = { 0 }
    var dropPackDownload: (String) -> Int = { 0 }
    private val activePacks = mutableMapOf<String, MutableSet<Job>>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Mutex()
    private val jobs = ArrayList<Job>()
    private var stallJob: Job? = null

    /** How long packs may stay asked for with nothing arriving. A test shortens it; nothing in the app sets it. */
    internal var stallMs: Long = STALL_MS

    /** How often that is checked. A test shortens it; nothing in the app sets it. */
    internal var stallCheckMs: Long = STALL_CHECK_MS

    private val _state = MutableStateFlow(PackState())
    val state: StateFlow<PackState> = _state

    /** Re-reads what ML Kit has on disk. */
    fun refresh() {
        scope.launch { onDisk() }
    }

    /** Queues [tags] for download (those already present are skipped). */
    fun download(tags: Collection<String>) {
        val want = tags.filter { it != BUILT_IN }.toSet()
        if (want.isEmpty()) return
        _state.update { it.copy(pending = it.pending + want, failed = null, stalled = false) }
        track(scope.launch { fetch(want) })
        armStall()
    }

    /** Downloads [tags] and waits for them: true when every one is on the phone afterwards. */
    suspend fun downloadNow(tags: Collection<String>): Boolean {
        val want = tags.filter { it != BUILT_IN }.toSet()
        if (want.isEmpty()) return true
        _state.update { it.copy(pending = it.pending + want, failed = null, stalled = false) }
        armStall()
        return fetch(want)
    }

    /**
     * Watches the packs still asked for, and marks them [PackState.stalled] once [STALL_MS] has gone by with nothing
     * arriving. It ends by itself as soon as nothing is pending, and asking again clears the mark and arms it again.
     */
    private fun armStall() {
        // The watch counts from the request that armed it. One watch serving every download meant a pack asked for while
        // an older one was still waiting inherited the older one's elapsed time, and a download a moment old could be
        // marked stalled. Asking again restarts the count, which is what asking again means.
        stallJob?.cancel()
        stallJob = scope.launch {
            var waited = 0L
            while (waited < stallMs) {
                delay(stallCheckMs)
                waited += stallCheckMs
                if (_state.value.pending.isEmpty()) return@launch
            }
            if (_state.value.pending.isNotEmpty()) _state.update { it.copy(stalled = true) }
        }
    }

    /**
     * Fetches the [AUTOMATIC] packs still missing, over the networks the user allowed. The caller runs it at first start and remembers
     * that it succeeded, so a pack the user deletes later is not brought back.
     */
    suspend fun ensureAutomatic(): Boolean = downloadNow(AUTOMATIC)

    fun delete(tag: String) {
        if (tag == BUILT_IN) return
        scope.launch {
            queue.withLock { runCatching { manager.delete(tag) } }
            onDisk()
        }
    }

    /**
     * Stops asking. The tracked fetches are cancelled, and ML Kit's own queued pack downloads are removed from the
     * system's download list ([dropWaiting]): that is the only way to stop a request ML Kit has already handed over,
     * and without it a pack cancelled while waiting for Wi-Fi would land later, unasked. Packs that arrived stay.
     */
    fun cancel() {
        synchronized(jobs) { jobs.forEach { it.cancel() }; jobs.clear() }
        stallJob?.cancel(); stallJob = null
        runCatching { dropWaiting(PACKS_URL) }
        _state.update { it.copy(pending = emptySet(), current = null, waitingForWifi = false, stalled = false) }
    }

    /** Cancels only the selected language, including its own waiting system transfer. */
    fun cancel(tag: String) {
        if (tag == BUILT_IN) return
        synchronized(activePacks) {
            _state.update {
                val pending = it.pending - tag
                it.copy(pending = pending, current = it.current.takeUnless { current -> current == tag },
                    waitingForWifi = it.waitingForWifi && pending.isNotEmpty() && it.current != tag,
                    stalled = it.stalled && pending.isNotEmpty())
            }
            activePacks.remove(tag)?.forEach { it.cancel() }
        }
        // ML Kit 17 uses a sorted pair with English and the legacy code iw for Hebrew.
        val filename = listOf(BUILT_IN, if (tag == "he") "iw" else tag).sorted().joinToString("_") + ".zip"
        runCatching { dropPackDownload(filename) }
    }

    private suspend fun fetchPack(tag: String): Boolean = supervisorScope {
        val work = synchronized(activePacks) {
            if (tag !in _state.value.pending) return@supervisorScope false
            async(start = CoroutineStart.LAZY) { manager.download(tag) }.also {
                activePacks.getOrPut(tag) { mutableSetOf() }.add(it)
            }
        }
        try {
            work.await()
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            currentCoroutineContext().ensureActive() // Parent cancellation still cancels the entire caller.
            false // Only this pack's child was cancelled, so its siblings still run.
        } finally {
            synchronized(activePacks) {
                activePacks[tag]?.let { jobs -> if (jobs.remove(work) && jobs.isEmpty()) activePacks.remove(tag) }
            }
        }
    }

    /**
     * Asks ML Kit again for the packs still waiting, under the networks allowed now ([DownloadNetwork]): a pack asked
     * for Wi-Fi only keeps waiting for Wi-Fi after the user allows mobile data. The original request goes on; this
     * one runs beside it, and whichever finishes first brings the pack.
     */
    fun retryPending() {
        val waiting = _state.value.pending + listOfNotNull(_state.value.current)
        if (waiting.isEmpty()) return
        track(scope.launch {
            for (tag in waiting) runCatching { fetchPack(tag) }
            onDisk()
        })
    }

    /** What ML Kit has on the phone now, read from it (not the last known [state]). */
    suspend fun downloadedNow(): Set<String> = onDisk()

    override suspend fun missing(tags: Collection<String>): Set<String> {
        val need = tags.filter { it != BUILT_IN && it !in AUTOMATIC }.toSet()
        if (need.isEmpty()) return emptySet()
        return need - onDisk()
    }

    private suspend fun fetch(want: Set<String>): Boolean = queue.withLock {
        var ok = true
        val have = onDisk().toMutableSet()
        for (tag in want) {
            if (tag !in _state.value.pending) { ok = false; continue }
            if (tag in have) { _state.update { it.copy(pending = it.pending - tag) }; continue }
            // With no network at all nothing can be fetched, and ML Kit would wait on it without a word: the pack is
            // left not downloaded, so the screen offers Download again, and the caller is answered at once.
            if (!DownloadNetwork.online) {
                ok = false
                _state.update { it.copy(pending = it.pending - tag, current = null, waitingForWifi = false) }
                continue
            }
            val heldForWifi = DownloadNetwork.wifiOnly && DownloadNetwork.metered
            _state.update { it.copy(current = tag, waitingForWifi = heldForWifi) }
            try {
                // ML Kit waits for the network it was asked for and says nothing meanwhile, so the wait is bounded here:
                // a pack that has not arrived in this long leaves the caller free to say so and stays pending, and ML
                // Kit goes on fetching it if it was only slow.
                val arrived = withTimeoutOrNull(WAIT_MS) { fetchPack(tag) } == true
                if (arrived) {
                    have += tag
                    _state.update { it.copy(downloaded = it.downloaded + tag, pending = it.pending - tag, current = null, waitingForWifi = false) }
                } else {
                    ok = false
                    // Still asked for: ML Kit holds the request, so the pack stays pending and the screen keeps saying
                    // what it is waiting for.
                    _state.update { it.copy(current = null, waitingForWifi = tag in it.pending && DownloadNetwork.wifiOnly && DownloadNetwork.metered) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _state.update { it.copy(pending = it.pending - want, current = null, waitingForWifi = false) }
                throw e
            } catch (e: Exception) {
                ok = false
                _state.update { it.copy(pending = it.pending - tag, current = null, waitingForWifi = false, failed = tag) }
            }
        }
        ok
    }

    private suspend fun onDisk(): Set<String> {
        val have = runCatching { manager.downloaded() }.getOrDefault(_state.value.downloaded)
        _state.update { it.copy(downloaded = have) }
        return have
    }

    private fun track(job: Job) {
        synchronized(jobs) { jobs.removeAll { !it.isActive }; jobs += job }
    }

    companion object {
        /** ML Kit ships English inside the library: never downloaded, never deleted. */
        const val BUILT_IN: String = TranslateLanguage.ENGLISH

        /** How long one pack is waited for before the caller is let go; the fetch itself is not stopped by this. */
        const val WAIT_MS = 180_000L

        /** How long packs may stay asked for with nothing arriving before a screen stops saying "downloading". */
        const val STALL_MS = 600_000L

        /** How often that is checked. */
        private const val STALL_CHECK_MS = 30_000L

        /** Where ML Kit's own pack requests sit in the system's download list, so [cancel] can remove them. */
        const val PACKS_URL = "/edgedl/translate/"

        /** Fetched without asking: the languages most manga, manhwa and manhua are read from. */
        val AUTOMATIC: Set<String> = setOf(TranslateLanguage.JAPANESE, TranslateLanguage.KOREAN, TranslateLanguage.CHINESE)

        /** Distinct ML Kit tags for the app's languages (both Chinese variants share one model), in [Lang] order. */
        val ALL_TAGS: List<String> = Lang.entries.map { GoogleTranslateEngine.tag(it) }.distinct()

        /**
         * The packs a screen lists: [ALL_TAGS] first, then every other pack on the phone.
         *
         * The reader translates a page between any two of ML Kit's languages, not only the app's: a pack for one of
         * those arrives without ever being in [ALL_TAGS], and it is counted in the storage figure like any other. A
         * list built from [ALL_TAGS] alone left it on the phone with no row to delete it.
         */
        fun listed(downloaded: Set<String>): List<String> =
            ALL_TAGS + downloaded.filter { it !in ALL_TAGS }.sorted()

        fun displayName(tag: String): String = Lang.entries.firstOrNull { GoogleTranslateEngine.tag(it) == tag }?.displayName ?: tag
    }
}

private class MlKitPackManager : PackManager {
    // Lazy: RemoteModelManager needs the ML Kit context, which only exists inside a running app.
    private val rm by lazy { RemoteModelManager.getInstance() }
    private fun model(tag: String) = TranslateRemoteModel.Builder(tag).build()

    override suspend fun downloaded(): Set<String> =
        rm.getDownloadedModels(TranslateRemoteModel::class.java).await().map { it.language }.toSet()

    /** Wi-Fi only unless the user allowed mobile data ([DownloadNetwork]); ML Kit then waits for Wi-Fi. */
    override suspend fun download(tag: String) {
        val conditions = DownloadConditions.Builder().apply { if (DownloadNetwork.wifiOnly) requireWifi() }.build()
        rm.download(model(tag), conditions).await()
    }
    override suspend fun delete(tag: String) { rm.deleteDownloadedModel(model(tag)).await() }
}
