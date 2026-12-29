package com.smnexstudio.panelglass.core.data.backup

import androidx.room.withTransaction
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.work.StopSignal
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.FontId
import com.smnexstudio.panelglass.core.model.FontSlot
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Pronoun
import com.smnexstudio.panelglass.core.model.SeriesNotes
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.model.TranslationNotes
import com.smnexstudio.panelglass.core.model.WebUrl
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A backup (Settings › Backup & restore): the user's sites, every series' glossary and notes, the translation notes,
 * and the app's settings. Not API keys, downloaded models, Studio files, history, saved pages, or the two folders as
 * permissions - a tree URI is a grant this phone made, so the file keeps their names as a hint and restore asks for
 * them again. Languages, engines and pronouns are kept as names, so a file from another version opens, and a value
 * this version does not know falls back to the default instead of failing the file.
 *
 * [version] 2 added [settings] and the two folder names. A version 1 file still restores exactly what it holds, with
 * the settings it never had left alone; a file from a newer version is refused before anything is written.
 *
 * A Studio series' glossary terms and its notes are left out beside its remembered effects, for the same reason: their
 * key is a manga id that only this phone numbers, so on another install the same id belongs to whatever series that
 * install numbered the same way, and the terms would be handed to a series the user never wrote them for.
 */
@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val createdAt: Long = 0,
    val appVersion: String = "",
    val sites: List<BackupSite> = emptyList(),
    val glossary: List<BackupTerm> = emptyList(),
    val seriesNotes: List<BackupNotes> = emptyList(),
    /** Settings › Languages & notes › Translation notes; null in a file that has none. */
    val translationNotes: String? = null,
    /** Every setting a user would name, by the key the app stores it under; empty in a version 1 file. */
    val settings: Map<String, String> = emptyMap(),
    /**
     * The three folders' own names, as a hint only: the grant behind each is this phone's, so a restore cannot bring it
     * back and says which folder to pick again instead. The export folder travels on the same terms as the other two
     * rather than not at all: the permission cannot move, but which folder he had picked is his to be told.
     */
    val mihonFolder: String? = null,
    val saveFolder: String? = null,
    val exportFolder: String? = null,
) {
    companion object {
        const val FORMAT = "panelglass-backup"
        const val VERSION = 2
    }
}

@Serializable
data class BackupSite(
    val name: String,
    val url: String,
    val pinned: Boolean = false,
    val sortOrder: Int = 0,
    val sourceLang: String? = null,
    val targetLang: String? = null,
    val engineId: String? = null,
    val adBlockEnabled: Boolean = true,
    /** Null follows the app's default; a backup of an older version has no opinion, as a site saved then did. */
    val hideAdBoxes: Boolean? = null,
    val autoTranslate: Boolean = false,
)

@Serializable
data class BackupTerm(val seriesKey: String, val source: String, val target: String, val pronoun: String? = null)

@Serializable
data class BackupNotes(val seriesKey: String, val notes: String)

/**
 * What a backup holds, or what a restore wrote: counted for the screen.
 *
 * [mihonFolder] and [saveFolder] are the names the file remembers and the restore cannot bring back, because the grant
 * behind them belongs to the phone that made the file. The screen names them so he knows which folder to pick again.
 */
data class BackupSummary(
    val sites: Int,
    val terms: Int,
    val series: Int,
    val translationNotes: Boolean,
    val mihonFolder: String? = null,
    val saveFolder: String? = null,
    val exportFolder: String? = null,
    /**
     * Font choices this restore had to clear: a backup carries no font files, so a pick naming a family this phone does
     * not have could not letter a page. Cleared is not the end of it - each one is in [pendingFonts], and the screen
     * offers them back.
     */
    val fontsMissing: Int = 0,
    /**
     * The picks behind [fontsMissing], each with the lettering it was chosen for, so the Backup page can list them and he
     * decides family by family: download it, or leave that kind of text on Auto.
     */
    val pendingFonts: List<RestoredFont> = emptyList(),
    /**
     * Settings the file carried that this phone refused to write because they were too long for what that setting may
     * hold. Named rather than silently dropped: a restore that left something behind has to say so.
     */
    val settingsRefused: List<String> = emptyList(),
)

/**
 * A font pick a restore could not use, waiting for his decision.
 *
 * [id] is the id the file named; [slot] is the lettering it was chosen for. [downloadable] separates a family of the
 * app's catalogue, which this phone can fetch again, from a font he added on the other phone, whose file a backup never
 * carries and which has to be added here again. [size] is what that download is, in bytes, kept here so the screen can
 * say it even on a build whose catalogue cannot answer.
 */
@Serializable
data class RestoredFont(
    val id: String,
    val slot: FontSlot,
    val downloadable: Boolean,
    val size: Long = 0,
)

/**
 * What the data layer asks the font layer about a restored pick.
 *
 * The catalogue and the files it ships live in the rendering layer, which this one cannot see, so the two questions a
 * restore needs answered are filled in where both layers are visible - the same seam, and for the same reason, as
 * [ExtraSettings].
 */
interface FontPresence {
    /** Whether [id] names a family of the app's catalogue: bundled with it, or offered for download. */
    fun known(id: String): Boolean

    /** Whether that family can letter a page on this phone now: a bundled family always can, a downloaded one once its file is. */
    fun here(id: String): Boolean

    /** The bytes that family's download is, or 0 when it has none; kept with the pick so the screen can always say it. */
    fun size(id: String): Long

    /** A build without the font layer: nothing is known, so every catalogue pick is treated as missing. */
    object None : FontPresence {
        override fun known(id: String): Boolean = false
        override fun here(id: String): Boolean = false
        override fun size(id: String): Long = 0
    }
}

/**
 * What the data layer asks the key store to do when a restore moves an entry's address.
 *
 * A Custom AI key is a secret typed for one server, and the backup carries the entries but never the secrets: the key
 * stays on the phone, filed under the entry's id. That is what makes a file able to hand a key to a server that never
 * had it - the file names `c1` at another address, and the key typed for `c1`'s old one is sent there on the next call.
 * The store lives beside this layer and the entry list lives in the settings, so the one action the restore needs is
 * filled in where both are visible, the same seam as [ExtraSettings] and [FontPresence].
 */
interface KeyBinding {
    /**
     * Forgets the stored keys of [ids], so each of those entries asks for its own key again.
     *
     * Nothing is asked of the user for an entry the file did not change: its key is not in [ids] and is left alone.
     */
    suspend fun forget(ids: Collection<String>) {}

    /** A build without the key store: nothing to forget. */
    object None : KeyBinding
}

/** Why a file could not be read as a backup. */
enum class BackupProblem {
    /** Not a Panelglass backup, damaged, or larger than any backup could be. */
    UNREADABLE,
    /** Made by a newer Panelglass, whose format this version does not know. */
    NEWER,
    /**
     * Too large for this version to read back ([AppBackup.MAX_BYTES]), so it is refused instead of written.
     *
     * Its own problem rather than [UNREADABLE], because nothing is wrong with the file: the library in it is simply
     * bigger than the reader's limit, and the user can be told that instead of being told his backup is damaged.
     */
    TOO_LARGE,
}

class BackupException(val problem: BackupProblem) : Exception(problem.name)

/**
 * A backup write the user stopped. Its own type, not an [java.io.IOException], because the caller treats it
 * differently: a failed write is the phone's fault and says so, a stopped one is his own tap and says nothing broke.
 */
class BackupStopped : Exception()

@Singleton
class AppBackup @Inject constructor(
    private val db: PanelglassDb,
    private val settings: SettingsRepository,
    /** The two settings that live in their own preference files; see [ExtraSettings]. */
    private val extra: ExtraSettings = ExtraSettings.None,
    /** The catalogue and its files, which live behind the renderer; see [FontPresence]. */
    private val fonts: FontPresence = FontPresence.None,
    /** The stored Custom AI keys, which a restore may have to forget; see [KeyBinding]. */
    private val keys: KeyBinding = KeyBinding.None,
) {
    /** The clock of [create]; swapped in tests. */
    internal var now: () -> Long = System::currentTimeMillis

    /**
     * Everything a backup holds, as it is now. Refused when the result is larger than this version can read back.
     *
     * The Studio's remembered effects are left out. Their scope is a manga id that only this phone's Studio knows, and
     * the app deletes a finished batch's series ([com.smnexstudio.panelglass.core.data.repo.StudioRepository.deleteManga]),
     * so a key in the file would be memory for a series the app no longer has. Restored on another install it is worse
     * than useless: the id belongs to whatever manga that install numbered the same way, and the effects would be
     * handed to it as its own.
     */
    suspend fun create(
        appVersion: String,
        mihonFolder: String? = null,
        saveFolder: String? = null,
        exportFolder: String? = null,
    ): BackupFile = BackupFile(
        createdAt = now(),
        appVersion = appVersion,
        sites = db.sites().all().sortedBy { it.sortOrder }.map { s ->
            BackupSite(s.name, s.url, s.pinned, s.sortOrder, s.sourceLang?.name, s.targetLang?.name, s.engineId?.name, s.adBlockEnabled, s.hideAdBoxes, s.autoTranslate)
        },
        glossary = db.glossary().all().filterNot { it.seriesKey.isStudioKey() }.map { BackupTerm(it.seriesKey, it.source, it.target, it.pronoun?.name) },
        seriesNotes = db.seriesNotes().all().filterNot { it.seriesKey.isStudioKey() }.map { BackupNotes(it.seriesKey, it.notes) },
        translationNotes = settings.current().translationNotes,
        // The two settings outside the DataStore go in beside the rest, under the file's own keys.
        settings = settings.backupSettings() + extra.read(),
        mihonFolder = mihonFolder,
        saveFolder = saveFolder,
        exportFolder = exportFolder,
    ).also { encoded(it) }

    /** Whether [this] is a scope the Studio files a series' remembered effects under, rather than one a site does. */
    private fun String.isStudioKey() = startsWith(GlossaryEntry.STUDIO_PREFIX)

    /**
     * Writes [backup] to [out] a chunk at a time, so a stop lands between two chunks and never inside one. A stop
     * throws [BackupStopped]: the file being written is then incomplete by definition, so the caller deletes it,
     * which is the same ending a failed write has. Nothing of the user's is touched either way.
     */
    fun write(backup: BackupFile, out: OutputStream, stop: StopSignal = StopSignal()) {
        val bytes = encoded(backup)
        var at = 0
        while (at < bytes.size) {
            if (stop.asked()) throw BackupStopped()
            val n = minOf(CHUNK_BYTES, bytes.size - at)
            out.write(bytes, at, n)
            at += n
        }
        out.flush()
    }

    /**
     * Reads a backup file and checks it (size, format, version, counts) before anything is applied.
     * @throws BackupException when it is not one this version can restore.
     */
    fun read(input: InputStream): BackupFile {
        val bytes = input.readAtMost(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) throw BackupException(BackupProblem.UNREADABLE)
        val file = runCatching { JSON.decodeFromString(BackupFile.serializer(), bytes.toString(Charsets.UTF_8)) }
            .getOrElse { throw BackupException(BackupProblem.UNREADABLE) }
        if (file.format != BackupFile.FORMAT) throw BackupException(BackupProblem.UNREADABLE)
        if (file.version > BackupFile.VERSION) throw BackupException(BackupProblem.NEWER)
        if (file.sites.size > MAX_SITES || file.glossary.size > MAX_TERMS || file.seriesNotes.size > MAX_SERIES) {
            throw BackupException(BackupProblem.UNREADABLE)
        }
        return file
    }

    /** What [backup] holds, shown before it is restored. */
    fun summary(backup: BackupFile) = BackupSummary(
        sites = backup.sites.size,
        terms = backup.glossary.size,
        series = (backup.glossary.map { it.seriesKey } + backup.seriesNotes.map { it.seriesKey }).distinct().size,
        translationNotes = backup.translationNotes != null,
        mihonFolder = backup.mihonFolder,
        saveFolder = backup.saveFolder,
        exportFolder = backup.exportFolder,
    )

    /**
     * Merges [backup] into what is saved, in one transaction; nothing is deleted. A site at an address already saved
     * is updated (it keeps its place in the list), others are added at the end; every address goes through
     * [WebUrl.https] and one that cannot be https is skipped. A term of the same series and source is updated, others
     * added; a series' notes are replaced by the backup's. The translation notes are replaced when the file has them.
     * Every text is cut to the limit the app keeps on save. The Studio's remembered effects are skipped: their key is
     * another install's manga id, which here would name a series the user never wrote them for.
     *
     * [stop] is asked inside the transaction, between its steps: the whole restore is one transaction, so a stop rolls
     * it back and leaves the phone with none of the file's rows, which is what "stopped" has to mean.
     */
    suspend fun restore(backup: BackupFile, stop: StopSignal? = null): BackupSummary {
        // The entries as they are now, before the file's are written: what a key was typed for is only knowable from
        // the entry the phone held a moment ago. The keys themselves are dropped further in, where the restore can no
        // longer be stopped or fail - see the last stop check below.
        val keysBefore = settings.current().customKeys
        var sites = 0
        var terms = 0
        var pending = emptyList<RestoredFont>()
        var refusedSettings = emptyList<String>()
        val series = HashSet<String>()
        db.withTransaction {
            val saved = db.sites().all().associateBy { addressKey(it.url) }.toMutableMap()
            var order = db.sites().nextSortOrder()
            for (b in backup.sites.sortedBy { it.sortOrder }) {
                val url = WebUrl.https(b.url)?.takeIf { it.length <= MAX_URL_CHARS } ?: continue
                val site = Site(
                    name = b.name.trim().take(MAX_NAME_CHARS).ifEmpty { Site.hostOf(url) },
                    url = url,
                    pinned = b.pinned,
                    sourceLang = enumOrNull<Lang>(b.sourceLang),
                    targetLang = enumOrNull<Lang>(b.targetLang),
                    engineId = enumOrNull<EngineId>(b.engineId)?.takeIf { it.offered },
                    adBlockEnabled = b.adBlockEnabled,
                    hideAdBoxes = b.hideAdBoxes,
                    autoTranslate = b.autoTranslate,
                )
                val key = addressKey(url)
                val old = saved[key]
                if (old != null) {
                    db.sites().update(site.copy(id = old.id, sortOrder = old.sortOrder, iconUrl = old.iconUrl))
                } else {
                    val new = site.copy(sortOrder = order++)
                    saved[key] = new.copy(id = db.sites().upsert(new))
                }
                sites++
            }
            // Read inside the transaction, after the file's sites are written: a stop from here takes the whole
            // transaction with it, so nothing half-applied is ever left behind.
            if (stop?.asked() == true) throw BackupStopped()

            val glossary = db.glossary().all().associateBy { it.seriesKey to it.source }.toMutableMap()
            for (t in backup.glossary) {
                if (t.seriesKey.trim().isStudioKey()) continue
                val entry = GlossaryEntry(
                    seriesKey = t.seriesKey.trim().take(MAX_NAME_CHARS), source = t.source, target = t.target,
                    pronoun = enumOrNull<Pronoun>(t.pronoun),
                ).capped()
                if (entry.seriesKey.isEmpty() || entry.source.isEmpty()) continue
                val kept = glossary[entry.seriesKey to entry.source]?.let { entry.copy(id = it.id) } ?: entry
                db.glossary().upsert(kept)
                glossary[entry.seriesKey to entry.source] = kept
                series += entry.seriesKey
                terms++
            }
            if (stop?.asked() == true) throw BackupStopped()

            for (n in backup.seriesNotes) {
                if (n.seriesKey.trim().isStudioKey()) continue
                val key = n.seriesKey.trim().take(MAX_NAME_CHARS)
                val text = n.notes.trim().take(TranslationNotes.MAX_CHARS)
                if (key.isEmpty() || text.isEmpty()) continue
                db.seriesNotes().put(SeriesNotes(key, text))
                series += key
            }
            // The last chance to stop before the preferences write, which the transaction cannot roll back.
            if (stop?.asked() == true) throw BackupStopped()
            // In the transaction, and last: a restore leaves the app with the file's notes and its rows, or with
            // neither. The preferences write cannot be rolled back, so it goes as late as possible - a failure before
            // it takes the whole transaction with it, and a failure after it has nothing left to undo.
            // The keys a moved entry must not inherit go here: inside the transaction, after every way this restore can
            // still be stopped, and only once the file's entry list is one the write will take - a list too long for its
            // setting is refused, and dropping keys for addresses that are never written would cost them for nothing.
            // The key store is a different file from the settings, so the two cannot be one transaction; of the two
            // orders only this one is safe, and this is the latest it can be made: a crash between them leaves an entry
            // asking for a key it has to enter again, never a new address holding the key typed for the old one.
            if (settings.acceptsCustomKeys(backup.settings)) {
                keys.forget(keysToForget(keysBefore, settings.customKeysIn(backup.settings).orEmpty()))
            }
            backup.translationNotes?.let { settings.setTranslationNotes(it) }
            // The settings, last for the same reason the notes are: a preferences write cannot be rolled back, so it
            // goes where a failure before it takes the whole transaction with it. A version 1 file has none, which
            // leaves every setting exactly as it was.
            refusedSettings = settings.restoreSettings(backup.settings)
            // A backup carries no font files, so a pick naming a family this phone does not have cannot letter a page.
            // Those are cleared here, inside the transaction and after the file's settings are written, and each one is
            // answered back so the screen can offer it again rather than leaving the page drawing in another font for
            // no stated reason.
            pending = clearFontsThisPhoneCannotUse()
        }
        // The two that live outside the DataStore, after the transaction for the same reason the notes and the settings
        // are: they cannot be rolled back, so they go where a failure before them leaves nothing written.
        // The hosts the reader may move to by itself are a permission this phone granted, like the folder grants the
        // file only names: a restore writes the file's language and leaves that list as it is. It is answered back with
        // the settings the file could not use, so the screen says the list stayed this phone's.
        extra.write(backup.settings - ExtraSettings.ALLOWED_HOSTS)
        // The list of picks the restore could not use, after the transaction like the settings above: it describes what
        // was just written and cannot be rolled back with it. A restore with nothing missing writes an empty one, so a
        // second file replaces the first one's list instead of adding to it.
        settings.setPendingFonts(pending)

        // The folders are named back, not restored: their grants are this phone's, and the screen says which to pick.
        return BackupSummary(
            sites, terms, series.size, backup.translationNotes != null,
            mihonFolder = backup.mihonFolder, saveFolder = backup.saveFolder,
            exportFolder = backup.exportFolder, fontsMissing = pending.size, pendingFonts = pending,
            // The hosts the file named are left as this phone had them, and the screen says so beside the settings the
            // file could not use.
            settingsRefused = if (ExtraSettings.ALLOWED_HOSTS in backup.settings) refusedSettings + ExtraSettings.ALLOWED_HOSTS else refusedSettings,
        )
    }

    /**
     * Clears every font choice this phone cannot draw, and answers what was cleared so the screen can offer it back.
     *
     * Called inside the restore's transaction, after the picks have just been written from the file: a pick that cannot
     * draw is worse than no pick at all, which is Auto - the font the app ships for that kind of text. What is cleared is
     * also reported, so the choice is his to see and to take back instead of a silent fallback.
     *
     * Each pick is judged on its own, because two of them can name one family and each has its own answer:
     * - `cat:` a family of the app's catalogue. Kept when its file is on this phone (a bundled family always is), else
     *   cleared and offered for download. A `cat:` id no catalogue knows is cleared and not offered: there is nothing
     *   to fetch.
     * - `user:` a font he added. Kept when this install has it, else cleared and reported as not downloadable, because
     *   the file lives on the phone that made the backup.
     * - `sys:` one of the phone's own faces: always here.
     * - anything else (an id from a version that wrote `bundled:`, which the catalogue still resolves): kept while the
     *   renderer can draw it, else cleared with nothing to offer, because there is no family to fetch by that id.
     */
    private suspend fun clearFontsThisPhoneCannotUse(): List<RestoredFont> {
        val s = settings.current()
        val local = db.userFonts().all().mapTo(HashSet()) { it.id }
        val pending = mutableListOf<RestoredFont>()
        fun unusable(id: String?, slot: FontSlot): Boolean {
            if (id.isNullOrEmpty() || id.startsWith(FontId.SYSTEM)) return false
            if (id.startsWith(FontId.CATALOGUE)) {
                if (fonts.known(id) && fonts.here(id)) return false
                if (fonts.known(id)) pending += RestoredFont(id, slot, downloadable = true, size = fonts.size(id))
                return true
            }
            if (id.startsWith(FontId.USER)) {
                if (id in local) return false
                pending += RestoredFont(id, slot, downloadable = false)
                return true
            }
            return !fonts.here(id)
        }
        if (unusable(s.readerFontId, FontSlot.READER)) settings.setReaderFont(null)
        for (slot in listOf(FontSlot.DIALOGUE, FontSlot.CAPTION, FontSlot.SFX)) {
            val id = when (slot) {
                FontSlot.DIALOGUE -> s.fontDialogue
                FontSlot.CAPTION -> s.fontCaption
                else -> s.fontSfx
            }
            if (unusable(id, slot)) settings.setFontFor(slot.role!!, null)
        }
        return pending
    }

    /**
     * The file's bytes, or [BackupProblem.TOO_LARGE] when this version would refuse to read them back.
     *
     * A backup is only a backup if it can be restored, and [read] refuses anything past [MAX_BYTES]; writing a larger
     * one reports a save that fails at the one moment it is needed. So the same limit is applied on the way out, in
     * [create] before anything is called saved and in [write] before a byte is written.
     */
    private fun encoded(backup: BackupFile): ByteArray {
        val bytes = JSON.encodeToString(BackupFile.serializer(), backup).toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) throw BackupException(BackupProblem.TOO_LARGE)
        return bytes
    }

    companion object {
        /** A backup of thousands of sites and terms is well under this; anything larger is not one. */
        const val MAX_BYTES = 4 * 1024 * 1024
        const val MAX_SITES = 2_000
        const val MAX_TERMS = 50_000
        const val MAX_SERIES = 10_000
        const val MAX_NAME_CHARS = 200
        /** How much is written between two looks at the stop: small enough that a stop is felt, large enough to matter. */
        const val CHUNK_BYTES = 64 * 1024
        const val MAX_URL_CHARS = 2_048

        /** The file's name as the save dialog offers it, with the day it was made. */
        fun fileName(date: LocalDate): String = "panelglass-backup-$date.json"

        /**
         * The entries whose stored key must not survive a restore.
         *
         * One the file moved: the same id at another address, so the key typed for the old server would be sent to the
         * new one on the next call, by an app that had no reason to doubt it. One the file dropped: the entry is gone
         * and a secret with nothing left to use it is a secret kept for nothing. An entry the file left exactly as it
         * was is in neither, which is what keeps a restore from asking for keys that were never in question.
         *
         * The address is compared the way [addressKey] compares a site's: a trailing slash or the case of the scheme
         * and host is not a different server.
         */
        internal fun keysToForget(before: List<CustomAiEntry>, after: List<CustomAiEntry>): Set<String> {
            val was = before.associateBy { it.id }
            val now = after.associateBy { it.id }
            val forget = LinkedHashSet<String>()
            for ((id, entry) in now) {
                val old = was[id] ?: continue
                if (addressKey(old.baseUrl) != addressKey(entry.baseUrl)) forget += id
            }
            for (id in was.keys) if (id !in now) forget += id
            return forget
        }

        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

        /** One address of a site: the case of scheme and host and a trailing slash do not matter. */
        internal fun addressKey(url: String): String {
            val scheme = url.substringBefore("://", "")
            val rest = url.substringAfter("://", url)
            val host = rest.substringBefore('/')
            return scheme.lowercase() + "://" + host.lowercase() + rest.substring(host.length).trimEnd('/')
        }

        private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? =
            name?.let { n -> enumValues<T>().firstOrNull { it.name == n } }

        /** Reads at most [limit] bytes (`readNBytes` needs API 33). */
        private fun InputStream.readAtMost(limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (out.size() < limit) {
                val n = read(buf, 0, minOf(buf.size, limit - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}
