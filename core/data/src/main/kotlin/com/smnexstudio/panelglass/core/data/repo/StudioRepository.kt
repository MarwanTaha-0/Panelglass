package com.smnexstudio.panelglass.core.data.repo

import androidx.room.withTransaction
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.sameJoin
import com.smnexstudio.panelglass.core.model.StageRules
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.data.db.ChapterProgress
import com.smnexstudio.panelglass.core.data.db.FailedPageRow
import com.smnexstudio.panelglass.core.data.db.GlossaryPair
import com.smnexstudio.panelglass.core.data.db.ChapterSummary
import com.smnexstudio.panelglass.core.data.db.MangaSummary
import com.smnexstudio.panelglass.core.data.db.UnfinishedSeamRow
import com.smnexstudio.panelglass.core.data.db.DatabaseGate
import com.smnexstudio.panelglass.core.data.db.DatabaseHealth
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.data.studio.SeamLayerRole
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.data.studio.StudioTrash
import com.smnexstudio.panelglass.core.data.studio.TrashEntry
import com.smnexstudio.panelglass.core.data.studio.TrashKind
import com.smnexstudio.panelglass.core.data.studio.TrashSnapshot
import com.smnexstudio.panelglass.core.data.studio.TrashSweep
import com.smnexstudio.panelglass.core.data.studio.TrashedChapter
import com.smnexstudio.panelglass.core.data.studio.TrashedPage
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.LegacyTranslations
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.AutoGlossary
import com.smnexstudio.panelglass.core.model.SeriesLine
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.SfxCacheEntry
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.TextNorm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Where an import's pages go. */
sealed interface ImportTarget {
    /** A new manga with this chapter as its first. */
    data class NewManga(val manga: Manga, val chapter: Chapter) : ImportTarget
    /** A new chapter at the end of an existing manga. */
    data class NewChapter(val mangaId: Long, val chapter: Chapter) : ImportTarget
    /** More pages at the end of an existing chapter ("Add more images"). */
    data class AppendTo(val chapterId: Long) : ImportTarget
}

/** Permanent deletion is complete only after both the files and the index row are gone. */
enum class TrashDelete { DONE, INDEX_UNREADABLE, FILES_STUCK, INDEX_NOT_WRITTEN }

/** How a restore ended: [DONE], or the reason it could not put anything back. */
enum class TrashRestore {
    DONE,
    SERIES_GONE,
    CHAPTER_GONE,
    SNAPSHOT_GONE,
    PAGE_FILES_GONE,

    /**
     * Its files could not all be moved back out of the trash, so nothing was put back at all and the entry is still
     * there. Its own answer rather than a failure of one of the others, because the cause is the folder rather than
     * what the entry was made of: the same restore works once whatever is in the way is gone.
     */
    FILES_STUCK,
}

/** A day and a megabyte, for the trash's two limits. */
private const val TRASH_DAY_MS = 24L * 60L * 60L * 1000L
private const val TRASH_MB = 1024L * 1024L

/** What one manga takes on the phone: its chapters, pages, and the bytes of their files (originals and layers). */
data class MangaStorage(val manga: Manga, val chapters: Int, val pages: Int, val bytes: Long)

/**
 * The Studio library: manga, their chapters and the chapters' pages, plus the page files. Every change that touches
 * several rows (an import, a reorder, a move) runs in one transaction; deleting rows also deletes their files.
 */
@Singleton
class StudioRepository @Inject constructor(
    private val db: PanelglassDb,
    val files: StudioFiles,
    /** Null only for a repository built without the app's settings (a test): the trash then sweeps with the defaults. */
    private val settings: SettingsRepository? = null,
    /**
     * Whether the library file can be read at all. Null only in a test that built this repository by hand.
     *
     * A database that could not be opened is replaced by an empty in-memory one (`DataModule.db`), so a query here
     * answers "no pages" - and "no pages" is the one answer [sweepOrphanFiles] must never act on: every directory under
     * `pages/` would be an orphan, and the art of a library that is still on the phone would be deleted because its
     * rows could not be read.
     */
    private val health: DatabaseHealth? = null,
) {
    private val dao = db.studio()
    private val seamDao = db.seams()

    val mangas: Flow<List<MangaSummary>> = dao.observeMangas()
    fun manga(id: Long): Flow<Manga?> = dao.observeManga(id)
    fun chapters(mangaId: Long): Flow<List<ChapterSummary>> = dao.observeChapters(mangaId)
    fun chapter(id: Long): Flow<Chapter?> = dao.observeChapter(id)
    fun pages(chapterId: Long): Flow<List<StudioPage>> = dao.observePages(chapterId)

    suspend fun allMangas(): List<Manga> = dao.allMangas()
    suspend fun chapterList(mangaId: Long): List<Chapter> = dao.chapters(mangaId)

    /** Every chapter's page, reviewed and translated counts, counted in one pass (the Studio's "Continue" strip). */
    suspend fun chapterProgress(): List<ChapterProgress> = dao.chapterProgress()
    suspend fun getManga(id: Long): Manga? = dao.manga(id)

    /** The bubbles of [mangaId] the app has translated, in reading order. */
    suspend fun translatedPairs(mangaId: Long, limit: Int): List<GlossaryPair> = dao.translatedPairs(mangaId, limit)

    /** How many of the series' chapters hold a translated page right now. */
    suspend fun translatedChapters(mangaId: Long): Int = dao.translatedChapters(mangaId)

    // ---- seam units: the state a list needs, beside the layer a page draws -------------------------------

    /** A chapter's seam units, in reading order: its host page's place, then the box inside the join. */
    suspend fun seamsOf(chapterId: Long): List<SeamRow> = seamDao.forChapter(chapterId)

    /** The chapter's units as a flow, in reading order, for the screen that puts each one between its two pages. */
    fun seams(chapterId: Long): Flow<List<SeamRow>> = seamDao.observeForChapter(chapterId)

    /** How many of a chapter's units have no line and are not accepted: what keeps it from being finished. */
    suspend fun unfinishedSeams(chapterId: Long): Int = seamDao.unfinished(chapterId)

    /**
     * Whether a chapter has nothing left to answer: no failed page and no unit without a line.
     *
     * This is the question a chapter that has just been answered asks before it is written - the unit's own retry and a
     * page's acceptance both end with "and now the chapter is written", and neither should start a run for a chapter that
     * still has something unfinished in it.
     *
     * A page he accepted as it is has no answer left to give: its failure stays in the row, and it is not something the
     * chapter is waiting for. Counting it kept a chapter whose only remaining page was an accepted one from ever being
     * written, however many of its units came back.
     */
    suspend fun chapterIsClear(chapterId: Long): Boolean {
        if (unfinishedSeams(chapterId) != 0) return false
        val ignored = settings?.studioIgnoredPages()?.of(chapterId).orEmpty()
        return dao.failedPageIds(chapterId).none { it !in ignored }
    }

    /** A series' unfinished units as they change, for the list that says what is left to do in it. */
    fun unfinishedSeamsOf(mangaId: Long): Flow<List<UnfinishedSeamRow>> = seamDao.observeUnfinished(mangaId)

    /**
     * Keeps one unit: its layer first, its row second.
     *
     * The order is the whole of it. A row written first and a crash before the file is a row the reconciliation reads
     * as a unit that never finished, so a unit that was fine comes back as a failure to answer by hand. A file written
     * first and a crash before the row is a file the backfill picks up on the chapter's next open - which is the same
     * unit, with the same line, one open later.
     */
    suspend fun saveSeam(
        hostPage: StudioPage, belowPage: StudioPage, layer: SeamLayer, now: Long = System.currentTimeMillis(),
    ) {
        val layers = SeamLayers(files)
        // Each page draws its own half of the unit, and a half the pass cleaned names its own PNG: the two are written
        // where the canvas was cleaned, and a layer only points at one that is really there. A layer with no half - every
        // layer from before the canvas, and a unit whose canvas could not be cleaned - keeps the flat fill it always had.
        val hostClean = SeamLayers.cleanPathOf(hostPage.file, layer.id, SeamLayerRole.ABOVE)
            .takeIf { files.file(it).isFile }
        val belowClean = SeamLayers.cleanPathOf(belowPage.file, layer.id, SeamLayerRole.BELOW)
            .takeIf { files.file(it).isFile }
        layers.write(hostPage.file, layer.copy(cleanFile = hostClean ?: layer.cleanFile))
        layers.write(belowPage.file, layer.copy(role = SeamLayerRole.BELOW, cleanFile = belowClean))
        val box = IntRect(layer.box.getOrElse(0) { 0 }, layer.box.getOrElse(1) { 0 }, layer.box.getOrElse(2) { 0 }, layer.box.getOrElse(3) { 0 })
        // By id first, then by the join: a box that moved is the same join under another id, and his answer on it is his.
        val existing = seamDao.unit(hostPage.id, layer.id) ?: seamRowForJoin(hostPage.id, belowPage.id, box)
        val row = SeamRow(
            id = existing?.id ?: 0,
            unitId = layer.id,
            hostPageId = hostPage.id,
            belowPageId = belowPage.id,
            boxLeft = layer.box.getOrNull(0) ?: 0, boxTop = layer.box.getOrNull(1) ?: 0,
            boxRight = layer.box.getOrNull(2) ?: 0, boxBottom = layer.box.getOrNull(3) ?: 0,
            bandWidth = layer.bandWidth, bandRows = layer.bandRows,
            seamRow = layer.seamRow, abovePageHeight = layer.abovePageHeight,
            // An answer stands when a line comes back. He accepted the join as it is - the unit itself, or the page it
            // sits on - and an ignore says it is not wanted at all: a later run finding a line on it is not his answer
            // changing, and writing the line over his decision would be the run taking back what he said.
            failed = null, attempts = existing?.attempts ?: 0, accepted = existing?.accepted ?: false,
            ignored = existing?.ignored ?: false, sourceText = null, at = now,
        )
        if (existing == null) seamDao.insert(row) else seamDao.update(row)
    }

    /**
     * One unit has no line: it is a page's unfinished item, and the row says so where a list can read it.
     *
     * [sourceText] is the line it was meant to carry - the OCR's own reading, or nothing when the crop held no text.
     * It is kept here only because a unit with no layer has nowhere else to keep it; a row that later gets its layer
     * loses it.
     */
    suspend fun recordSeamFailure(
        hostPage: StudioPage, belowPage: StudioPage, unitId: String, reason: String, sourceText: String?,
        box: IntRect, bandWidth: Int, bandRows: Int, seamRow: Int, abovePageHeight: Int,
        /** The replies that came back without the line, when the caller counted them; one otherwise. */
        attempts: Int? = null,
        /** Whether the crossing sits in a balloon; see [SeamRow.held]. True when the caller does not know. */
        held: Boolean = true,
        now: Long = System.currentTimeMillis(),
    ) {
        // The same join under another box is the same row: by id first, then by overlap.
        val existing = seamDao.unit(hostPage.id, unitId) ?: seamRowForJoin(hostPage.id, belowPage.id, box)
        if (existing == null) {
            seamDao.insert(
                SeamRow(
                    unitId = unitId, hostPageId = hostPage.id, belowPageId = belowPage.id,
                    boxLeft = box.left, boxTop = box.top, boxRight = box.right, boxBottom = box.bottom,
                    bandWidth = bandWidth, bandRows = bandRows, seamRow = seamRow,
                    abovePageHeight = abovePageHeight,
                    failed = reason, attempts = attempts ?: 1, accepted = false, held = held, sourceText = sourceText,
                    at = now,
                ),
            )
        } else {
            seamDao.update(
                existing.copy(
                    // The row follows the box this run read: the id and the four edges are the join's current place, so
                    // the next run's overlap finds it here rather than at where it used to be.
                    unitId = unitId,
                    boxLeft = box.left, boxTop = box.top, boxRight = box.right, boxBottom = box.bottom,
                    bandWidth = bandWidth, bandRows = bandRows, seamRow = seamRow, abovePageHeight = abovePageHeight,
                    failed = reason, attempts = attempts ?: (existing.attempts + 1), accepted = false, held = held,
                    sourceText = sourceText, at = now,
                ),
            )
        }
    }

    /**
     * He accepted these pages as they are, so the units they carry are answered with them.
     *
     * A unit left waiting on a page he has already decided about is a decision nobody can make: the page will not be
     * read again, so the unit will never get its line, and the export would carry the join in the source language with
     * nothing in the unfinished list saying so. Accepting the page is the answer for the unit too.
     */
    suspend fun acceptSeamsOnPages(pageIds: Collection<Long>) {
        if (pageIds.isEmpty()) return
        val ids = pageIds.toList()
        val now = System.currentTimeMillis()
        for (row in seamDao.forPages(ids)) {
            if (!row.accepted) seamDao.update(row.copy(accepted = true, at = now))
        }
    }

    /** One unit's row, as the page that hosts it and its own id name it. */
    suspend fun seamRow(hostPageId: Long, unitId: String): SeamRow? = seamDao.unit(hostPageId, unitId)

    /**
     * The row for the join [box] between these two pages, whatever box it was filed under.
     *
     * A unit's id carries its box, and a re-read moves that box by a few pixels, so the same join is two different ids
     * on two runs. Saving or failing a unit by id alone then wrote a second row for one join - the old one kept its
     * failure (or its answer) and the new one said the opposite, so the chapter counted a join with no line that had
     * one, and the export refused it. Matched by overlap, the same rule the reader's own lookups use.
     */
    private suspend fun seamRowForJoin(hostPageId: Long, belowPageId: Long, box: IntRect): SeamRow? =
        seamDao.forPages(listOf(hostPageId)).firstOrNull { row ->
            row.belowPageId == belowPageId &&
                sameJoin(IntRect(row.boxLeft, row.boxTop, row.boxRight, row.boxBottom), box)
        }

    /** The units that touch one page, as rows: what the export checks a layer file found beside the page against. */
    suspend fun seamRows(pageId: Long): List<SeamRow> = seamDao.forPages(listOf(pageId))

    /**
     * The unit has a line now: its failure and its count are forgotten, and it is not an unfinished item any more.
     *
     * The row stays - it is what the export and the chapter's gate read - and its line lives in the layer beside the page.
     */
    suspend fun clearSeamFailure(hostPageId: Long, unitId: String) {
        val row = seamDao.unit(hostPageId, unitId) ?: return
        // The source line goes with the failure: a unit that has its line keeps it in the layer beside the page, and a
        // copy left here would be shown by the list as the unit's current text for as long as the row lives.
        seamDao.update(row.copy(failed = null, attempts = 0, sourceText = null, at = System.currentTimeMillis()))
    }

    /** He answered for one unit: it leaves the unfinished list, and the export draws nothing for it. */
    suspend fun acceptSeam(id: Long) {
        seamDao.row(id)?.let { seamDao.update(it.copy(accepted = true, at = System.currentTimeMillis())) }
    }

    /**
     * He answered that this unit is not wanted: it leaves the unfinished list, the export draws nothing for it, and the
     * run does not build it again in this chapter.
     *
     * The answer is stored on the row rather than kept for one export, which is what makes it survive a re-run: the pass
     * compares it with the join it would build, and a unit whose join matches is not planned at all - neither page gives
     * its box up for it. It replaces an acceptance rather than sitting beside one: the two are answers to the same
     * question, and a row that was both would be drawn by neither and missed by both lists.
     */
    suspend fun ignoreSeam(id: Long) {
        seamDao.row(id)?.let {
            seamDao.update(it.copy(ignored = true, accepted = false, at = System.currentTimeMillis()))
        }
    }

    /** He takes the ignore back: the unit is the chapter's again, and the next run builds it. */
    suspend fun unignoreSeam(id: Long) {
        seamDao.row(id)?.let { if (it.ignored) seamDao.update(it.copy(ignored = false, at = System.currentTimeMillis())) }
    }

    /**
     * Forgets every unit that involves one of [pageIds]: a page that moved, was reordered or was deleted has no join
     * where it was, and a unit drawn from a stale one is a line on the wrong edge.
     *
     * The files go first, the rows second. A crash between the two leaves a row with no file and no failure, which the
     * reconciliation deletes - which is exactly what invalidating meant. The other order would leave a file the backfill
     * turns into a failed unit, so a page the user simply reordered would come back as something to answer by hand.
     */
    suspend fun invalidateSeams(pageIds: Collection<Long>) {
        if (pageIds.isEmpty()) return
        forgetSeams(seamDao.forPages(pageIds.toList()))
    }

    /**
     * Forgets exactly these units: their layer files first, their rows second.
     *
     * The units are named one by one and never by page. A page is the address of two units at most, and a unit that lost
     * its join can be a neighbour of a unit that kept its own - pruning by page took the healthy one with the stale one,
     * because the page both of them touch is in the list either way.
     */
    private suspend fun forgetSeams(rows: List<SeamRow>) {
        if (rows.isEmpty()) return
        val layers = SeamLayers(files)
        for (row in rows) {
            runCatching {
                dao.page(row.hostPageId)?.let { layers.remove(it.file, row.unitId) }
                dao.page(row.belowPageId)?.let { layers.remove(it.file, row.unitId) }
            }
        }
        rows.forEach { seamDao.deleteUnit(it.hostPageId, it.unitId) }
    }

    /**
     * The page is being read again: the units stored beside it that this reading no longer gives are not the ones it will
     * draw.
     *
     * [kept] says which rows this reading leaves alone, and the caller owns that rule: a row it keeps is one this run
     * plans - matched by the join, not by the box to the pixel, because an ordinary re-read moves a box a few pixels -
     * or one that carries an answer of his. A line already stored for a kept unit is an answer - his own retry is the
     * only way a line lands there without a pass - and a kept unit with no line is this run's to answer at the box it
     * was planned at, with a line or with a failure.
     *
     * Every other unit touching the page is forgotten on both of its pages: its box is not this reading's, so its half is
     * half a line the export would draw, and half a line looks finished where a row in the unfinished list can be asked
     * again. [replanned] are the host pages this run reads, so a unit whose box is not planned goes entirely when its
     * host was read - there is nothing left to ask it with - and stays as an unfinished row when its host was not.
     */
    /**
     * Forgets one seam unit: both halves of its layer and its row.
     *
     * A boundary's verdict is asked again on every read, and a verdict that says "not a cut" contradicts a unit an
     * earlier run built there. Left alone, the row and the two halves of its layer outlive the rule that made them: the
     * page draws a line the reader no longer carries, and the chapter reports a unit nothing asked for.
     */
    /**
     * Forgets a unit a later verdict contradicts, unless he has already accepted it.
     *
     * An accepted unit is his answer about that join: a verdict that arrives afterwards - a re-read, a different
     * boundary - does not overrule it, and erasing the row and both halves of its layer would take a line out of the
     * export he had already looked at. Answers [false] when the unit was kept, so the run can say so.
     */
    suspend fun forgetSeamUnit(
        hostPageId: Long, belowPageId: Long, unitId: String,
        /**
         * The box the unit is at now, when the caller has it: his acceptance is looked for by the join as well as by
         * the id, because the id carries the box and a re-read moves it. Without it a unit he answered at a box the
         * reader has since moved was deleted, row and both halves, by a pass that could not see the answer.
         */
        tight: IntRect? = null,
    ): Boolean {
        if (seamDao.unit(hostPageId, unitId)?.accepted == true) return false
        if (tight != null && seamRowForJoin(hostPageId, belowPageId, tight)?.accepted == true) return false
        val layers = SeamLayers(files)
        runCatching {
            dao.page(hostPageId)?.let { layers.remove(it.file, unitId) }
            dao.page(belowPageId)?.let { layers.remove(it.file, unitId) }
        }
        seamDao.deleteUnit(hostPageId, unitId)
        return true
    }

    suspend fun rereadSeams(pageId: Long, replanned: Set<Long>, kept: (SeamRow) -> Boolean, reason: String) {
        val rows = seamDao.forPages(listOf(pageId))
        if (rows.isEmpty()) return
        val layers = SeamLayers(files)
        val now = System.currentTimeMillis()
        for (row in rows) {
            // An answer is not this reading's to take, and neither is a unit it plans: forgetting one is how a unit he
            // answered on its own came back with nothing on the run its own retry started - the row went, the two files
            // went, and the pass, which then took the unit's box away for a merge, had nothing left to keep, so the row
            // came back as a fresh failure and the chapter could never finish.
            if (kept(row)) continue
            // Both halves, always: the export reads each page's own files, so a half left beside the page that was not
            // read is a line drawn on one side of a join the other side no longer carries.
            runCatching {
                dao.page(row.hostPageId)?.let { layers.remove(it.file, row.unitId) }
                dao.page(row.belowPageId)?.let { layers.remove(it.file, row.unitId) }
            }
            if (row.hostPageId in replanned) seamDao.deleteUnit(row.hostPageId, row.unitId)
            else seamDao.update(row.copy(failed = reason, accepted = false, at = now))
        }
    }

    /**
     * Brings a chapter's rows up to date with the layers already on disk: adds what has none, forgets what has no file.
     *
     * Idempotent and safe to call on every open. A unit's two halves are matched by their own key across two adjacent
     * pages; a file that is not readable JSON is skipped with one line in the run's log, and a key seen twice is taken
     * once - a unit is one line, and two rows for it would draw it twice.
     */
    suspend fun backfillSeams(chapterId: Long, now: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val pages = pageList(chapterId)
        if (pages.isEmpty()) return@withContext 0
        val layers = SeamLayers(files)
        val rows = seamDao.forChapter(chapterId)
        val known = rows.mapTo(HashSet()) { it.hostPageId to it.unitId }
        var added = 0
        val seen = HashSet<String>()
        // What each page holds on disk, read once: the pass below asks it of every row, and a directory listing per row
        // is a long chapter's worth of the same listing. Null is a page whose units could not be read at all.
        val onDisk = HashMap<Long, Set<String>?>()
        for ((i, page) in pages.withIndex()) {
            val below = pages.getOrNull(i + 1) ?: continue
            val units = try {
                layers.read(page.file)
            } catch (e: Exception) {
                // A file that is not the JSON this build wrote is not a unit: it is left where it is and said once.
                onDisk[page.id] = null
                RunLog.add("seam: a unit beside page ${page.index + 1} could not be read (${e.javaClass.simpleName})")
                continue
            }
            onDisk[page.id] = units.mapTo(HashSet()) { it.id }
            for (layer in units) {
                if (layer.role != SeamLayerRole.ABOVE) continue
                if (!seen.add(layer.id)) {
                    RunLog.add("seam: the unit on page ${page.index + 1} is written twice; the first is kept")
                    continue
                }
                if (!known.add(page.id to layer.id)) continue
                seamDao.insert(
                    SeamRow(
                        unitId = layer.id, hostPageId = page.id, belowPageId = below.id,
                        boxLeft = layer.box.getOrNull(0) ?: 0, boxTop = layer.box.getOrNull(1) ?: 0,
                        boxRight = layer.box.getOrNull(2) ?: 0, boxBottom = layer.box.getOrNull(3) ?: 0,
                        bandWidth = layer.bandWidth, bandRows = layer.bandRows,
                        seamRow = layer.seamRow, abovePageHeight = layer.abovePageHeight,
                        failed = null, accepted = false, sourceText = null, at = now,
                    ),
                )
                added++
            }
        }
        // A row with no failure and no file is a unit that no longer exists - a page re-read, a chapter edited. A row
        // that failed keeps its place: the failure is what the list is for, and a missing file is its symptom.
        for (row in rows) {
            if (row.failed != null || row.accepted) continue
            // A page whose units could not be read keeps its rows: an unreadable directory is not a unit that went.
            val ids = onDisk[row.hostPageId] ?: continue
            if (row.unitId !in ids) seamDao.deleteUnit(row.hostPageId, row.unitId)
        }
        added
    }

    /**
     * Files one finished chapter's translated lines under its series, for the automatic glossary.
     *
     * It runs before the chapter is written out and its working copy deleted, because after that the text the app
     * translated is nowhere to be read: the saved file is the user's, and this is the app's own memory of what it said.
     * A chapter filed twice (a re-run, a retry) replaces what it filed the first time rather than doubling it.
     */
    suspend fun captureLines(chapterId: Long): Int {
        val chapter = getChapter(chapterId) ?: return 0
        val seriesKey = GlossaryEntry.studioKey(chapter.mangaId)
        val pairs = chapterLinesInReadingOrder(chapterId, getManga(chapter.mangaId)?.tgtLang?.code.orEmpty())
        if (pairs.isEmpty()) return 0
        val at = System.currentTimeMillis()
        db.withTransaction {
            db.seriesLines().deleteChapter(chapterId)
            db.seriesLines().insertAll(
                // The whole bubble, up to the line's own length: the clause that says a character is a woman is at the
                // end of a sentence, and a line cut at a term's length lost it before the gender request could read it.
                pairs.map {
                    SeriesLine(
                        seriesKey = seriesKey, chapterId = chapterId,
                        source = it.source.trim().take(AutoGlossary.MAX_LINE_CHARS),
                        target = it.target.trim().take(AutoGlossary.MAX_LINE_CHARS),
                        at = at,
                    )
                },
            )
            db.seriesLines().trim(seriesKey, AutoGlossary.MAX_LINES, AutoGlossary.MAX_OPENING_LINES)
        }
        return pairs.size
    }

    /**
     * One chapter's translated lines in reading order, with the line each page carries across a join.
     *
     * A unit's line is not a bubble: the page gave its box up, the line is stored beside the page as the layer the export
     * draws, and it sits at the end of that page's lines because that is where it sits in the chapter. Filed there, the
     * cast the join introduced is met at the place the reader met it, and a page whose only line is its unit's still
     * files that line. Only the half the page above the join owns is read: the page below carries a copy of the same
     * line for drawing, and filing it twice would double it in the glossary.
     */
    private suspend fun chapterLinesInReadingOrder(chapterId: Long, tgt: String): List<GlossaryPair> {
        val lines = dao.chapterLines(chapterId)
        val pages = pageList(chapterId)
        val layers = SeamLayers(files)
        // Only a unit in the language the series is translated into: a layer written for another one is a line the
        // reader asked for once and no longer wants, and filing it would put the wrong words in the glossary.
        val seams = pages.mapNotNull { page ->
            val unit = layers.read(page.file).firstOrNull {
                it.role == SeamLayerRole.ABOVE && it.source.isNotBlank() && it.target.isNotBlank() &&
                    (tgt.isBlank() || it.tgt == tgt)
            }
            unit?.let { page.id to GlossaryPair(it.source.trim(), it.target.trim()) }
        }.toMap()
        if (seams.isEmpty()) return lines.map { GlossaryPair(it.source, it.target) }
        val byPage = lines.groupBy { it.pageId }
        val out = ArrayList<GlossaryPair>(lines.size + seams.size)
        for (page in pages) {
            byPage[page.id]?.forEach { out += GlossaryPair(it.source, it.target) }
            seams[page.id]?.let { out += it }
        }
        return out
    }

    /**
     * What the glossary build reads: the series' opening chapter and its newest lines, oldest first.
     *
     * Both ends, because the glossary is for the whole series and each end alone answers half of it. The opening chapter
     * carries the cast as the series introduced it, and the newest lines carry what the series says now - a character
     * who first appears in chapter twenty is in the newest lines and nowhere else. A quarter of the room goes to the
     * opening, the rest to the newest: a name has to be introduced once and repeated often, so the recent end is where
     * the repetition that makes a term is.
     */
    suspend fun glossaryLines(mangaId: Long, limit: Int): List<SeriesLine> {
        val key = GlossaryEntry.studioKey(mangaId)
        val opening = db.seriesLines().firstChapter(key).take((limit / 4).coerceAtLeast(1))
        val already = opening.mapTo(HashSet()) { it.id }
        val newest = db.seriesLines().newest(key, limit).filter { it.id !in already }.take(limit - opening.size)
        return (opening + newest).sortedBy { it.id }
    }

    suspend fun glossaryLineChapters(mangaId: Long): Int = db.seriesLines().chapters(GlossaryEntry.studioKey(mangaId))

    /** A series' filed lines go with it, as its glossary does. */
    suspend fun forgetLines(mangaId: Long) = db.seriesLines().deleteSeries(GlossaryEntry.studioKey(mangaId))
    suspend fun getChapter(id: Long): Chapter? = dao.chapter(id)

    /** Every chapter of a series in one read: the glossary build needs all of their keys at once. */
    suspend fun chaptersIn(mangaId: Long): List<Chapter> = dao.chapters(mangaId)

    suspend fun createManga(manga: Manga): Long =
        dao.insertManga(manga.copy(createdAt = manga.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis()))

    suspend fun updateManga(manga: Manga) = dao.updateManga(manga)
    suspend fun updateChapter(chapter: Chapter) = db.withTransaction {
        // A chapter sheet can be saving an old snapshot since before the re-translate choice.
        val current = dao.chapter(chapter.id) ?: return@withTransaction
        dao.updateChapter(chapter.copy(legacyTranslations = current.legacyTranslations))
    }

    /** The choice and the protected rows change together, before any engine or page work. */
    suspend fun chooseLegacyTranslations(chapterId: Long, choice: LegacyTranslations) = db.withTransaction {
        require(choice == LegacyTranslations.KEEP || choice == LegacyTranslations.REPLACE)
        if (dao.chapter(chapterId)?.legacyTranslations != LegacyTranslations.ASK) return@withTransaction
        dao.settleLegacyBubbles(chapterId, keep = choice == LegacyTranslations.KEEP)
        dao.chooseLegacyTranslations(chapterId, choice)
    }

    /** Saves imported pages (their files are already in place) as [target] says; returns the chapter they are in. */
    suspend fun import(target: ImportTarget, pages: List<StudioPage>): Long {
        val now = System.currentTimeMillis()
        val numbered = pages.mapIndexed { i, p -> p.copy(index = i) }
        return try {
            when (target) {
                is ImportTarget.NewManga -> dao.insertMangaWithChapter(
                    target.manga.copy(createdAt = now),
                    target.chapter.copy(sortOrder = 0, createdAt = now),
                    numbered,
                )
                is ImportTarget.NewChapter -> db.withTransaction {
                    val order = dao.nextChapterOrder(target.mangaId)
                    dao.insertChapterWithPages(target.chapter.copy(mangaId = target.mangaId, sortOrder = order, createdAt = now), numbered)
                }
                is ImportTarget.AppendTo -> {
                    dao.appendPages(target.chapterId, numbered)
                    target.chapterId
                }
            }
        } finally {
            files.settle(pages.map { it.dir })
        }
    }

    /** Every manga with the storage it uses, largest first (Settings › Storage). Walks the page directories. */
    suspend fun storage(): List<MangaStorage> = withContext(Dispatchers.IO) {
        // One walk of `pages/` for the whole list: a page directory used to be walked on its own, once per page.
        val bytes = files.pageBytesByDir()
        dao.allMangas().map { m ->
            val pages = dao.pagesOfManga(m.id)
            val pageBytes = pages.sumOf { bytes[files.pageDir(it.dir)] ?: 0L }
            MangaStorage(m, dao.chapters(m.id).size, pages.size, pageBytes + files.cover(m.id).length())
        }.sortedByDescending { it.bytes }
    }

    // ---- deleting, through the trash unless the copy is one the app already holds elsewhere ----------

    /**
     * Removes [manga] from the library and puts it in the trash: its rows are saved beside its files, so a restore
     * brings the series back with its chapters, pages, lettering and edits. Nothing a delete touches is destroyed
     * before the trash's own limits remove it.
     */
    suspend fun deleteManga(manga: Manga) = trashLock.withLock {
        withContext(NonCancellable + Dispatchers.IO) { deleteMangaLocked(manga) }
    }

    /**
     * The body of [deleteManga], run to the end even when the screen that asked for it goes.
     *
     * The rows and the index line that describe what moved are written after the files have moved, and a cancel
     * between the two leaves rows pointing at page folders that are no longer there - which the next sweep takes for
     * the leftovers of a killed import and deletes. Backing out of the confirm dialog cancels the coroutine that got
     * here, so the delete is not interruptible between the move and the record of it. It is short and already
     * serialized by [trashLock], so nothing waits behind it.
     */
    private suspend fun deleteMangaLocked(manga: Manga) {
        val now = System.currentTimeMillis()
        val chapters = dao.chapters(manga.id)
        val pages = dao.pagesOfManga(manga.id)
        val bubbles = if (pages.isEmpty()) emptyList() else dao.bubblesOfPages(pages.map { it.id })
        // Grouped once: filtering both lists for every chapter and then for every page was chapters x pages x bubbles.
        val pagesOf = pages.groupBy { it.chapterId }
        val bubblesOf = bubbles.groupBy { it.pageId }
        val id = newTrashId()
        var snapshot = TrashSnapshot(
            manga = manga,
            chapters = chapters.map { c ->
                TrashedChapter(c, pagesOf[c.id].orEmpty().map { p -> TrashedPage(p, bubblesOf[p.id].orEmpty()) })
            },
        )
        var pageCount = pages.size
        // An index that cannot be read refuses the delete here, before a folder moves: the list written back at the end
        // is built from this read, and an empty one would drop every older entry's line.
        val index = trashIndexForWrite()
        // The files go into the trash before a single row is deleted, and a move that failed stops the delete here: a
        // row that is gone is a series the user cannot get back, and a page whose art stayed behind is destroyed by the
        // next sweep of orphans.
        val moved = ArrayList<String>()
        fun moveIn(rels: List<String>) {
            val step = files.moveToTrash(id, rels)
            moved += step.moved
            if (!step.complete) refuseDelete(id, moved, step.failed)
        }
        moveIn(pages.map { it.dir })
        // A chapter or a page deleted from this series earlier joins the series' own entry, so the trash never lists a
        // chapter whose series is gone and which therefore could not be put back. Its folders are moved first and the
        // entry it came from is only dropped once every one of them is here: a merge that failed after deleting the old
        // entry would leave pages with no rows in the library and no entry to restore them from.
        val merges = index.filter { it.kind != TrashKind.MANGA }.mapNotNull { e -> trash.readSnapshot(e.id)?.let { e to it } }
            // Every chapter the other entry holds, not only its first: a set of pages taken out of more than one chapter
            // belongs to this series only if all of them do, and folding in an entry that also holds another series'
            // pages would restore those into this one.
            .filter { (_, other) -> other.chapters.isNotEmpty() && other.chapters.all { it.chapter.mangaId == manga.id } }
        // Their folders are already inside the other entry's trash directory, so they are adopted from there rather
        // than moved from the library: a move that looked in the library found nothing, and dropping the other entry
        // then destroyed the only copy of those pages.
        val adopted = ArrayList<String>()
        for ((e, _) in merges) {
            val step = files.adoptFromTrash(id, e.id, e.dirs)
            adopted += step.moved
            if (!step.complete) {
                // Put what did move back where it came from before refusing: this entry's directory may be deleted by
                // the refusal, and the other entry is the one that still lists these pages.
                files.adoptFromTrash(e.id, id, adopted)
                refuseDelete(id, moved, step.failed)
            }
        }
        for ((e, other) in merges) {
            snapshot = snapshot.merge(other)
            trash.delete(e.id)
            index.remove(e)
            pageCount += e.pages
        }
        // A series with nothing left to restore - a finished batch took its only chapter for good, so there are no rows
        // to keep and no page folder to move - would become a line in the trash with no pages, no folders and no cover:
        // an entry that restores an empty series. Nothing is kept instead, and its rows go the way they would have.
        if (snapshot.chapters.isEmpty() && moved.isEmpty() && !files.cover(manga.id).isFile) {
            forgetSfx(bubbles, manga)
            forgetRecordedSfx(chapters.map { it.id })
            db.withTransaction {
                dao.deleteManga(manga)
                db.glossary().deleteSeries(GlossaryEntry.studioKey(manga.id))
                db.seriesLines().deleteSeries(GlossaryEntry.studioKey(manga.id))
                db.glossaryBuilds().delete(GlossaryEntry.studioKey(manga.id))
            }
            // And the problem rows that name it, which is the one thing that still points at a series with no rows: a row
            // about a chapter that never came in carries the series' name and no id, and nothing else could ever clear it.
            forgetProblems(chapters.map { it.id }, series = manga.title)
            forgetIgnoredPages(chapters.map { it.id })
            return
        }
        // Only now that every page folder is where a restore can find it: the cache entries, the rows, then the entry.
        // The series' sound-effect translations go with it: they are the cache's, and a cache of a series nobody has any
        // more is exactly the kind of thing that piles up unseen.
        forgetSfx(bubbles, manga)
        forgetRecordedSfx(chapters.map { it.id })
        // The rows are written before a single row is deleted, and a write that did not land stops the delete: an entry
        // whose files are there and whose rows are not can never be restored.
        if (!trash.writeSnapshot(id, snapshot)) refuseDelete(id, moved, moved)
        db.withTransaction {
            dao.deleteManga(manga) // pages and bubbles go with it (foreign keys cascade)
            // The series' remembered effects go with it. Their scope is the manga's id, and an id is never handed out
            // again, so rows left behind could only ever be read by a series that no longer exists.
            db.glossary().deleteSeries(GlossaryEntry.studioKey(manga.id))
            db.seriesLines().deleteSeries(GlossaryEntry.studioKey(manga.id))
            db.glossaryBuilds().delete(GlossaryEntry.studioKey(manga.id))
        }
        forgetProblems(chapters.map { it.id }, series = manga.title)
        forgetIgnoredPages(chapters.map { it.id })
        val cover = files.moveCoverToTrash(id, manga.id)
        // What the entry takes on the phone, measured from the entry's own directory once everything is in it: its page
        // folders, its cover, and the rows.json that describes them. The page files alone left the rows out, and a
        // snapshot holds every page row and every bubble row of what was deleted, so the cap measured a trash that was
        // larger than it said - tens of megabytes larger on a library's worth of entries.
        index += TrashEntry(
            id = id, kind = TrashKind.MANGA, title = manga.title, deletedAt = now, bytes = files.trashBytes(id),
            pages = pageCount, chapters = snapshot.chapters.size, dirs = (moved + adopted).distinct(), cover = cover,
        )
        settle(index)
    }

    /**
     * Removes [chapter] from the library and puts it in the trash: its rows are saved beside its files, so a restore
     * brings the chapter back with its pages, lettering and edits. Nothing a delete touches is destroyed before the
     * trash's own limits remove it.
     *
     * With [forGood] the chapter goes outright and nothing is kept. That is the copy a batch drops once its save folder
     * already holds the same chapter: a trashed copy would be a second copy of the library, kept for fifteen days and
     * taking room from the entries he really deleted, which is the one thing the trash is not for.
     */
    suspend fun deleteChapter(chapter: Chapter, forGood: Boolean = false, fromSweep: Boolean = false) = trashLock.withLock {
        withContext(NonCancellable + Dispatchers.IO) { deleteChapterLocked(chapter, forGood, fromSweep) }
    }

    /**
     * The body of [deleteChapter], run to the end even when the screen that asked for it goes; see [deleteMangaLocked].
     *
     * [forGood] keeps nothing to restore, so it takes the one path here that does not go through the trash at all.
     */
    private suspend fun deleteChapterLocked(chapter: Chapter, forGood: Boolean = false, fromSweep: Boolean = false) {
        if (forGood) return removeChapterForGood(chapter)
        val now = System.currentTimeMillis()
        val pages = dao.pages(chapter.id)
        val bubbles = if (pages.isEmpty()) emptyList() else dao.bubblesOfPages(pages.map { it.id })
        val bubblesOf = bubbles.groupBy { it.pageId }
        val id = newTrashId()
        var snapshot = TrashSnapshot(
            chapters = listOf(TrashedChapter(chapter, pages.map { p -> TrashedPage(p, bubblesOf[p.id].orEmpty()) })),
        )
        var pageCount = pages.size
        // Unreadable is a refusal, as in [deleteManga]: nothing has moved yet, and the index this delete would write
        // back is the one it just failed to read.
        val index = trashIndexForWrite()
        // The files first, as in [deleteManga]: nothing is deleted until the trash really holds what it says it does.
        val moved = ArrayList<String>()
        fun moveIn(rels: List<String>) {
            val step = files.moveToTrash(id, rels)
            moved += step.moved
            if (!step.complete) refuseDelete(id, moved, step.failed)
        }
        moveIn(pages.map { it.dir })
        // Pages deleted out of this chapter earlier belong to it: they join its entry, so restoring the chapter brings
        // the whole chapter back rather than the part that happened to be deleted with it. Folders first, the old entry
        // only after they are all here - as in [deleteManga].
        val merges = index.filter { it.kind == TrashKind.PAGES }.mapNotNull { e -> trash.readSnapshot(e.id)?.let { e to it } }
            // Every chapter it holds, as in [deleteMangaLocked]: an entry of pages taken from two chapters is this
            // chapter's only if it holds nothing else.
            .filter { (_, other) -> other.chapters.isNotEmpty() && other.chapters.all { it.chapter.id == chapter.id } }
        // Their folders are already inside the other entry's trash directory, so they are adopted from there rather
        // than moved from the library: a move that looked in the library found nothing, and dropping the other entry
        // then destroyed the only copy of those pages.
        val adopted = ArrayList<String>()
        for ((e, _) in merges) {
            val step = files.adoptFromTrash(id, e.id, e.dirs)
            adopted += step.moved
            if (!step.complete) {
                // Put what did move back where it came from before refusing: this entry's directory may be deleted by
                // the refusal, and the other entry is the one that still lists these pages.
                files.adoptFromTrash(e.id, id, adopted)
                refuseDelete(id, moved, step.failed)
            }
        }
        for ((e, other) in merges) {
            snapshot = snapshot.merge(other)
            trash.delete(e.id)
            index.remove(e)
            pageCount += e.pages
        }
        dao.manga(chapter.mangaId)?.let { forgetSfx(bubbles, it) }
        forgetRecordedSfx(listOf(chapter.id))
        if (!trash.writeSnapshot(id, snapshot)) refuseDelete(id, moved, moved)
        db.withTransaction {
            dao.deleteChapter(chapter)
            renumberChapters(chapter.mangaId)
        }
        forgetProblems(listOf(chapter.id))
        forgetIgnoredPages(listOf(chapter.id))
        // The entry's own directory, rows and all: what it takes on the phone, not the page files alone.
        index += TrashEntry(
            id = id, kind = TrashKind.CHAPTER, title = dao.manga(chapter.mangaId)?.title.orEmpty(),
            number = chapter.number, chapterTitle = chapter.title, deletedAt = now, bytes = files.trashBytes(id),
            pages = pageCount, dirs = (moved + adopted).distinct(), fromSweep = fromSweep,
        )
        settle(index)
    }

    /**
     * Removes a chapter outright: its rows in one transaction, then its files, and nothing kept to restore.
     *
     * The rows go first: a directory left behind with no row to name it is what [sweepOrphanFiles] takes on the next
     * Studio open, where art deleted under a row that stayed would be a chapter the app still lists and can never open.
     * The sound-effect cache entries go with it, as they do for every other delete.
     */
    private suspend fun removeChapterForGood(chapter: Chapter) {
        val pages = dao.pages(chapter.id)
        val bubbles = if (pages.isEmpty()) emptyList() else dao.bubblesOfPages(pages.map { it.id })
        dao.manga(chapter.mangaId)?.let { forgetSfx(bubbles, it) }
        forgetRecordedSfx(listOf(chapter.id))
        db.withTransaction {
            dao.deleteChapter(chapter)
            renumberChapters(chapter.mangaId)
        }
        forgetProblems(listOf(chapter.id))
        forgetIgnoredPages(listOf(chapter.id))
        deleteFiles(pages)
    }

    /**
     * Forgets the sound-effect translations a chapter's bubbles used, when that chapter goes.
     *
     * The cache's key is the text plus the two languages, so it can be rebuilt from what the bubbles said - which means
     * the same text in another chapter goes too. That is the accuracy the cache allows: the alternative is keeping every
     * translation of a deleted chapter for ever, and it is a cache, so the cost of a wrong removal is one more
     * translation later, never anything the user wrote.
     */
    /**
     * Forgets the problem rows that still name what has just been deleted.
     *
     * The list is the only place a chapter that never reached the Studio is named, so a row left behind after its
     * chapter or its series is gone is an offer to retry work nothing can open, shown for ever on a screen with no way
     * to clear it. A chapter delete names its own id; a series delete names the series by the name its rows were
     * written with, because a row about a chapter that never came in has no id to match.
     */
    private suspend fun forgetProblems(chapterIds: Collection<Long>, series: String? = null) {
        val settings = settings ?: return
        // The test runs inside the store's own edit, not against a list read before it: a delete and a run's failure land
        // in either order, and a whole-list write from a list read a moment earlier put back the row the other had just
        // added, or the one the sheet had just answered.
        settings.dropProblem { p ->
            p.chapterId in chapterIds || p.chapterIds.any { it in chapterIds } ||
                (series != null && p.series.equals(series, ignoreCase = true))
        }
    }

    /**
     * Forgets the pages he accepted as they are in these chapters.
     *
     * The record is keyed by chapter id and nothing removed a chapter's entry when the chapter was deleted, so the map
     * kept the ids of chapters that no longer exist for as long as the app is installed. A chapter that is gone has no
     * pages left to accept, and an id is never handed out again.
     */
    private suspend fun forgetIgnoredPages(chapterIds: Collection<Long>) {
        val settings = settings ?: return
        chapterIds.forEach { settings.clearStudioIgnoredPages(it) }
    }

    /**
     * Forgets the cache rows these chapters wrote down for themselves, by their own record rather than by guessing their
     * keys from the text they hold now.
     *
     * Both go together in [deleteChapter] and friends: [forgetSfx] catches what a bubble still says, and this catches
     * what was translated before the text changed.
     */
    private suspend fun forgetRecordedSfx(chapterIds: Collection<Long>) {
        if (chapterIds.isEmpty()) return
        val keys = chapterIds.flatMap { db.sfxKeyChapter().keysOf(it) }.distinct()
        if (keys.isNotEmpty()) db.sfxCache().deleteKeys(keys)
        db.sfxKeyChapter().deleteChapters(chapterIds.toList())
    }

    private suspend fun forgetSfx(bubbles: List<Bubble>, manga: Manga) {
        val texts = bubbles.mapNotNull { it.sourceText.takeIf { t -> t.isNotBlank() } }.distinct()
        if (texts.isEmpty()) return
        val keys = texts.map { SfxCacheEntry.keyOf(TextNorm.sfxKey(it), manga.srcLang, manga.tgtLang) }.distinct()
        db.sfxCache().deleteKeys(keys)
    }

    /** Removes [pageIds] from their chapters, closing the gaps they leave, and puts them in the trash. */
    suspend fun deletePages(pageIds: Collection<Long>) = trashLock.withLock {
        withContext(NonCancellable + Dispatchers.IO) { deletePagesLocked(pageIds) }
    }

    /** The body of [deletePages], run to the end even when the screen that asked for it goes; see [deleteMangaLocked]. */
    private suspend fun deletePagesLocked(pageIds: Collection<Long>) {
        if (pageIds.isEmpty()) return
        val now = System.currentTimeMillis()
        val pages = dao.pagesById(pageIds.toList())
        if (pages.isEmpty()) return
        val bubbles = dao.bubblesOfPages(pages.map { it.id })
        val chapters = pages.map { it.chapterId }.distinct().mapNotNull { dao.chapter(it) }
        if (chapters.isEmpty()) return
        val pagesOf = pages.groupBy { it.chapterId }
        val bubblesOf = bubbles.groupBy { it.pageId }
        val id = newTrashId()
        val snapshot = TrashSnapshot(
            chapters = chapters.map { c ->
                TrashedChapter(c, pagesOf[c.id].orEmpty().map { p -> TrashedPage(p, bubblesOf[p.id].orEmpty()) })
            },
        )
        // Read before the move, as in [deleteManga]: an unreadable index refuses the delete while there is still
        // nothing to put back.
        val index = trashIndexForWrite()
        // The files first, as in [deleteManga]: a page whose art could not move keeps its row, so nothing is lost.
        val step = files.moveToTrash(id, pages.map { it.dir })
        if (!step.complete) refuseDelete(id, step.moved, step.failed)
        dao.manga(chapters.first().mangaId)?.let { forgetSfx(bubbles, it) }
        // Only the keys of the pages that went: forgetSfx above named them from their own bubbles, and what has to go
        // from the record is the lines pointing at rows the cache no longer holds. Forgetting the whole chapter here
        // took the translations of the pages that stayed with it, for a page they were never about.
        db.sfxCache().deleteOrphanRecords()
        if (!trash.writeSnapshot(id, snapshot)) refuseDelete(id, step.moved, step.moved)
        db.withTransaction {
            dao.deletePages(pages)
            pages.map { it.chapterId }.distinct().forEach {
                renumberPages(it)
                // The rows of the deleted pages go with them, but a unit stored beside a page that stayed would come back
                // on the next open joining it with a page it was never cut against: what is left is pruned here.
                pruneSeams(it)
            }
        }
        val first = chapters.first()
        // The entry's own directory, rows and all: what it takes on the phone, not the page files alone.
        index += TrashEntry(
            id = id, kind = TrashKind.PAGES, title = dao.manga(first.mangaId)?.title.orEmpty(),
            number = first.number, chapterTitle = first.title, deletedAt = now, bytes = files.trashBytes(id),
            pages = pages.size, dirs = step.moved,
        )
        settle(index)
    }

    /**
     * Puts back what a refused delete had already moved, drops the entry it was building, and says why.
     *
     * The rows are untouched at this point, so the library is exactly what it was before the tap: the user is told the
     * delete did not happen, instead of finding half a series in the trash and the rest of it destroyed later.
     */
    private fun refuseDelete(entryId: String, moved: List<String>, failed: List<String>): Nothing {
        val stuck = files.restoreFromTrash(entryId, moved)
        // The entry is dropped only when everything came back: a folder left inside it is the only copy of that page's
        // art, and deleting the entry would destroy it. A rename back is the same filesystem the move came from, so
        // this is the rare case of a card that went read-only mid-delete, not a full one.
        if (stuck.isEmpty()) files.deleteTrashEntry(entryId)
        throw StudioDeleteRefused(failed)
    }

    /**
     * Refuses a delete because the trash's index cannot be read, before a single folder has moved.
     *
     * The index names every entry in the trash, and each of the three deletes writes back the list it read. Reading a
     * damaged index as an empty trash and writing that back drops every older entry's line, and the sweep that follows
     * takes their folders for the leftovers of a killed delete: one delete would destroy everything waiting in the
     * trash. [deleteTrashEntry] and [emptyTrash] already refuse in this state, and this is that refusal for the deletes.
     */
    private fun refuseUnreadable(): Nothing = throw StudioDeleteRefused(emptyList(), unreadable = true)

    /**
     * The index a delete writes back to, healing a trash whose index file is gone.
     *
     * A file that is there and cannot be read is a refusal, as it always was: its lines were written and lost, and
     * guessing at them would drop the entries it named. No file at all is the state a delete leaves behind when its
     * index write failed - a full card is exactly when that happens - and it used to refuse every delete, every empty
     * and every sweep for good, with the directories as the only copy of those pages and nothing left to name them
     * again. Their own rows name them, so they go back into the index here and the delete carries on.
     */
    private suspend fun trashIndexForWrite(): MutableList<TrashEntry> {
        trash.loadOrNull()?.let { return it.toMutableList() }
        if (trash.hasIndex()) refuseUnreadable()
        return trash.recoverable(emptyList(), graceMs = 0)
            // Rows that describe nothing - a directory a kill left before its snapshot was written - are not an entry,
            // and listing one would be a trash row he cannot restore.
            .mapNotNull { id ->
                trash.readSnapshot(id)?.takeIf { it.manga != null || it.chapters.isNotEmpty() }?.let { trashEntryOf(id, it) }
            }
            .sortedBy { it.deletedAt }
            .toMutableList()
    }

    /** Chapter order as the user dragged it: [orderedIds] are the manga's chapter ids, first to last. */
    suspend fun reorderChapters(mangaId: Long, orderedIds: List<Long>) = db.withTransaction {
        val rank = orderedIds.withIndex().associate { (i, id) -> id to i }
        val chapters = dao.chapters(mangaId).sortedWith(compareBy({ rank[it.id] ?: Int.MAX_VALUE }, { it.sortOrder }))
        dao.updateChapters(chapters.mapIndexed { i, c -> c.copy(sortOrder = i) }.filterIndexed { i, c -> chapters[i].sortOrder != c.sortOrder })
    }

    /** Page order as the user dragged it: [orderedIds] are the chapter's page ids, first to last. */
    suspend fun reorderPages(chapterId: Long, orderedIds: List<Long>) = db.withTransaction {
        val rank = orderedIds.withIndex().associate { (i, id) -> id to i }
        val pages = dao.pages(chapterId).sortedWith(compareBy({ rank[it.id] ?: Int.MAX_VALUE }, { it.index }))
        dao.updatePages(pages.mapIndexed { i, p -> p.copy(index = i) }.filterIndexed { i, p -> pages[i].index != p.index })
        pruneSeams(chapterId)
    }

    /**
     * Forgets the units whose two pages are no longer neighbours.
     *
     * A unit is a line about one join, so a page dragged away from the page it was cut against leaves the line with
     * nowhere to be drawn: kept, it would be set on the edge of a page it was never measured on. Only the units that lost
     * their join go - a chapter reordered somewhere else keeps every unit it had.
     */
    private suspend fun pruneSeams(chapterId: Long) {
        val next = pageList(chapterId).zipWithNext().associate { (a, b) -> a.id to b.id }
        val stale = seamDao.forChapter(chapterId).filter { next[it.hostPageId] != it.belowPageId }
        if (stale.isEmpty()) return
        RunLog.add("seam: ${stale.size} unit(s) lost their join in chapter $chapterId")
        forgetSeams(stale)
    }

    /** Moves pages to the end of another chapter, in their current order; the chapters they left are renumbered. */
    suspend fun movePages(pageIds: Collection<Long>, toChapterId: Long) = db.withTransaction {
        val pages = dao.pagesById(pageIds.toList()).filter { it.chapterId != toChapterId }
            .sortedWith(compareBy({ it.chapterId }, { it.index }))
        if (pages.isEmpty()) return@withTransaction
        val start = dao.nextPageIndex(toChapterId)
        dao.updatePages(pages.mapIndexed { i, p -> p.copy(chapterId = toChapterId, index = start + i) })
        pages.map { it.chapterId }.distinct().forEach { renumberPages(it) }
        // Both ends: the chapters the pages left, and the one they landed in.
        (pages.map { it.chapterId } + toChapterId).distinct().forEach { pruneSeams(it) }
    }

    /** Moves a chapter to the end of another manga. */
    suspend fun moveChapter(chapterId: Long, toMangaId: Long) = db.withTransaction {
        val chapter = dao.chapter(chapterId) ?: return@withTransaction
        if (chapter.mangaId == toMangaId) return@withTransaction
        dao.updateChapter(chapter.copy(mangaId = toMangaId, sortOrder = dao.nextChapterOrder(toMangaId)))
        renumberChapters(chapter.mangaId)
    }

    suspend fun pageList(chapterId: Long): List<StudioPage> = dao.pages(chapterId)

    /** Every failed page of a series, in the series' own order: what its screen counts and acts on. */
    fun failedPages(mangaId: Long): Flow<List<FailedPageRow>> = dao.observeFailedPages(mangaId)
    suspend fun getPage(id: Long): StudioPage? = dao.page(id)
    fun bubbles(pageId: Long): Flow<List<Bubble>> = dao.observeBubbles(pageId)
    suspend fun bubbleList(pageId: Long): List<Bubble> = dao.bubbles(pageId)

    /** Every bubble of these pages in one query, each page's own in its reading order. */
    suspend fun bubblesOfPages(pageIds: Collection<Long>): List<Bubble> =
        if (pageIds.isEmpty()) emptyList() else dao.bubblesOfPages(pageIds.toList())

    /** One bubble by its own id: what a save uses when the page it was typed on is no longer the page on screen. */
    suspend fun bubble(id: Long): Bubble? = dao.bubble(id)
    suspend fun updatePage(page: StudioPage) = dao.updatePage(page)

    /**
     * Records that a run left [pageId] failed, and counts it.
     *
     * The count is the page's own history of failing, not of any one press: a page tried again and failed again has two.
     * A page whose translation is saved clears both ([saveChapterTranslationStep]), so the count only ever describes the
     * failures since the page last worked.
     */
    suspend fun recordPageFailure(pageId: Long, reason: String) = dao.markPageFailed(pageId, reason)

    /**
     * Takes one page's failure off and puts [stage] back: a page that was unfinished for a join the chapter then found
     * nothing legible in is finished, and says so rather than staying in the unfinished pages for a unit that left.
     *
     * The stages and the counters are the ones a page that worked gets ([saveChapterTranslationStep]): a translation puts
     * READ back with it, and the failures behind it go, because a page that is finished has none.
     */
    suspend fun clearPageFailure(pageId: Long, stage: StudioStage) = db.withTransaction {
        val page = dao.page(pageId) ?: return@withTransaction
        val stages = if (stage == StudioStage.TRANSLATED) page.stages + StudioStage.TRANSLATED + StudioStage.READ
        else page.stages + stage
        dao.updatePage(page.copy(stages = stages, failed = null, attempts = 0))
    }

    /**
     * Takes [stages] (and any failure) off every page of [chapterId] at once, in one transaction: a Translate again
     * marks the whole chapter to be done again before it starts, so a run cut short carries the redo on.
     */
    suspend fun clearStages(chapterId: Long, stages: Set<StudioStage>) = db.withTransaction {
        dao.pages(chapterId).forEach { dao.updatePage(it.copy(stages = it.stages - stages, failed = null)) }
    }
    suspend fun updateBubble(bubble: Bubble) = db.withTransaction {
        val before = dao.bubble(bubble.id) ?: return@withTransaction
        dao.updateBubble(bubble)
        if (before.replacesSfxArt != bubble.replacesSfxArt) {
            dao.page(bubble.pageId)?.let { page ->
                dao.updatePage(page.copy(stages = StageRules.afterCleanInputChange(page.stages)))
            }
        }
    }
    suspend fun addBubble(bubble: Bubble): Long = dao.insertBubbles(listOf(bubble.copy(id = 0))).single()
    /** Undo/redo restores the same editor identity. An ordinary add still allocates a fresh key. */
    suspend fun restoreBubble(bubble: Bubble) {
        require(bubble.id > 0)
        dao.insertBubbles(listOf(bubble))
    }
    suspend fun deleteBubble(bubble: Bubble) = dao.deleteBubble(bubble)

    /**
     * A page's new detection: its bubbles are replaced by [bubbles], except the ones the user dismissed (kept, so a
     * re-detect does not bring a false detection back), and the page row saved, in one transaction.
     */
    suspend fun saveDetection(page: StudioPage, bubbles: List<Bubble>) = db.withTransaction {
        val ignored = dao.bubbles(page.id).filter { it.ignored }
        dao.deleteBubbles(page.id)
        dao.insertBubbles(ignored.map { it.copy(id = 0) } + bubbles.map { it.copy(id = 0, pageId = page.id) })
        dao.updatePage(page)
    }

    /** A page's translation: its bubbles' new texts and the page row, in one transaction. */
    suspend fun saveTranslation(page: StudioPage, bubbles: List<Bubble>) = db.withTransaction {
        val changed = bubbles.any { b -> dao.bubble(b.id)?.replacesSfxArt != b.replacesSfxArt }
        bubbles.forEach { dao.updateBubble(it) }
        dao.updatePage(if (changed) page.copy(stages = StageRules.afterCleanInputChange(page.stages)) else page)
    }

    /** Do not let an outline computed off-thread replace a later hand edit. */
    suspend fun applyTracedBalloon(id: Long, input: List<Pt>, outline: List<Pt>) = db.withTransaction {
        val current = dao.bubble(id) ?: return@withTransaction
        if (current.polygon == input && current.region?.preserveStudioPolygon == false) {
            dao.updateBubble(current.copy(polygon = outline))
        }
    }

    /**
     * This bubble's box was traced and nothing better than the box came out: the shape is kept as it is and tagged, so
     * the page is not cleaned again on every open for a balloon that will never trace. Same guard as
     * [applyTracedBalloon]: an outline or a shape someone changed meanwhile wins.
     */
    suspend fun markBalloonTraced(id: Long, input: List<Pt>) = db.withTransaction {
        val current = dao.bubble(id) ?: return@withTransaction
        val region = current.region ?: return@withTransaction
        if (current.polygon == input && !region.preserveStudioPolygon) {
            dao.updateBubble(current.copy(region = region.copy(preserveStudioPolygon = true)))
        }
    }

    /** A clean image made from an older SFX replacement set must not be marked current. */
    suspend fun markCleanIfSfxUnchanged(pageId: Long, replacedEffects: Set<Long>): Boolean = db.withTransaction {
        val page = dao.page(pageId) ?: return@withTransaction true
        val latest = dao.bubbles(pageId).filter { it.replacesSfxArt }.map { it.id }.toSet()
        if (latest != replacedEffects) return@withTransaction false
        dao.updatePage(page.copy(stages = page.stages + StudioStage.CLEANED))
        true
    }

    /** Applies only translated fields, preserving the latest layout and styling for the same text input. */
    suspend fun applyBubbleRetranslation(before: Bubble, after: Bubble, stillWanted: () -> Boolean): Pair<Bubble, Bubble>? =
        db.withTransaction {
            val latest = dao.bubble(before.id)?.takeUnless { it.ignored } ?: return@withTransaction null
            if (latest.sourceText != before.sourceText || latest.translatedText != before.translatedText || !stillWanted()) {
                return@withTransaction null
            }
            val saved = latest.copy(
                sourceText = after.sourceText,
                translatedText = after.translatedText,
                region = if (latest.region == before.region) after.region else latest.region,
                sourceFromCrop = if (latest.sourceFromCrop == before.sourceFromCrop) after.sourceFromCrop else latest.sourceFromCrop,
            )
            updateBubble(saved)
            latest to saved
        }

    /** Compare and write in the same transaction: a hand edit made while the engine was open always wins. */
    suspend fun saveChapterTranslationStep(pageId: Long, stage: StudioStage, changes: List<Pair<Bubble, Bubble>>): List<Bubble> =
        db.withTransaction {
            val page = dao.page(pageId) ?: return@withTransaction emptyList()
            val current = dao.bubbles(pageId).associateByTo(linkedMapOf()) { it.id }
            var needsClean = false
            for ((before, after) in changes) {
                if (current[before.id] == before) {
                    if (before.replacesSfxArt != after.replacesSfxArt) needsClean = true
                    dao.updateBubble(after)
                    current[after.id] = after
                }
            }
            val stages = if (stage == StudioStage.TRANSLATED) page.stages + StudioStage.TRANSLATED + StudioStage.READ else page.stages + stage
            // A page that worked has nothing failed about it and no failures behind it: both go with the stage.
            dao.updatePage(
                page.copy(
                    stages = if (needsClean) StageRules.afterCleanInputChange(stages) else stages,
                    failed = null,
                    attempts = 0,
                ),
            )
            current.values.toList()
        }

    /** Deletes page directories left by an import that never finished (the app was killed mid-way). */
    suspend fun sweepOrphanFiles(): Int {
        // Nothing is swept unless the library is known to be open. The rows are the only record of which directories
        // are the user's, so without them every one of them looks like a killed import's leftover, and this is the call
        // that turned a version mistake into deleted art. A state that has not been settled yet (null, while the start's
        // check runs) is not "open" either: the sweep waits, and the Studio screen is not reachable until it has.
        if (health != null && health.state.value != DatabaseGate.State.OK) return 0
        val known = dao.allPageFiles().map { it.substringBeforeLast('/') }.toSet()
        return withContext(Dispatchers.IO) { files.sweepOrphans(known) }
    }

    private suspend fun renumberPages(chapterId: Long) {
        val pages = dao.pages(chapterId)
        dao.updatePages(pages.mapIndexedNotNull { i, p -> if (p.index != i) p.copy(index = i) else null })
    }

    private suspend fun renumberChapters(mangaId: Long) {
        val chapters = dao.chapters(mangaId)
        dao.updateChapters(chapters.mapIndexedNotNull { i, c -> if (c.sortOrder != i) c.copy(sortOrder = i) else null })
    }

    // ---- the trash ---------------------------------------------------------------------------------

    private val trash = StudioTrash(files)
    /** One delete, restore or sweep at a time: the index is a file, and two writers would lose one's line. */
    private val trashLock = Mutex()
    private val _trashEntries = MutableStateFlow<List<TrashEntry>>(emptyList())

    /** What the trash holds, oldest first. Filled by [refreshTrash]; every change keeps it current. */
    val trashEntries: StateFlow<List<TrashEntry>> = _trashEntries.asStateFlow()
    private val _lastSweep = MutableStateFlow(TrashSweep())

    /** What the last sweep removed and why, so the screen can say it instead of the items just vanishing. */
    val lastSweep: StateFlow<TrashSweep> = _lastSweep.asStateFlow()

    suspend fun refreshTrash(): List<TrashEntry> = withContext(Dispatchers.IO) {
        trash.load().also { _trashEntries.value = it }
    }

    /**
     * Applies the trash's limits, oldest first: an entry that has been there fifteen days goes, and the oldest go until
     * the whole trash is under a gigabyte. Also drops files left by a delete that was interrupted before its index line
     * landed. Returns what it removed, and why.
     */
    suspend fun sweepTrash(now: Long = System.currentTimeMillis()): TrashSweep = trashLock.withLock {
        withContext(Dispatchers.IO) {
            // An index that cannot be read is not an empty trash: every directory under `trash/` would look like the
            // leftover of a delete whose index line never landed, and be deleted. Nothing is touched instead, and the
            // sweep says why - to its caller, and to whoever is watching [lastSweep], which is how the trash screen
            // hears it. Answering only the caller left the one thing the sweep had to say unsaid on the screen.
            val index = trash.loadOrNull()
            // The index file is there and cannot be read: its lines were written and lost, and every directory would
            // look unclaimed. Nothing is touched, and the screen is told why.
            if (index == null && trash.hasIndex()) return@withContext TrashSweep(unreadable = true).also { _lastSweep.value = it }
            // No index file at all: the trash is its directories. They are healed into the index below rather than read
            // as "nothing is claimed" - which is what once let one sweep delete every series waiting here - and a trash
            // left in that state by a delete whose line never landed stops being stuck forever.
            // A directory that holds its rows is an entry whose index line never landed, and it goes back into the index
            // before the limits are applied: a delete that could not write its line is not a delete that was undone, and
            // the sweep that took its directory would take the only copy of those pages.
            val known = index.orEmpty()
            val adopted = trash.recoverable(known, now).mapNotNull { id -> trash.readSnapshot(id)?.let { trashEntryOf(id, it) } }
            val (keepMs, capBytes) = trashLimits()
            val (kept, due) = trash.sweep((known + adopted).sortedBy { it.deletedAt }, now, keepMs, capBytes)
            // A limit says an entry is due, not that it is gone. The removal answers whether the directory actually
            // went - a folder another app holds open, a card that turned read-only - and an entry whose directory
            // survives stays in the index: dropping its line made the trash say it had removed something that was
            // still on the phone, and left the directory for the orphan pass to take as a leftover.
            var stuck = 0
            val gone = mutableListOf<String>()
            for (e in due.removed) {
                if (trash.delete(e.id)) gone += e.id else stuck++
            }
            val stillListed = kept + due.removed.filter { it.id !in gone }
            // The index that lists what is kept lands before a single orphan goes: if it could not be written, the
            // entries it would have named are still only described by their directories, and deleting those would
            // delete the trash itself.
            val saved = trash.save(stillListed)
            if (saved) {
                for (id in trash.orphans(kept)) {
                    if (!trash.delete(id)) stuck++
                }
            }
            val sweep = due.copy(filesStuck = stuck, indexNotWritten = !saved)
            _trashEntries.value = stillListed
            _lastSweep.value = sweep
            sweep
        }
    }

    /**
     * Puts [id] back where it came from. A series comes back as a new series with its chapters, pages, lettering and
     * cover; a chapter comes back at the end of its series; pages come back into their chapter near where they were.
     * The entry stays in the trash unless the restore finished, so a refused one can still be restored later.
     */
    suspend fun restoreTrashEntry(id: String): TrashRestore = trashLock.withLock {
        withContext(Dispatchers.IO) {
            val entry = trash.load().firstOrNull { it.id == id } ?: return@withContext TrashRestore.SNAPSHOT_GONE
            val snapshot = trash.readSnapshot(id) ?: return@withContext TrashRestore.SNAPSHOT_GONE
            // A partial permanent delete can leave rows.json and a page directory even after removing its original.
            // Refuse before moving anything or writing rows that would point to missing art.
            val trashDir = files.trashDir(id)
            if (snapshot.chapters.any { c -> c.pages.any { !File(trashDir, it.page.file).isFile } }) {
                return@withContext TrashRestore.PAGE_FILES_GONE
            }
            val result = when (entry.kind) {
                TrashKind.MANGA -> restoreSeries(entry, snapshot)
                TrashKind.CHAPTER, TrashKind.PAGES -> restoreIntoChapter(entry, snapshot)
            }
            if (result == TrashRestore.DONE) {
                trash.delete(id)
                val left = trash.load().filterNot { it.id == id }
                trash.save(left)
                _trashEntries.value = left
            }
            result
        }
    }

    /** Destroys one entry for good: its files and the rows it was holding. */
    suspend fun deleteTrashEntry(id: String) = trashLock.withLock {
        withContext(Dispatchers.IO) {
            // With an unreadable index there is no list to take this entry out of, and writing one built from the
            // empty read would drop every other entry's line - which the next sweep turns into deleted files.
            val index = trash.loadOrNull() ?: return@withContext TrashDelete.INDEX_UNREADABLE
            // Keep a directory that could not be removed indexed, rather than handing it to the orphan sweep.
            if (!trash.delete(id)) return@withContext TrashDelete.FILES_STUCK
            val left = index.filterNot { it.id == id }
            if (!trash.save(left)) return@withContext TrashDelete.INDEX_NOT_WRITTEN
            _trashEntries.value = left
            TrashDelete.DONE
        }
    }

    /**
     * Destroys everything in the trash, and answers what actually happened.
     *
     * With an unreadable index nothing is destroyed and the screen is told why. The directories on disk are then the
     * only copy of what is in the trash, and every one of them looks unclaimed: [deleteTrashEntry] already refuses in
     * that state, and this is the same refusal for the button that would otherwise take all of them in one go.
     *
     * The other two answers are the ones this button used to swallow. A directory whose files would not go is still on
     * disk, so it stays in the index and the screen says the trash is not empty rather than "Nothing in the trash" over
     * a folder that is still there; and a list that could not be saved says so instead of the button answering with an
     * empty trash it did not empty. Both are the same answers [deleteTrashEntry] gives one entry at a time.
     */
    suspend fun emptyTrash(): TrashDelete = trashLock.withLock {
        withContext(Dispatchers.IO) {
            val index = trash.loadOrNull()
            // A file that is there and unreadable is still a refusal: the directories are the only copy of what its
            // lines named. No file at all is not that state, and the button below destroys the directories anyway.
            if (index == null && trash.hasIndex()) {
                _lastSweep.value = TrashSweep(unreadable = true)
                return@withContext TrashDelete.INDEX_UNREADABLE
            }
            // What would not go is what is left: kept, not dropped, because the list is the only thing that names those
            // directories and an index without them would hand them to the next sweep as the leftovers of a delete.
            val stuck = index.orEmpty().filterNot { trash.delete(it.id) }
            // Every directory, claimed by the index or not: this is the button that destroys the trash, so what a lost
            // index line left behind goes with it rather than being adopted back into a trash he just emptied. It waits
            // for no grace period: a directory the sweep's hour would leave behind is an "Empty trash" that emptied
            // nothing, and the one thing this button must never do is answer with a trash that still holds something.
            val loose = trash.unclaimed(emptyList(), graceMs = 0).count { !trash.delete(it) }
            val saved = trash.save(stuck)
            _trashEntries.value = stuck
            // A list that did not land while files are stuck: the notice names the files, so the card names the list.
            if (stuck.isNotEmpty() && !saved) _lastSweep.value = TrashSweep(indexNotWritten = true)
            when {
                stuck.isNotEmpty() || loose > 0 -> TrashDelete.FILES_STUCK
                !saved -> TrashDelete.INDEX_NOT_WRITTEN
                else -> TrashDelete.DONE
            }
        }
    }

    private suspend fun restoreSeries(entry: TrashEntry, snapshot: TrashSnapshot): TrashRestore {
        val manga = snapshot.manga ?: return TrashRestore.SNAPSHOT_GONE
        val now = System.currentTimeMillis()
        val dirs = dirsOf(snapshot)
        // The files come back before a single row is written: a restore that cannot move them then leaves the entry
        // exactly as it was, instead of a series whose pages are still in the trash and whose files the next sweep would
        // take for the leftovers of a killed import.
        val stuck = files.restoreFromTrash(entry.id, dirs)
        if (stuck.isNotEmpty()) {
            files.moveToTrash(entry.id, dirs - stuck.toSet())
            return TrashRestore.FILES_STUCK
        }
        val mangaId = try {
            db.withTransaction {
                val newId = dao.insertManga(manga.copy(id = 0, createdAt = manga.createdAt.takeIf { it > 0 } ?: now))
                for (c in snapshot.chapters) {
                    val chapterId = dao.insertChapter(c.chapter.copy(id = 0, mangaId = newId))
                    insertPagesAndBubbles(chapterId, c.pages)
                }
                newId
            }
        } catch (e: Throwable) {
            // Nothing was written, so the pages go back where they came from and the entry stays restorable.
            files.moveToTrash(entry.id, dirs)
            throw e
        }
        // One picture, and the only part of a restore that is allowed to fail: the pages are back, so the series is back,
        // and a cover that did not move leaves the first page standing in for it rather than the whole restore undone.
        if (entry.cover) runCatching { files.restoreCover(entry.id, mangaId) }
        return TrashRestore.DONE
    }

    private suspend fun restoreIntoChapter(entry: TrashEntry, snapshot: TrashSnapshot): TrashRestore {
        if (snapshot.chapters.isEmpty()) return TrashRestore.SNAPSHOT_GONE
        if (snapshot.chapters.any { dao.manga(it.chapter.mangaId) == null }) return TrashRestore.SERIES_GONE
        // Pages go back into the chapters they came from, so every one of those has to still be there: putting some
        // back and not others would be a half restore that reports success.
        if (entry.kind == TrashKind.PAGES && snapshot.chapters.any { dao.chapter(it.chapter.id) == null }) {
            return TrashRestore.CHAPTER_GONE
        }
        val dirs = dirsOf(snapshot)
        // The files first, for the same reason a series' are: a restore that cannot move them writes no rows at all, and
        // the entry it could not empty stays whole in the trash.
        val stuck = files.restoreFromTrash(entry.id, dirs)
        if (stuck.isNotEmpty()) {
            files.moveToTrash(entry.id, dirs - stuck.toSet())
            return TrashRestore.FILES_STUCK
        }
        val restored = mutableListOf<Long>()
        try {
            db.withTransaction {
                for (c in snapshot.chapters) {
                    val chapterId = if (entry.kind == TrashKind.CHAPTER) {
                        dao.insertChapter(c.chapter.copy(id = 0, sortOrder = dao.nextChapterOrder(c.chapter.mangaId)))
                    } else {
                        requireNotNull(dao.chapter(c.chapter.id)).id
                    }
                    insertPagesAndBubbles(chapterId, c.pages)
                    restored += chapterId
                }
            }
        } catch (e: Throwable) {
            files.moveToTrash(entry.id, dirs)
            throw e
        }
        if (entry.kind == TrashKind.PAGES) restored.forEach { renumberPages(it) }
        return TrashRestore.DONE
    }

    /** The page directories a snapshot's rows point at: what a restore has to bring back before it can write a row. */
    private fun dirsOf(snapshot: TrashSnapshot): List<String> =
        snapshot.chapters.flatMap { c -> c.pages.map { it.page.dir } }.distinct()

    /** Saves a deleted page's rows under a restored chapter, lettering and all. */
    private suspend fun insertPagesAndBubbles(chapterId: Long, pages: List<TrashedPage>) {
        if (pages.isEmpty()) return
        val ids = dao.insertPages(pages.map { it.page.copy(id = 0, chapterId = chapterId) })
        val bubbles = pages.flatMapIndexed { i, p -> p.bubbles.map { b -> b.copy(id = 0, pageId = ids[i]) } }
        if (bubbles.isNotEmpty()) dao.insertBubbles(bubbles)
    }

    /** Writes the index, applies the limits, and publishes what the trash now holds. */
    private suspend fun settle(index: List<TrashEntry>) = withContext(Dispatchers.IO) {
        val (keepMs, capBytes) = trashLimits()
        val (kept, sweep) = trash.sweep(index.sortedBy { it.deletedAt }, System.currentTimeMillis(), keepMs, capBytes)
        for (e in sweep.removed) trash.delete(e.id)
        // The index is the only thing that says a delete's files are the trash's. Written not at all, the entry this
        // delete just made looks exactly like the leftover of a delete that died there, and a later sweep takes the only
        // copy of the art. A write that did not land stops here, and the screen shows what the disk really holds.
        if (!trash.save(kept)) {
            _trashEntries.value = trash.load()
            return@withContext
        }
        _trashEntries.value = kept
        if (!sweep.isEmpty) _lastSweep.value = sweep
    }

    /**
     * The entry a trash directory's own rows describe, for one whose index line never landed.
     *
     * Everything is read from the directory: the rows say what was deleted, its files say what it takes, and whether the
     * chapter they came from is still in the library says which kind of delete it was - the pages of a chapter that is
     * still there, or a chapter that went with them. A series carries its own rows; a chapter does not carry the series'
     * title, so it is asked of the library.
     */
    private suspend fun trashEntryOf(id: String, snapshot: TrashSnapshot): TrashEntry {
        val chapters = snapshot.chapters
        val first = chapters.firstOrNull()?.chapter
        val manga = snapshot.manga
        val kind = when {
            manga != null -> TrashKind.MANGA
            first != null && dao.chapter(first.id) != null -> TrashKind.PAGES
            else -> TrashKind.CHAPTER
        }
        val named = if (kind == TrashKind.MANGA) null else first
        return TrashEntry(
            id = id,
            kind = kind,
            title = manga?.title ?: named?.let { dao.manga(it.mangaId)?.title }.orEmpty(),
            number = named?.number,
            chapterTitle = named?.title.orEmpty(),
            deletedAt = trash.dirTime(id).takeIf { it > 0 } ?: System.currentTimeMillis(),
            bytes = files.trashBytes(id),
            pages = chapters.sumOf { it.pages.size },
            chapters = chapters.size,
            dirs = chapters.flatMap { c -> c.pages.map { it.page.dir } }.distinct(),
            cover = trash.coverInTrash(id),
        )
    }

    private fun newTrashId(): String = UUID.randomUUID().toString().replace("-", "")

    /**
     * The trash's limits as Settings › Studio has them: how long an entry may stay, and how much the whole trash may
     * hold. Read at the moment of each sweep rather than remembered, so a number he changes applies to the next delete
     * and the next visit to the trash screen, not to the next start of the app.
     */
    private suspend fun trashLimits(): Pair<Long, Long> {
        val s = settings?.current() ?: Settings()
        return (s.trashDays.coerceAtLeast(1) * TRASH_DAY_MS) to (s.trashCapMb.coerceAtLeast(1) * TRASH_MB)
    }

    /**
     * Removes page directories outright, with nothing kept: the files of a chapter whose rows are already gone. Every
     * other delete here goes through the trash; this is the one that does not, and only a delete for good uses it.
     */
    private suspend fun deleteFiles(pages: List<StudioPage>) = withContext(Dispatchers.IO) {
        pages.forEach { files.deletePageDir(it.dir) }
    }
}

/**
 * A delete that did not happen: its page folders could not all be moved into the trash, or the trash's index could not
 * be read ([unreadable]).
 *
 * Nothing was deleted either way: the rows are where they were, whatever had already moved was put back, and the
 * unreadable case refuses before a folder moves. The screen says so, because finishing a delete with the files left
 * behind is a series the app destroys on its next sweep of orphans.
 */
class StudioDeleteRefused(val dirs: List<String>, val unreadable: Boolean = false) :
    Exception(
        if (unreadable) "the trash index could not be read"
        else "${dirs.size} page folders could not be moved into the trash",
    )
