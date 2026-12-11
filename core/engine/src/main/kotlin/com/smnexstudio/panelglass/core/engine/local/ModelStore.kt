package com.smnexstudio.panelglass.core.engine.local

import android.content.Context
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.model.ModelState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** One [ModelStore] per on-device model. */
@Singleton
class ModelStores @Inject constructor(
    @ApplicationContext context: Context,
    downloads: SystemDownloads,
) {
    private val stores = LocalModel.entries.associateWith { ModelStore(context, downloads, it) }
    operator fun get(model: LocalModel): ModelStore = stores.getValue(model)
    val all: Collection<ModelStore> get() = stores.values

    init {
        // Models that are no longer offered, or that a release renamed: give their space back (up to 2.6 GB).
        CoroutineScope(Dispatchers.IO).launch {
            val dirs = listOfNotNull(File(context.filesDir, "models"), downloads.root()?.let { File(it, "models") })
            for (dir in dirs) dir.listFiles()?.forEach { file ->
                if (file.isFile && LocalModel.isStaleFile(file.name)) file.delete()
            }
        }
    }
}

/**
 * Owns one on-device model file: where it lives, whether it is present, and how it gets there. Android's
 * DownloadManager ([SystemDownloads]) fetches it in the background, so switching apps or closing Panelglass does not
 * stop it; the store only follows its progress, and picks it up again after a restart.
 *
 * New files live in the app-specific external directory (`models/`); a file already in the older internal
 * `filesDir/models/` (earlier installs, side-loads) is still used where it is.
 */
class ModelStore(
    private val context: Context,
    private val downloads: SystemDownloads,
    val model: LocalModel,
) {
    private val legacyFile: File get() = File(File(context.filesDir, "models"), model.fileName)
    private val relativePath: String get() = "models/" + model.fileName
    /** Where DownloadManager writes and the checked file stays ([SystemDownloads.finalFile]). */
    private val externalFile: File? get() = downloads.finalFile(relativePath)
    private val downloadedFile: File get() = externalFile ?: legacyFile

    /** The model on disk: the older internal copy when there is one, else the downloaded one. */
    val modelFile: File get() = if (legacyFile.isFile) legacyFile else downloadedFile
    private val partFile: File get() = File((externalFile ?: legacyFile).path + ".part")
    private val key: String get() = "model:" + model.name

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** The hash [awaitSettled] waits on; set before the state reports [SystemDownloads.CHECKING], never after. */
    @Volatile private var settling: CompletableDeferred<Unit>? = null

    /**
     * The state, filled on [scope] rather than in its own field.
     *
     * These stores are built during Hilt injection, on the thread that asked for the app's graph - the main thread of a
     * cold start - and [onDisk] is a file stat plus a SharedPreferences read for every model that has ever been verified.
     * The first read happens on IO instead; [awaitState] is how a caller that decides at startup waits for it rather
     * than reading the placeholder below.
     */
    private val _state = MutableStateFlow<ModelState>(ModelState.Missing)
    val state: StateFlow<ModelState> = _state

    /** Completed once the disk has been read for the first time: what [awaitState] waits on. */
    private val loaded = CompletableDeferred<Unit>()

    val isReady: Boolean get() = _state.value is ModelState.Ready

    init {
        scope.launch {
            _state.value = onDisk()
            // Follow a running download, or start the hash of an unchecked file, before the first read is reported as
            // done: a caller that waits on [loaded] and then reads "checking" must find the check it is waiting for.
            if (downloads.isActive(key)) follow() else if (unchecked() != null) check()
            loaded.complete(Unit)
        }
    }

    /** The state once the disk has been read: for a decision taken before the first read has finished. */
    suspend fun awaitState(): ModelState {
        loaded.await()
        return _state.value
    }

    /**
     * The state once a check that is already running has finished.
     *
     * A complete-looking file found on disk (an earlier install's, a side-load) is hashed before it may be loaded, and
     * the state reports [ModelState.Downloading] with [SystemDownloads.CHECKING] while that runs. That is a model on
     * the phone, not a missing one: a page asked for during the hash used to fail with "the model is not downloaded
     * yet", which was the one thing that was not true. A download that is still running is not waited on - it can take
     * minutes, and what the state says about it is honest.
     */
    suspend fun awaitSettled(): ModelState {
        loaded.await()
        while (true) {
            val state = _state.value
            if ((state as? ModelState.Downloading)?.note != SystemDownloads.CHECKING) return state
            // [settling] is published before the state says CHECKING, so a state that says it always has a check to
            // join; the loop also covers a second check started while this one was finishing.
            val gate = settling ?: return state
            gate.join()
            // The check this state belongs to has ended and the state did not move: there is nothing left to wait for,
            // and asking again would spin on a finished gate for as long as the page waits. A check that died without
            // a state of its own is how a state gets here.
            if (_state.value === state) return state
        }
    }

    /** Ready only once the file's SHA-256 has been checked where it will be loaded from. */
    private fun isReadyOnDisk() = modelFile.let {
        it.length() >= model.minValidBytes && downloads.isVerified(it, model.sha256)
    }

    /** A complete-looking file that has not been checked yet: an earlier install's or a side-load. */
    private fun unchecked(): File? = if (isReadyOnDisk()) null
        else listOfNotNull(legacyFile, externalFile).firstOrNull { it.length() >= model.minValidBytes }

    private fun onDisk(): ModelState = when {
        isReadyOnDisk() -> ModelState.Ready(modelFile.length())
        else -> unchecked()?.let { ModelState.Downloading(it.length(), it.length(), SystemDownloads.CHECKING) } ?: ModelState.Missing
    }

    fun refresh() {
        // The same reads as the first load, so the same thread: a refresh is asked for from a settings screen, which is
        // not a reason to stat every model file on the main thread.
        scope.launch {
            if (job?.isActive == true) return@launch
            if (downloads.isActive(key)) { follow(); return@launch }
            if (unchecked() != null) { check(); return@launch }
            _state.value = onDisk()
        }
    }

    /** Hashes a file found on disk once ([SystemDownloads.adopt]); one that does not match is deleted. */
    private fun check() {
        val file = unchecked() ?: return
        // The gate goes out first: a reader that sees CHECKING must be able to join the check, and the state used to be
        // set one line before the job existed, which left a window where it saw CHECKING and nothing to wait for.
        val gate = CompletableDeferred<Unit>()
        settling = gate
        _state.value = ModelState.Downloading(file.length(), file.length(), SystemDownloads.CHECKING)
        job = scope.launch {
            try {
                val ok = downloads.adopt(file, model.sha256)
                _state.value = if (ok != null) ModelState.Ready(ok.length()) else ModelState.Failed(SystemDownloads.CORRUPT)
            } catch (e: CancellationException) {
                // No check is running any more, so nothing may still say one is.
                _state.value = ModelState.Missing
                throw e
            } catch (e: Exception) {
                // A check that could not finish still has to leave a state behind: one left at CHECKING is a state
                // [awaitSettled] can never leave, and the row says "checking the file" for good.
                _state.value = ModelState.Failed(SystemDownloads.CORRUPT)
            } finally {
                gate.complete(Unit)
            }
        }
    }

    fun download() {
        if (job?.isActive == true || isReadyOnDisk()) return
        try {
            downloads.start(key, model.url, relativePath, "Panelglass · ${model.label}")
        } catch (e: IOException) {
            _state.value = ModelState.Failed(e.message ?: "Download failed"); return
        }
        follow()
    }

    /** Mirrors the system download into [state] until it ends. Stopping this does not stop the download. */
    private fun follow() {
        _state.value = ModelState.Downloading(0, model.bytes)
        job = scope.launch {
            try {
                val file = downloads.await(key, relativePath, model.minValidBytes, model.sha256) { p ->
                    _state.value = ModelState.Downloading(p.bytes, if (p.total > 0) p.total else model.bytes, p.note)
                }
                _state.value = ModelState.Ready(file.length())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ModelState.Failed(e.message?.takeIf { it.length < 80 } ?: "Download failed")
            }
        }
    }

    fun cancel() {
        job?.cancel(); job = null
        downloads.cancel(key)
        partFile.delete()
        _state.value = if (isReadyOnDisk()) ModelState.Ready(modelFile.length()) else ModelState.Missing
    }

    fun delete() {
        cancel()
        legacyFile.delete(); downloadedFile.delete(); externalFile?.delete(); partFile.delete()
        _state.value = ModelState.Missing
    }
}
