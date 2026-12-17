package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import com.smnexstudio.panelglass.core.data.download.DownloadNetwork
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.CatalogueFontDownload
import com.smnexstudio.panelglass.core.model.CatalogueFontState
import com.smnexstudio.panelglass.core.model.FontId
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** The catalogue's full fonts. DownloadManager owns the transfer; only verified files reach the internal font directory. */
@Singleton
class CatalogueFontRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val downloads: SystemDownloads,
    private val settings: SettingsRepository,
) {
    private val dir = File(context.filesDir, CatalogueFontDownload.DIRECTORY)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val states = MutableStateFlow<Map<String, CatalogueFontState>>(emptyMap())
    /** The transfer this repository is following for each family, so a row that starts one now can stop the queued one. */
    private val jobs = ConcurrentHashMap<String, Job>()
    val state = states.asStateFlow()

    /** Pick up an Android transfer (or the gap between verification and installation) after a process restart. */
    fun resume(fonts: List<CatalogueFontDownload>) = scope.launch {
        for (font in fonts) {
            val stage = stage(font)
            if (downloads.isActive(key(font)) || downloads.finalFile(stage)?.isFile == true) {
                fetch(font, startIfMissing = false)
            }
        }
    }

    /**
     * Fetches one family. The transfer follows "download over Wi-Fi only": with the switch on, Android holds it until
     * the phone is on Wi-Fi, exactly as it holds a model or a language pack, and the row shows [CatalogueFontState.WaitingForWifi]
     * while it waits.
     */
    fun download(font: CatalogueFontDownload, title: String, description: String) {
        fetch(font, startIfMissing = true, title = title, description = description, allowMetered = false)
    }

    /**
     * Fetches one family now, on whatever connection the phone is on, for the row that offers to start a waiting
     * transfer rather than leave him looking at a button that does nothing.
     *
     * The queued transfer has to go first: Android's downloader cannot be told to allow mobile data after it has been
     * enqueued, so its record is removed and a new one is made.
     */
    fun downloadNow(font: CatalogueFontDownload, title: String, description: String) = scope.launch {
        jobs.remove(font.id)?.cancelAndJoin()
        downloads.cancel(key(font))
        lock.withLock { set(font, CatalogueFontState.Missing) }
        fetch(font, startIfMissing = true, title = title, description = description, allowMetered = true)
    }

    private fun fetch(
        font: CatalogueFontDownload,
        startIfMissing: Boolean,
        title: String = "",
        description: String = "",
        allowMetered: Boolean = false,
    ): Job = scope.launch {
        val file = File(dir, font.relativePath)
        val stage = stage(font)
        val key = key(font)
        val shouldFetch = lock.withLock {
            val inFlight = states.value[font.id]
            if (inFlight is CatalogueFontState.Downloading || inFlight is CatalogueFontState.WaitingForWifi) return@withLock false
            if (file.isFile && file.length() == font.size) {
                set(font, CatalogueFontState.Ready)
                return@withLock false
            }
            set(font, CatalogueFontState.Downloading(0, font.size))
            true
        }
        if (!shouldFetch) return@launch
        // The switch, unless this one row was told to go now: a font waits for Wi-Fi like every other download here.
        val wifiOnly = wifiOnlyFor(DownloadNetwork.wifiOnly, allowMetered)
        val staged = downloads.finalFile(stage)
        try {
            val verified = staged?.takeIf { it.isFile && it.length() == font.size }?.let { downloads.adopt(it, font.sha256) }
                ?: run {
                    if (!downloads.isActive(key)) {
                        if (!startIfMissing) throw IOException("Download interrupted")
                        downloads.start(key, font.url, stage, title, description, wifiOnly = wifiOnly, allowRoaming = false)
                    }
                    downloads.await(key, stage, font.size, font.sha256, exactSize = true) { p ->
                        set(font, stateFor(p.note, p.bytes, font.size))
                    }
                }
            lock.withLock {
                // The transfer was checked in external storage. Copy and verify that exact copy in internal storage
                // before publishing it, so neither a partial copy nor a changed staged file can be used by the renderer.
                file.parentFile?.mkdirs()
                val temp = File(file.parentFile, "incoming.part")
                try {
                    verified.copyTo(temp, overwrite = true)
                    if (temp.length() != font.size || !downloads.hasHash(temp, font.sha256) || !temp.renameTo(file)) {
                        throw IOException("Could not install font")
                    }
                } finally {
                    temp.delete()
                }
                verified.delete()
                // If a restart found the staged final file while its old Android record still existed, drop it now.
                if (downloads.isActive(key)) downloads.cancel(key)
                set(font, CatalogueFontState.Ready)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            lock.withLock {
                staged?.delete()
                set(font, CatalogueFontState.Failed)
            }
        }
    }.also { jobs[font.id] = it }

    fun delete(font: CatalogueFontDownload) {
        scope.launch { remove(font) }
    }

    /**
     * Deletes a family's files and forgets every pick that names it, answering when the bytes are gone.
     *
     * The Storage page asks for this one: its number has to drop before it is measured again, which a delete launched
     * into the repository's own scope cannot promise.
     */
    suspend fun remove(font: CatalogueFontDownload): Boolean = lock.withLock {
        val inFlight = states.value[font.id]
        if (inFlight is CatalogueFontState.Downloading || inFlight is CatalogueFontState.WaitingForWifi) return@withLock false
        try {
            settings.forgetFont(font.id)
            val file = File(dir, font.relativePath)
            if (file.exists() && !file.delete()) throw IOException("Could not delete font")
            File(file.parentFile, "incoming.part").delete()
            file.parentFile?.delete()
            downloads.cancel(key(font))
            downloads.finalFile(stage(font))?.delete()
            set(font, CatalogueFontState.Missing)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Leave a real font selectable and the delete action available for another try.
            set(font, if (File(dir, font.relativePath).isFile) CatalogueFontState.Ready else CatalogueFontState.Failed)
            false
        }
    }

    /**
     * Deletes the leftovers of a download that never finished: the part file inside a family's folder and the staging
     * copy Android's downloader wrote. Neither is a font, and nothing else would ever remove them.
     *
     * Answers whether the bytes are gone, so the row that asked can say so when they are not instead of leaving the tap
     * with nothing behind it.
     */
    fun deleteLeftover(id: String): Boolean {
        val family = id.removePrefix(FontId.CATALOGUE)
        val parts = File(dir, family).listFiles().orEmpty().filter { it.name.endsWith(PART) }
        val staged = downloads.root()?.let { root -> File(File(root, STAGING), family).listFiles().orEmpty().toList() }.orEmpty()
        val left = parts.count { !it.delete() } + staged.count { !it.delete() }
        return left == 0
    }

    /**
     * Deletes a family's bytes by id, for a row whose family this build's catalogue no longer carries.
     *
     * [remove] needs the family's pinned download to know which file is its own; a family the catalogue dropped has no
     * such record, so the folder that [sizes] counts is what goes, together with the staging copy beside it. The picks
     * that named it are forgotten first, exactly as [remove] does, so nothing is left asking the reader for a font that
     * is gone. Answers whether the bytes are gone.
     */
    suspend fun removeFamily(id: String): Boolean = lock.withLock {
        val family = id.removePrefix(FontId.CATALOGUE)
        // An id that is not a plain family name could name another family's folder, and this deletes what it is given.
        if (!id.startsWith(FontId.CATALOGUE) || !family.matches(Regex("[a-z0-9_]+"))) return@withLock false
        try {
            settings.forgetFont(id)
            val folder = File(dir, family)
            val left = folder.listFiles().orEmpty().count { !it.delete() }
            folder.delete()
            downloads.root()?.let { root ->
                val staged = File(File(root, STAGING), family)
                staged.listFiles().orEmpty().forEach { it.delete() }
                staged.delete()
            }
            states.update { it - id }
            left == 0
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** One place a font's bytes are on the phone: a family that is installed, or the leftover of one that never finished. */
    data class FontBytes(val id: String, val bytes: Long, val leftover: Boolean)

    /**
     * Every byte the catalogue's fonts take, wherever they are, because a count that misses one place shows a family as
     * absent while its bytes sit on disk with nothing able to delete them:
     *
     * - the installed families, one folder per family under [dir];
     * - the `incoming.part` a failed install left in a family's folder, beside the file it never replaced;
     * - the staging copy Android's downloader writes under `externalFilesDir/font-downloads`, before anything is
     *   installed. It is the only one of the three outside internal storage, and it is why the two directories are
     *   walked rather than one.
     */
    fun sizes(): List<FontBytes> = buildList {
        for (family in dir.listFiles().orEmpty()) {
            if (!family.isDirectory) continue
            val id = FontId.CATALOGUE + family.name
            for (file in family.listFiles().orEmpty()) {
                if (file.isFile) add(FontBytes(id, file.length(), leftover = file.name.endsWith(PART)))
            }
        }
        val staging = downloads.root()?.let { File(it, STAGING) } ?: return@buildList
        for (file in staging.walkTopDown()) {
            if (!file.isFile) continue
            val family = file.parentFile?.name ?: continue
            add(FontBytes(FontId.CATALOGUE + family, file.length(), leftover = true))
        }
    }

    private fun set(font: CatalogueFontDownload, value: CatalogueFontState) = states.update { it + (font.id to value) }
    private fun stage(font: CatalogueFontDownload) = "$STAGING/${font.relativePath}"
    private fun key(font: CatalogueFontDownload) = "font:${font.id}:${font.sha256}"

    internal companion object {
        /** Where Android's downloader stages a family before it is verified and installed. */
        const val STAGING = "font-downloads"

        /** The name an unfinished install leaves beside the file it never replaced. */
        const val PART = ".part"

        /**
         * Whether a transfer has to wait for Wi-Fi: the app's own switch decides, and the one exception is the row that
         * asks for this transfer now, on the connection the phone is on.
         */
        internal fun wifiOnlyFor(switchOn: Boolean, allowMetered: Boolean): Boolean = switchOn && !allowMetered

        /**
         * What a progress report from the downloader means. Android says a Wi-Fi-only transfer is waiting by reporting it
         * as queued with no reason and naming the wait in the note; that is the state the row shows, and anything else
         * is progress.
         */
        internal fun stateFor(note: String?, bytes: Long, total: Long): CatalogueFontState =
            if (note == SystemDownloads.WAITING_FOR_WIFI) CatalogueFontState.WaitingForWifi
            else CatalogueFontState.Downloading(bytes, total)
    }
}
