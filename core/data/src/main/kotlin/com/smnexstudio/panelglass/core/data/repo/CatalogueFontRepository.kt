package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.CatalogueFontDownload
import com.smnexstudio.panelglass.core.model.CatalogueFontState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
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

    fun download(font: CatalogueFontDownload, title: String, description: String) {
        fetch(font, startIfMissing = true, title = title, description = description)
    }

    private fun fetch(font: CatalogueFontDownload, startIfMissing: Boolean, title: String = "", description: String = "") = scope.launch {
        val file = File(dir, font.relativePath)
        val stage = stage(font)
        val key = key(font)
        val shouldFetch = lock.withLock {
            if (states.value[font.id] is CatalogueFontState.Downloading) return@withLock false
            if (file.isFile && file.length() == font.size) {
                set(font, CatalogueFontState.Ready)
                return@withLock false
            }
            set(font, CatalogueFontState.Downloading(0, font.size))
            true
        }
        if (!shouldFetch) return@launch
        val staged = downloads.finalFile(stage)
        try {
            val verified = staged?.takeIf { it.isFile && it.length() == font.size }?.let { downloads.adopt(it, font.sha256) }
                ?: run {
                    if (!downloads.isActive(key)) {
                        if (!startIfMissing) throw IOException("Download interrupted")
                        downloads.start(key, font.url, stage, title, description, wifiOnly = false, allowRoaming = true)
                    }
                    downloads.await(key, stage, font.size, font.sha256, exactSize = true) { p ->
                        set(font, CatalogueFontState.Downloading(p.bytes, font.size))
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
    }

    fun delete(font: CatalogueFontDownload) {
        scope.launch {
            lock.withLock {
                if (states.value[font.id] is CatalogueFontState.Downloading) return@withLock
                try {
                    settings.forgetFont(font.id)
                    val file = File(dir, font.relativePath)
                    if (file.exists() && !file.delete()) throw IOException("Could not delete font")
                    File(file.parentFile, "incoming.part").delete()
                    file.parentFile?.delete()
                    downloads.cancel(key(font))
                    downloads.finalFile(stage(font))?.delete()
                    set(font, CatalogueFontState.Missing)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Leave a real font selectable and the delete action available for another try.
                    set(font, if (File(dir, font.relativePath).isFile) CatalogueFontState.Ready else CatalogueFontState.Failed)
                }
            }
        }
    }

    private fun set(font: CatalogueFontDownload, value: CatalogueFontState) = states.update { it + (font.id to value) }
    private fun stage(font: CatalogueFontDownload) = "font-downloads/${font.relativePath}"
    private fun key(font: CatalogueFontDownload) = "font:${font.id}:${font.sha256}"
}
