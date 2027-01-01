package com.smnexstudio.panelglass.feature.studio.export

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.feature.studio.batch.BatchHold
import com.smnexstudio.panelglass.feature.studio.StorageSpace
import com.smnexstudio.panelglass.feature.studio.source.ComicInfoXml
import com.smnexstudio.panelglass.feature.studio.source.SaveDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** How a chapter is written: a folder of pages, or one archive (CBZ for comic readers, ZIP for anything else). */
enum class ExportFormat(val extension: String, val mime: String) {
    IMAGES("", ""),
    CBZ("cbz", "application/vnd.comicbook+zip"),
    ZIP("zip", "application/zip"),
}

/** How each page is written: lossless PNG, or a JPEG at quality 90 (a third of the size, or less). */
enum class PageQuality(val extension: String, val mime: String) {
    PNG("png", "image/png"),
    JPEG("jpg", "image/jpeg"),
}

/**
 * What each page shows: the translation lettered in (the editor's Final), or the clean page alone (its Clean layer: the
 * bubbles' text and replaced sound effects erased, nothing lettered), for someone who letters it elsewhere.
 */
enum class ExportContent { TRANSLATED, CLEAN }

/** One file or folder an export wrote: the chapter's archive or its folder of pages (`name/`), with its size. */
data class ExportedFile(val chapterId: Long, val name: String, val pages: Int, val bytes: Long)

/**
 * What an export of chosen chapters will do, for the confirm step: the destination's name ([folder]), the manga's
 * folder in it and the files it will hold, the page count, the size estimate, the free space (null when unknown),
 * which of the files are there already and how many pages are not reviewed yet.
 */
data class ExportPlan(
    val folder: String,
    val mangaFolder: String,
    val files: List<String>,
    val pages: Int,
    val bytes: Long,
    val freeBytes: Long?,
    val existing: List<String>,
    val unreviewed: Int,
)

enum class ExportPhase { RUNNING, DONE, FAILED, CANCELLED, BLOCKED }

/**
 * A chapter folder this export would write into that already holds page files the app cannot show it wrote.
 *
 * There is no mark in a ComicInfo.xml that says the app made it, and a folder downloaded from Mihon or made by another
 * tool has one too, so the folder's contents cannot prove anything. What proves it is the app's own record: every export
 * writes a manifest beside the pages naming the files it wrote, and only names in that manifest are the app's. A page
 * file that is not in it, and a folder with no manifest or one that cannot be read, are the user's until he says
 * otherwise: the export stops, lists them, and waits.
 */
data class ForeignFiles(val folder: String, val files: List<String>)

/** The two answers that continue a blocked export; the third, choosing another destination, is the screen's own. */
enum class ForeignChoice {
    /** Write into a new folder beside the files, which are left untouched. The default, because it loses nothing. */
    SUBFOLDER,

    /** Write over them: the folder becomes this export's, and page files it does not write are deleted. */
    REPLACE,
}

/** Why an export stopped. */
enum class ExportError {
    /** The folder's permission is gone (revoked, an SD card removed): pick it again. */
    FOLDER_GONE,
    /** A file could not be written (the provider refused). */
    WRITE_FAILED,
    /** A page's own file could not be read. */
    PAGE_UNREADABLE,
    /** Not enough free space: [ExportRun.needBytes] / [ExportRun.freeBytes] when known before writing. */
    NO_SPACE,
    /**
     * A batch is working through one of the chapters: it translates, writes and then drops that chapter's working copy
     * as it goes, so an export reading the same chapter at the same time fails part-way on a page it cannot read and
     * leaves a half-written chapter in the destination to answer about afterwards. The chapters written before this
     * one are in the destination and stay there: the export stops before the chapter it would have touched next.
     */
    BATCH_RUNNING,
    /** The phone ran out of memory drawing the page: the same wall on a small phone that a full disk is on a full one. */
    OUT_OF_MEMORY,
    /**
     * A join in one of the chapters still has no line: the run could not carry it and nobody has retried or ignored it.
     * Exporting writes the page with that balloon as the scan left it, and the missing line then has no answer left to
     * give - the chapter's own card is where both answers are.
     */
    UNITS_UNFINISHED,
}

/**
 * Where an export is. [chapter] is the index in [chapterIds] being written, [page] / [pages] its pages, [written] the
 * pages written so far over every chapter; [where] is what was written (`Panelglass/Manga/Ch 012 - Title`, or the
 * manga's folder for several chapters) for the screen to name.
 */
data class ExportRun(
    val mangaId: Long,
    val chapterIds: List<Long>,
    val phase: ExportPhase,
    val format: ExportFormat = ExportFormat.IMAGES,
    val quality: PageQuality = PageQuality.PNG,
    val content: ExportContent = ExportContent.TRANSLATED,
    val chapter: Int = 0,
    val page: Int = 0,
    val pages: Int = 0,
    val written: Int = 0,
    val where: String = "",
    val error: ExportError? = null,
    val needBytes: Long = 0,
    val freeBytes: Long = 0,
    /** Pages over every chapter. */
    val total: Int = 0,
    val startedAt: Long = 0,
    val finishedAt: Long = 0,
    /** What was written, chapter by chapter, as each one finishes. */
    val files: List<ExportedFile> = emptyList(),
    /** Set only with [ExportPhase.BLOCKED]: the folders that hold files the app did not write. */
    val foreign: List<ForeignFiles> = emptyList(),
) {
    val active: Boolean get() = phase == ExportPhase.RUNNING
    val bytes: Long get() = files.sumOf { it.bytes }

    /** About how long is left, from the pace so far; null until a page is written. */
    fun remainingMs(now: Long): Long? =
        if (written == 0 || total == 0) null else (now - startedAt) * (total - written) / written
}

/**
 * Exports chapters (docs/STUDIO_PLAN.md › Export), by default into `Download/Panelglass`, or into a folder the user
 * picked for the manga: `<Manga>/<Ch 012 - Title>/001.png… + ComicInfo.xml`, or `<Manga>/<Ch 012 - Title>.cbz` (or
 * `.zip`) holding the same files. One page is rendered at a time. A file of the same name is replaced, and page files
 * an earlier export left beyond the chapter's last page are deleted. The export is refused before it writes anything
 * when the destination's free space cannot hold it. Only one export runs at a time; it outlives the screen.
 */
@Singleton
class StudioExporter @Inject constructor(
    private val repo: StudioRepository,
    private val targets: ExportTargets,
    private val composer: PageComposer,
    private val settings: SettingsRepository,
    private val destination: SaveDestination,
    /** The live queue's own answer, when this process has run a batch; the record otherwise. */
    private val hold: BatchHold = BatchHold(),
) {
    /** The clock, swapped in tests. */
    internal var now: () -> Long = System::currentTimeMillis

    /** Where a test can stand between start()'s check and its claim. Nothing in the app sets it. */
    internal var beforeClaim: (() -> Unit)? = null

    /** Holds the check, the join and the claim together, so two presses cannot both find the field empty. */
    private val starting = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _run = MutableStateFlow<ExportRun?>(null)
    val run: StateFlow<ExportRun?> = _run.asStateFlow()

    companion object {
        /**
         * A manga's own choice of `Download/Panelglass`, kept in `Manga.exportTreeUri` like a picked folder, so it
         * stays on Downloads when Settings › Studio names another default (null there means "follow the default").
         * Not a URI: no tree is ever opened for it.
         */
        const val DOWNLOADS = "downloads"
    }

    /** Where [mangaId] exports: its own folder, else the default folder (Settings › Studio); null is Downloads. */
    suspend fun folderFor(mangaId: Long): String? = when (val own = ownFolder(mangaId)) {
        null -> defaultFolder()
        DOWNLOADS -> null
        else -> own
    }

    /** What this manga chose for itself: a picked folder, [DOWNLOADS], or null when it follows the default. */
    suspend fun ownFolder(mangaId: Long): String? = repo.getManga(mangaId)?.exportTreeUri

    /** The default folder for every manga without its own (Settings › Studio); null is Downloads. */
    suspend fun defaultFolder(): String? = settings.current().studioExportFolder

    fun folderLabel(uri: String?): String? = targets.label(uri)

    /**
     * Exports [mangaId] to [uri] from now on: a picked folder, [DOWNLOADS] (Downloads whatever the default), or null
     * (back to the default folder). False when a picked folder cannot be kept.
     */
    suspend fun choose(mangaId: Long, uri: String?): Boolean {
        if (uri != null && uri != DOWNLOADS && !targets.adopt(uri)) return false
        repo.getManga(mangaId)?.let { repo.updateManga(it.copy(exportTreeUri = uri)) }
        return true
    }

    suspend fun format(): ExportFormat =
        settings.studioExportFormat()?.let { n -> ExportFormat.entries.firstOrNull { it.name == n } } ?: ExportFormat.IMAGES

    suspend fun setFormat(f: ExportFormat) = settings.setStudioExportFormat(f.name)

    suspend fun quality(): PageQuality =
        settings.studioExportQuality()?.let { n -> PageQuality.entries.firstOrNull { it.name == n } } ?: PageQuality.PNG

    suspend fun setQuality(q: PageQuality) = settings.setStudioExportQuality(q.name)

    suspend fun content(): ExportContent =
        settings.studioExportContent()?.let { n -> ExportContent.entries.firstOrNull { it.name == n } } ?: ExportContent.TRANSLATED

    suspend fun setContent(c: ExportContent) = settings.setStudioExportContent(c.name)

    /** About how many bytes [pages] come to in [quality]. */
    fun estimate(pages: List<StudioPage>, quality: PageQuality): Long = pages.sumOf { composer.estimateBytes(it, quality) }

    /** Ways to open the manga's export folder in a files app. */
    suspend fun openIntents(mangaId: Long, uri: String?): List<android.content.Intent> {
        val manga = repo.getManga(mangaId) ?: return emptyList()
        return targets.openIntents(uri, ExportNames.mangaFolder(manga))
    }

    /** What exporting [chapterIds] to [uri] in [format] would write; null when the manga is gone. */
    suspend fun plan(
        mangaId: Long, chapterIds: List<Long>, uri: String?, format: ExportFormat, quality: PageQuality,
        content: ExportContent = ExportContent.TRANSLATED,
    ): ExportPlan? = withContext(Dispatchers.IO) {
        val manga = repo.getManga(mangaId) ?: return@withContext null
        val order = repo.chapterList(mangaId)
        val chapters = chapterIds.mapNotNull { id -> order.firstOrNull { it.id == id } }
        val pagesOf = chapters.associate { it.id to repo.pageList(it.id) }
        val names = chapters.map { c -> fileName(c, order.indexOf(c) + 1, format, content) }
        val there = existingIds(mangaId, chapterIds, uri, format, content).toSet()
        ExportPlan(
            folder = targets.label(uri).orEmpty(),
            mangaFolder = ExportNames.mangaFolder(manga),
            files = names,
            pages = pagesOf.values.sumOf { it.size },
            bytes = pagesOf.values.sumOf { list -> list.sumOf { composer.estimateBytes(it, quality) } },
            freeBytes = targets.freeBytes(uri),
            existing = chapters.indices.filter { chapters[it].id in there }.map { names[it] },
            unreviewed = pagesOf.values.sumOf { list -> list.count { !it.reviewed } },
        )
    }

    /**
     * What the app wrote in a folder, from the manifest it leaves there; null when there is none or it cannot be read.
     *
     * Null is not "empty": it means the app cannot say what it wrote, and nothing in that folder may be deleted on a
     * guess. Read without a JSON library on purpose - the file holds a list of names, and a parser that cannot be fooled
     * into a half-read list is worth more here than one that can.
     */
    private fun manifest(target: ExportTarget, dir: String): List<String>? {
        val text = target.read(dir, ExportNames.MANIFEST)?.toString(Charsets.UTF_8) ?: return null
        if (!text.contains("\"panelglass-export\"")) return null
        val body = Regex("\"files\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1) ?: return null
        return Regex("\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.toList()
    }

    /** The manifest written after a chapter's pages: the names this export put in the folder, and when. */
    private fun manifestText(files: List<String>): String =
        "{\"format\":\"panelglass-export\",\"version\":1,\"at\":" + now() + ",\"files\":[" +
            files.joinToString(",") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" } + "]}"

    /**
     * The chapter folders this export would write into that hold page files the app cannot show it wrote.
     *
     * Only folders that already exist are looked at, and nothing is created to look: an export that stops here leaves
     * the destination exactly as it found it. The manifest is the whole answer: a page file it names is the app's, and
     * one it does not name - or a folder with no manifest, or one that cannot be read - is the user's.
     */
    private fun foreignFiles(
        target: ExportTarget, mangaDir: String, chapters: List<Chapter>, order: List<Chapter>, clean: Boolean,
    ): List<ForeignFiles> = chapters.mapNotNull { c ->
        val name = ExportNames.chapterFolder(c, order.indexOf(c) + 1, clean)
        val dir = target.find(mangaDir, name)?.takeIf { it.isDir } ?: return@mapNotNull null
        val pages = target.list(dir.id).filter { !it.isDir && ExportNames.isPageFile(it.name) }.map { it.name }.sorted()
        if (pages.isEmpty()) return@mapNotNull null
        val written = manifest(target, dir.id) ?: return@mapNotNull ForeignFiles(name, pages)
        val notOurs = pages.filter { it !in written }
        if (notOurs.isEmpty()) null else ForeignFiles(name, notOurs)
    }

    /** The first folder name beside [name] that is not taken: `Ch 012 - Title (2)`, `(3)`, … */
    private fun freeFolderName(target: ExportTarget, mangaDir: String, name: String): String {
        for (n in 2..99) {
            val suffix = " ($n)"
            val candidate = ExportNames.cut(name, ExportNames.MAX_NAME - suffix.length).trimEnd('.', ' ') + suffix
            if (target.find(mangaDir, candidate) == null) return candidate
        }
        return ExportNames.cut(name, ExportNames.MAX_NAME - 9).trimEnd('.', ' ') + " (export)"
    }

    /** The chapter's archive, or its folder (with a trailing `/`). */
    private fun fileName(c: Chapter, pos: Int, format: ExportFormat, content: ExportContent): String {
        val clean = content == ExportContent.CLEAN
        return if (format == ExportFormat.IMAGES) ExportNames.chapterFolder(c, pos, clean) + "/" else ExportNames.archiveFile(c, pos, format, clean)
    }

    /** How many of [chapterIds] were exported to [uri] in [format] already (an overwrite to confirm first). */
    suspend fun existing(
        mangaId: Long, chapterIds: List<Long>, uri: String?, format: ExportFormat, content: ExportContent = ExportContent.TRANSLATED,
    ): Int = existingIds(mangaId, chapterIds, uri, format, content).size

    private suspend fun existingIds(
        mangaId: Long, chapterIds: List<Long>, uri: String?, format: ExportFormat, content: ExportContent,
    ): List<Long> = withContext(Dispatchers.IO) {
        val clean = content == ExportContent.CLEAN
        val target = targets.open(uri) ?: return@withContext emptyList()
        val manga = repo.getManga(mangaId) ?: return@withContext emptyList()
        // The folder walk below is the destination's own listing: one binder call per chapter folder, and one per page
        // folder under it when the export writes images. A walk that fails is not an empty folder: swallowing it here
        // made the confirm step promise "nothing will be replaced" about a folder it could not read, and the export then
        // wrote over the files it had said it would not touch. It throws, and the plan says the folder could not be read.
        val dir = target.find(target.root, ExportNames.mangaFolder(manga))?.takeIf { it.isDir }
            ?: return@withContext emptyList()
        val order = repo.chapterList(mangaId)
        val inDir = target.list(dir.id)
        chapterIds.filter { id ->
            val c = order.firstOrNull { it.id == id } ?: return@filter false
            val pos = order.indexOf(c) + 1
            if (format == ExportFormat.IMAGES) {
                val sub = inDir.firstOrNull { it.isDir && it.name == ExportNames.chapterFolder(c, pos, clean) }
                sub != null && target.list(sub.id).isNotEmpty()
            } else inDir.any { !it.isDir && it.name == ExportNames.archiveFile(c, pos, format, clean) }
        }
    }

    /**
     * Starts the export, or says why it will not start.
     *
     * A chapter a batch is going through is refused rather than exported: the batch saves it and then drops its working
     * copy, so an export reading it at the same time ends on a page it cannot read, after it has already written part of
     * the chapter into the destination. Refusing costs him one answer; a failed export costs him a half-written folder
     * to find and clear.
     */
    suspend fun start(
        mangaId: Long, chapterIds: List<Long>, uri: String?, format: ExportFormat, quality: PageQuality,
        content: ExportContent = ExportContent.TRANSLATED, foreign: ForeignChoice? = null,
    ) {
        if (chapterIds.isEmpty()) return
        // The check, the join and the claim are one step. Two presses used to read the same empty field and both
        // start, so two exports ran over the same chapters with their part files under the same names. The lock is
        // held only for those three steps: the export itself runs in its own job and never takes it.
        starting.withLock {
            if (job?.isActive == true) return
            beforeClaim?.invoke()
            // A cancelled job that is still unwinding is not active and is still writing: it has pages of its own to finish
            // and part files under the names this export is about to use. Joining it first is what keeps two writers off
            // the same chapter.
            job?.cancelAndJoin()
            if (inABatch(chapterIds)) {
                _run.value = ExportRun(
                    mangaId, chapterIds, ExportPhase.FAILED, format, quality, content,
                    error = ExportError.BATCH_RUNNING, startedAt = now(), finishedAt = now(),
                )
                return
            }
            // A chapter whose joins did not all carry a line is not finished, whatever its pages say: exporting it
            // writes a page with the scan's own balloon still empty, and the line that should have filled it is gone
            // with the run. Refused before a file is written, and the chapter's card is where both answers are.
            if (chapterIds.any { repo.unfinishedSeams(it) > 0 }) {
                _run.value = ExportRun(
                    mangaId, chapterIds, ExportPhase.FAILED, format, quality, content,
                    error = ExportError.UNITS_UNFINISHED, startedAt = now(), finishedAt = now(),
                )
                return
            }
            _run.value = ExportRun(mangaId, chapterIds, ExportPhase.RUNNING, format, quality, content, startedAt = now())
            job = scope.launch { export(mangaId, chapterIds, uri, format, quality, content, foreign) }
        }
    }

    /**
     * Whether a batch that is still going holds any of [chapterIds].
     *
     * Read from the batch's own record rather than from a runner: the record is what a killed process comes back to, so
     * a batch the system stopped is answered for the same way as one that is running. A chapter the batch has already
     * finished is not counted: nothing of the batch writes it any more, and a batch that finished with no save folder
     * keeps it whole.
     */
    private suspend fun inABatch(chapterIds: List<Long>): Boolean = chapterIds.any { it in heldChapters() }

    /**
     * Every chapter a batch that is still going holds, by the rule [inABatch] uses.
     *
     * The export list marks these and refuses to tick them, and Start asks [inABatch] about the chapters it was handed:
     * one rule for both, so a row that looked free and a start that refused cannot disagree about what "in flight"
     * means. The list can still be out of date by the time Start is pressed - a batch can begin while the screen is
     * open - which is why the guard at Start stays.
     */
    suspend fun heldChapters(): Set<Long> {
        // The live queue answers first: the record is written after the batch has taken the room, so between those two
        // moments it says the chapter is free and an export starts under the batch that holds it. With no batch seen in
        // this process there is nothing live to ask, and the record is the right answer - it is what a killed process
        // comes back to.
        hold.held()?.let { return it }
        val queue = settings.studioBatch()?.takeIf { it.active } ?: return emptySet()
        return queue.items.filter { it.status != BatchStatus.DONE }.map { it.chapterId }.toSet()
    }

    fun cancel() {
        job?.cancel()
        _run.value?.let { if (it.active) _run.value = it.copy(phase = ExportPhase.CANCELLED, finishedAt = now()) }
    }

    /** Forgets a finished export's status (its message was read). */
    fun dismiss() {
        if (_run.value?.active != true) _run.value = null
    }

    private class PageUnreadable : IOException()

    /**
     * The manga folder's own files, beside its chapters: `ComicInfo.xml` with the series' details (status included) and
     * `cover.jpg`, the Studio's cover or, when none was set, the first page of the manga's first chapter as the export
     * shows it. Readers of local folders (Mihon, Kavita, Komga) take the series from these.
     *
     * Written only where the app can show the folder is its own to write in. Its ComicInfo.xml carries the app's marker,
     * so that one file answers for the folder the way the chapter manifest answers for a chapter: a folder whose
     * ComicInfo.xml the app did not write keeps it, and keeps its cover with it. A first page that can't be drawn leaves
     * the folder without a cover rather than failing the export. A cover the app wrote carries a marker of its own, so a
     * picture the user put there is never the one an export replaces.
     */
    private suspend fun writeSeriesFiles(
        target: ExportTarget, mangaDir: String, manga: Manga, firstPages: List<StudioPage>, content: ExportContent,
        madeTheFolder: Boolean,
    ) {
        // Into a folder that was already there, nothing but the chapters: a cover and a marker belong to the making of
        // the folder, and a folder this export did not make is not its to add to.
        if (!madeTheFolder) return
        val existingInfo = target.read(mangaDir, ExportNames.COMIC_INFO)?.toString(Charsets.UTF_8)
        val ours = existingInfo != null && ComicInfoXml.isMarked(existingInfo)
        if (existingInfo == null || ours) {
            val info = seriesInfoBytes(manga, content)
            target.write(mangaDir, ExportNames.COMIC_INFO, "text/xml") { it.write(info) }
        }
        val hasCover = target.list(mangaDir).any { !it.isDir && it.name.equals(ExportNames.COVER, ignoreCase = true) }
        // A cover the app put there goes when the user picks another one; a cover it never wrote is left alone. The
        // marker beside it is what tells the two apart. The folder's ComicInfo.xml answers for the folder and not for a
        // picture somebody dropped into it, and an export that read it as an answer for the cover replaced a cover the
        // user chose himself every time it ran.
        val coverOurs = target.find(mangaDir, ExportNames.COVER_MARK) != null
        if (!hasCover || coverOurs) {
            val bytes = coverBytes(manga, firstPages, content) ?: return
            target.write(mangaDir, ExportNames.COVER, PageQuality.JPEG.mime) { it.write(bytes) }
            // Left beside the picture it wrote, so the next export knows this cover is its own to replace.
            target.write(mangaDir, ExportNames.COVER_MARK, "text/plain") { it.write(ByteArray(0)) }
        }
    }

    /**
     * The cover's bytes: the one chosen in Studio, or the first page drawn as the export shows it; null when neither.
     *
     * Drawn into memory first, so a page that fails leaves no half-written cover behind.
     */
    private suspend fun coverBytes(manga: Manga, firstPages: List<StudioPage>, content: ExportContent): ByteArray? {
        val set = repo.files.cover(manga.id)
        if (set.isFile && set.length() > 0) return set.readBytes()
        val first = firstPages.firstOrNull() ?: return null
        val buf = java.io.ByteArrayOutputStream()
        if (!composer.write(first, manga.tgtLang, buf, PageQuality.JPEG, content)) return null
        return buf.toByteArray()
    }

    /**
     * The series' `ComicInfo.xml` for an export: the file the save folder holds, copied rather than rebuilt, with its
     * one wrong field corrected - `LanguageISO`, which has to say what the exported pages are, not what the source was.
     *
     * A series with no such file gets only what is actually known, its name and the language. A writer, a year or a
     * genre written here would be the app's guess standing where a fact belongs.
     */
    private suspend fun seriesInfoBytes(manga: Manga, content: ExportContent): ByteArray {
        val now = settings.current()
        val iso = if (content == ExportContent.CLEAN) manga.srcLang.code else manga.tgtLang.code
        val save = (destination.ready(now.studioSaveTreeUri, now.studioSaveFormat) as? SaveDestination.Ready.Ok)?.save
        val source = runCatching { save?.seriesInfo(manga.title) }.getOrNull()
        val xml = ComicInfoXml.withMarker(source?.let { ComicInfoXml.withLanguage(it, iso) } ?: ComicInfoXml.minimal(manga.title, iso))
        return xml.toByteArray(Charsets.UTF_8)
    }

    /** The export itself; tests call it directly. */
    internal suspend fun export(
        mangaId: Long, chapterIds: List<Long>, uri: String?, format: ExportFormat, quality: PageQuality = PageQuality.PNG,
        content: ExportContent = ExportContent.TRANSLATED, foreign: ForeignChoice? = null,
    ) {
        val clean = content == ExportContent.CLEAN
        var state = ExportRun(mangaId, chapterIds, ExportPhase.RUNNING, format, quality, content, startedAt = now())
        fun set(s: ExportRun) {
            state = if (s.phase != ExportPhase.RUNNING && s.finishedAt == 0L) s.copy(finishedAt = now()) else s
            _run.value = state
        }
        set(state)
        val target = targets.open(uri) ?: return set(state.copy(phase = ExportPhase.FAILED, error = ExportError.FOLDER_GONE))
        val label = targets.label(uri).orEmpty()
        try {
            val manga = repo.getManga(mangaId) ?: return set(state.copy(phase = ExportPhase.DONE))
            val order = repo.chapterList(mangaId)
            val chapters = chapterIds.mapNotNull { id -> order.firstOrNull { it.id == id } }
            val pagesOf = chapters.associate { it.id to repo.pageList(it.id) }

            // Refused before anything is written when it cannot fit (archives hold the same bytes as the pages).
            set(state.copy(total = pagesOf.values.sumOf { it.size }))
            val need = pagesOf.values.sumOf { list -> list.sumOf { composer.estimateBytes(it, quality) } }
            val free = targets.freeBytes(uri)
            if (!StorageSpace.enough(need, free)) {
                return set(state.copy(phase = ExportPhase.FAILED, error = ExportError.NO_SPACE, needBytes = need, freeBytes = free ?: 0))
            }

            val mangaName = ExportNames.mangaFolder(manga)
            // Nothing is written before the folders are known to be the app's to write in: a page-shaped file the app
            // cannot show it wrote stops the export here, with the destination untouched, until the user answers.
            val existingManga = target.find(target.root, mangaName)?.takeIf { it.isDir }
            val blocked = if (format != ExportFormat.IMAGES || existingManga == null) emptyList()
            else foreignFiles(target, existingManga.id, chapters, order, clean)
            if (blocked.isNotEmpty() && foreign == null) {
                return set(state.copy(phase = ExportPhase.BLOCKED, foreign = blocked, total = pagesOf.values.sumOf { it.size }))
            }
            val mangaDir = target.folder(target.root, mangaName)
            // A folder this export made is hidden from the gallery as it is made, before the first thing lands in it.
            // A folder that was already there is not: into one of those this export writes the chapters and nothing
            // else - no cover, no marker - so the two always travel with the creation of the folder.
            val madeTheFolder = existingManga == null
            if (madeTheFolder) {
                runCatching { target.write(mangaDir, ExportNames.NO_MEDIA, "application/octet-stream") { } }
                    .onFailure { android.util.Log.i("PanelglassExport", "no .nomedia in $mangaDir: ${it.message}") }
            }
            for ((ci, chapter) in chapters.withIndex()) {
                // Asked again per chapter, not only at the start: a batch can begin while this export is running, and
                // the one-way guard let both write the same chapter at once. This stops before the chapter it would
                // have touched next, leaving what is already written where it is.
                if (chapter.id in heldChapters()) {
                    return set(state.copy(phase = ExportPhase.FAILED, error = ExportError.BATCH_RUNNING))
                }
                val pages = pagesOf.getValue(chapter.id)
                val pos = order.indexOf(chapter) + 1
                val tgt = chapter.language ?: manga.tgtLang
                // The pages he accepted as they are carry the mark on the exported image, exactly as a saved chapter
                // does: the export and the save are the same picture, and a mark in one and not the other would make
                // the same chapter read two ways depending on where he looks at it.
                val accepted = settings.studioIgnoredPages().of(chapter.id)
                val info = ExportNames.comicInfo(manga, chapter, pages.size, clean).toXml().toByteArray(Charsets.UTF_8)
                if (format == ExportFormat.IMAGES) {
                    val named = ExportNames.chapterFolder(chapter, pos, clean)
                    val holdsForeign = blocked.any { it.folder == named }
                    // The answer to a blocked folder: beside the files or over them. Beside is a new folder, so nothing
                    // of the user's is touched and there is nothing stale inside it to clean.
                    val name = if (holdsForeign && foreign == ForeignChoice.SUBFOLDER) freeFolderName(target, mangaDir, named) else named
                    set(state.copy(chapter = ci, page = 0, pages = pages.size, where = "$label/$mangaName/$name"))
                    val dir = target.folder(mangaDir, name)
                    // What a write killed part-way left beside the pages: a part is never a page, and this export is
                    // about to write the same names again, so nothing else would ever clear it.
                    target.list(dir)
                        .filter { !it.isDir && it.name.endsWith(ExportNames.PART) && ExportNames.isPageFile(it.name.removeSuffix(ExportNames.PART)) }
                        .forEach(target::delete)
                    // A list, not a set: the manifest lists the pages in the order they were written.
                    val files = pages.indices.map { ExportNames.pageFile(it, pages.size, quality.extension) }
                    // Only what the manifest names is the app's: a replace is the user handing the folder over, and is
                    // the one case where a page file the app never wrote may go.
                    val ours = manifest(target, dir).orEmpty().toSet()
                    // The pages this chapter no longer has. They go after the last page of the new export has landed,
                    // never before the first: a cancel or a failure in the loop then leaves the folder holding what it
                    // held, instead of an emptied folder with nothing left to go back to.
                    val stale = target.list(dir)
                        .filter { !it.isDir && ExportNames.isPageFile(it.name) && it.name !in files }
                        .filter { foreign == ForeignChoice.REPLACE || it.name in ours }
                    var bytes = 0L
                    for ((i, page) in pages.withIndex()) {
                        coroutineContext.ensureActive()
                        target.write(dir, ExportNames.pageFile(i, pages.size, quality.extension), quality.mime) { out ->
                            val counted = CountingOutputStream(out)
                            if (!composer.write(page, tgt, counted, quality, content, accepted = page.id in accepted)) throw PageUnreadable()
                            bytes += counted.count
                        }
                        set(state.copy(page = i + 1, written = state.written + 1))
                    }
                    // Every page of the new export is written: only now do the ones it does not have go.
                    stale.forEach(target::delete)
                    target.write(dir, ExportNames.COMIC_INFO, "text/xml") { it.write(info) }
                    // The record the next export reads to know what here is the app's. Written last, so a folder whose
                    // pages were interrupted has no manifest and is asked about rather than taken over.
                    target.write(dir, ExportNames.MANIFEST, "application/json") {
                        it.write(manifestText(files + ExportNames.COMIC_INFO).toByteArray(Charsets.UTF_8))
                    }
                    set(state.copy(files = state.files + ExportedFile(chapter.id, "$name/", pages.size, bytes + info.size)))
                } else {
                    val name = ExportNames.archiveFile(chapter, pos, format, clean)
                    set(state.copy(chapter = ci, page = 0, pages = pages.size, where = "$label/$mangaName/$name"))
                    var bytes = 0L
                    target.write(mangaDir, name, format.mime) { out ->
                        // Pages are compressed already: the fastest deflate level costs little and saves nothing to wait for.
                        val counted = CountingOutputStream(out)
                        val zip = ZipOutputStream(counted).apply { setLevel(Deflater.BEST_SPEED) }
                        for ((i, page) in pages.withIndex()) {
                            coroutineContext.ensureActive()
                            zip.putNextEntry(ZipEntry(ExportNames.pageFile(i, pages.size, quality.extension)))
                            if (!composer.write(page, tgt, zip, quality, content, accepted = page.id in accepted)) throw PageUnreadable()
                            zip.closeEntry()
                            set(state.copy(page = i + 1, written = state.written + 1))
                        }
                        zip.putNextEntry(ZipEntry(ExportNames.COMIC_INFO))
                        zip.write(info)
                        zip.closeEntry()
                        zip.finish()
                        bytes = counted.count
                    }
                    set(state.copy(files = state.files + ExportedFile(chapter.id, name, pages.size, bytes)))
                }
            }
            writeSeriesFiles(target, mangaDir, manga, order.firstOrNull()?.let { pagesOf[it.id] ?: repo.pageList(it.id) }.orEmpty(), content, madeTheFolder)
            // Several chapters went into the manga's folder: name the folder, not the last chapter.
            val where = if (chapters.size > 1) "$label/$mangaName" else state.where
            set(state.copy(phase = ExportPhase.DONE, where = where))
        } catch (e: CancellationException) {
            set(state.copy(phase = ExportPhase.CANCELLED))
            throw e
        } catch (_: PageUnreadable) {
            set(state.copy(phase = ExportPhase.FAILED, error = ExportError.PAGE_UNREADABLE))
        } catch (_: SecurityException) {
            set(state.copy(phase = ExportPhase.FAILED, error = ExportError.FOLDER_GONE))
        } catch (e: IOException) {
            set(state.copy(phase = ExportPhase.FAILED, error = if (StorageSpace.isFull(e)) ExportError.NO_SPACE else ExportError.WRITE_FAILED))
        } catch (_: IllegalArgumentException) {
            // A provider reports a document that vanished (the folder deleted meanwhile) this way.
            set(state.copy(phase = ExportPhase.FAILED, error = ExportError.FOLDER_GONE))
        } catch (_: OutOfMemoryError) {
            // A 40 MP page on a phone with little memory: the bitmap the composer needs does not fit, and an Error is what
            // nothing above this catches. Left uncaught it took the app down from a coroutine on its own thread and left
            // the run saying "running" with nothing behind it, and the next export could not start. The page is what could
            // not be drawn, and the folder is untouched: the run ends and says so.
            set(state.copy(phase = ExportPhase.FAILED, error = ExportError.OUT_OF_MEMORY))
        } catch (_: Throwable) {
            // The same for anything else a provider or a decoder throws that is not an exception this method knows: a
            // failed export is a sentence on the screen, never the app closing.
            set(state.copy(phase = ExportPhase.FAILED, error = ExportError.WRITE_FAILED))
        }
    }
}

/** Counts the bytes that pass through, for the sizes the finished export lists. */
internal class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
    var count = 0L
        private set

    override fun write(b: Int) { out.write(b); count++ }
    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
    // The wrapped stream belongs to the target, which closes it.
    override fun close() = flush()
}
