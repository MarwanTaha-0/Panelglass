package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.data.db.FailedPageRow
import com.smnexstudio.panelglass.core.data.db.UnfinishedSeamRow
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StudioIgnoredPages
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One page a run left unfinished, with what the sheet needs to show it and to name it: its chapter, its place in it, and
 * its image for the thumbnail.
 */
data class UnfinishedPage(
    val chapterId: Long,
    val pageId: Long,
    /** The chapter's printed number, or null when it has none and goes by its title. */
    val chapterNumber: Float? = null,
    val chapterTitle: String = "",
    /** 0-based place in the chapter; the sheet draws it 1-based, as the chapter screen does. */
    val index: Int = 0,
    /** The page's image, relative to the Studio root. */
    val file: String = "",
    /**
     * How many runs have left this page failed. Two or more is a page that failed again after being tried again, which
     * the sheet says under its name.
     */
    val attempts: Int = 0,
    /** The chapter's place in the series: the order a list of chapters follows, units included. */
    val chapterSort: Int = 0,
) {
    /** The chapter as the sheet names it: its number when it has one, its title otherwise. */
    val chapterLabel: String get() = chapterNumber?.let { com.smnexstudio.panelglass.core.model.Chapter.formatNumber(it) } ?: chapterTitle
}

/**
 * One seam unit a run left without a line, with the chapter and the two pages it joins.
 *
 * A unit is not a page: it has no place of its own in the chapter, so the list names it by the pair it sits between, and
 * its thumbnail is the host page's image because that is where the element was cut.
 */
data class UnfinishedSeam(
    val chapterId: Long,
    val hostPageId: Long,
    val unitId: String,
    val chapterNumber: Float? = null,
    val chapterTitle: String = "",
    /** 0-based places of the two pages; the list draws them 1-based, as the chapter screen does. */
    val aboveIndex: Int = 0,
    val belowIndex: Int = 0,
    val file: String = "",
    /** How many runs have left this unit without a line: two or more is a unit that failed again after a retry. */
    val attempts: Int = 0,
    /** The chapter's place in the series: the order a list of chapters follows, units included. */
    val chapterSort: Int = 0,
) {
    /** The chapter as the list names it: its number when it has one, its title otherwise. */
    val chapterLabel: String get() = chapterNumber?.let { com.smnexstudio.panelglass.core.model.Chapter.formatNumber(it) } ?: chapterTitle

    /**
     * What a tick on this unit is kept by: its host page and its own id.
     *
     * A unit is not a page, so it has no id of its own in the list's selection: the pair is what says which join he
     * ticked, and it is the pair a row is stored by.
     */
    val pickKey: String get() = "$hostPageId:$unitId"
}

/**
 * Whether accepting pages needs a run of its own.
 *
 * A chapter whose run is still going needs none: the run reads the accepted pages again before it decides how the chapter
 * ended, so the page he accepted stops being a failed page and the chapter finishes and is written. A chapter whose run
 * has ended needs one - that run is what writes a finished chapter - and it is one run, because its pages already carry
 * their stages.
 */
internal fun needsRunAfterIgnore(runActive: Boolean): Boolean = !runActive

/**
 * The ticked pages that are still unfinished.
 *
 * A page that translated on a later run, or that he accepted, is not a failed page any more: it leaves the sheet, and
 * it leaves the selection with it, so no action is ever about a page the sheet no longer shows. Silent by design - the
 * list he comes back to already says the page is done.
 */
fun pickedStillUnfinished(picked: Set<Long>, pages: List<UnfinishedPage>): Set<Long> {
    if (picked.isEmpty()) return picked
    val live = pages.mapTo(hashSetOf()) { it.pageId }
    return if (picked.all { it in live }) picked else picked.filterTo(linkedSetOf()) { it in live }
}

/**
 * The pages a series left unfinished, chapter by chapter, in the series' own order.
 *
 * A page he has accepted as it is is not in here: accepting a page is his answer about it, so it is not a page that did
 * not finish and not a page to try again. [chapters] is what a batch is started with, which is why the order matters.
 */
data class SeriesFailures(
    val pages: List<UnfinishedPage> = emptyList(),
    /** The units that have no line, which are unfinished items of their own: a unit is not a page and is not retried
     * with one, so the list shows them and the count includes them, but a batch is still built from [pages]. */
    val units: List<UnfinishedSeam> = emptyList(),
) {
    /** How many unfinished items the series has, across every chapter: pages and units together. */
    val count: Int get() = pages.size + units.size

    /** The chapters that still hold an unfinished page, in the series' order. */
    val chapters: List<Long> get() = pages.map { it.chapterId }.distinct()

    /** The pages grouped by chapter, in the order they arrive: what the sheet lists under each chapter's name. */
    val byChapter: List<Pair<Long, List<UnfinishedPage>>> get() = pages.groupBy { it.chapterId }.toList()

    val isEmpty: Boolean get() = pages.isEmpty() && units.isEmpty()

    /** The units grouped by chapter, in the order they arrive: what the list shows under each chapter's name. */
    val unitsByChapter: List<Pair<Long, List<UnfinishedSeam>>> get() = units.groupBy { it.chapterId }.toList()

    /**
     * Every chapter with something unfinished, in the series' own order - pages and units alike.
     *
     * A chapter whose only unfinished item is a unit is still a chapter in this list. Reading the chapters off the pages
     * alone left that chapter out of the sheet entirely, so a unit with no line could keep a chapter back and never be
     * shown as the reason.
     */
    val chapterOrder: List<Long> get() = (
        pages.map { it.chapterId to it.chapterSort } + units.map { it.chapterId to it.chapterSort }
        ).distinctBy { it.first }.sortedBy { it.second }.map { it.first }

    /** The pages of [chapterId], which is what a batch about that chapter is given when only some are wanted. */
    fun of(chapterId: Long): Set<Long> = pages.filter { it.chapterId == chapterId }.mapTo(linkedSetOf()) { it.pageId }

    /** The chapters and pages of [selected], as the batch takes a selection: one entry per chapter, in series order. */
    fun selection(selected: Set<Long>): Map<Long, Set<Long>> {
        val byChapter = LinkedHashMap<Long, LinkedHashSet<Long>>()
        for (page in pages) {
            if (page.pageId in selected) byChapter.getOrPut(page.chapterId) { LinkedHashSet() } += page.pageId
        }
        return byChapter
    }
}

/**
 * What the series' unfinished pages are: every page a run left unfinished, minus the ones he accepted, chapter by
 * chapter in the series' order (the query sorts by chapter then by page, and this keeps that order).
 */
fun seriesFailures(
    rows: List<FailedPageRow>,
    seams: List<UnfinishedSeamRow> = emptyList(),
    ignored: StudioIgnoredPages,
): SeriesFailures {
    val pages = rows.mapNotNull { row ->
        if (row.pageId in ignored.of(row.chapterId)) return@mapNotNull null
        UnfinishedPage(
            chapterId = row.chapterId, pageId = row.pageId, chapterNumber = row.chapterNumber,
            chapterTitle = row.chapterTitle, index = row.pageIndex, file = row.file, attempts = row.attempts,
            chapterSort = row.chapterSort,
        )
    }
    // A unit on a page he accepted is answered with the page: the page will not be read again, so the unit can never get
    // its line, and the export would carry the join with nothing in this list saying so.
    val units = seams.mapNotNull { row ->
        if (row.hostPageId in ignored.of(row.chapterId)) return@mapNotNull null
        UnfinishedSeam(
            chapterId = row.chapterId, hostPageId = row.hostPageId, unitId = row.unitId, chapterNumber = row.chapterNumber,
            chapterTitle = row.chapterTitle, aboveIndex = row.hostIndex, belowIndex = row.belowIndex,
            file = row.hostFile, attempts = row.attempts, chapterSort = row.chapterSort,
        )
    }
    return SeriesFailures(pages, units)
}

/**
 * The two things the series' unfinished pages can be answered with, from the series screen's bar and its sheet.
 *
 * Both go through the batch ([StudioBatchRunner.retry], [StudioBatchRunner.retryPages]), not the chapter screen's own
 * run: a batch is what carries the run service, the notification and the progress, so a press here keeps going when he
 * leaves the app, and a batch is also what writes a finished chapter into the save folder. A page that worked is never
 * paid for a second time: the batch runs a chapter's pages that carry no translation and are not accepted, and a
 * selection narrows that further.
 */
@Singleton
class SeriesFailureActions @Inject constructor(
    private val repo: StudioRepository,
    private val settings: SettingsRepository,
    private val runner: StudioBatchRunner,
    /** A unit's retry is the translator's own solo call, not a batch: the batch runs pages. */
    private val translator: StudioTranslator,
) {
    /**
     * The batch's own entry point, behind a field so a test can see what a press asked for without running a batch.
     * [pageTargets] is empty for "the whole chapters", and names the pages per chapter for a selection.
     */
    /**
     * Whether a chapter's run is still going, behind a field so a test can answer it without starting one.
     *
     * The batch that is driving a chapter is the one whose run is going: a chapter started by hand is answered by the
     * chapter screen's own [needsRunAfterIgnore].
     */
    internal var chapterRunning: (Long) -> Boolean = { chapterId ->
        runner.queue.value?.let { q ->
            q.items.getOrNull(q.current)?.takeIf { it.status == BatchStatus.RUNNING }?.chapterId
        } == chapterId
    }

    internal var startBatch: (List<Long>, Map<Long, Set<Long>>) -> Unit = { chapters, pageTargets ->
        // now = true: a press on a page runs as soon as the running batch reaches its next page boundary, instead of
        // waiting its turn behind a batch of sixty chapters.
        //
        // One launch, whatever it carries: whole chapters and page selections in the same press are one queue entry, so a
        // press can never stop the batch it started itself.
        runner.retryBoth(chapters, pageTargets, now = true)
    }

    /**
     * A unit's own solo ask, behind a field so a test can answer it without an engine: a unit that comes back with a line
     * is what makes its chapter writable, and that is a state a press has to be tested in.
     */
    internal var askUnit: suspend (hostPageId: Long, unitId: String) -> Boolean = { host, unit ->
        translator.retryUnit(host, unit)
    }

    /**
     * The series' unfinished pages and units as they change: a page that translates, or one he accepts, leaves this list,
     * and so does a unit that gets its line.
     */
    fun failures(mangaId: Long): Flow<SeriesFailures> =
        combine(
            repo.failedPages(mangaId), repo.unfinishedSeamsOf(mangaId), settings.studioIgnoredPagesFlow(),
        ) { rows, seams, ignored ->
            seriesFailures(rows, seams, ignored)
        }

    /**
     * One unit's own retry: a solo call for that unit, never a batch.
     *
     * A unit is not a page, and the batch runs pages: queuing the chapter for it would pay for every page again to ask
     * about one line. This is the same call the unit's row on the chapter screen makes.
     */
    suspend fun retryUnit(seam: UnfinishedSeam): Boolean {
        RunLog.add("series retry unit: ${seam.unitId}")
        val line = translator.retryUnit(seam.hostPageId, seam.unitId)
        // The chapter it belongs to is written once nothing else in it is unfinished: the unit's line is an answer about
        // that chapter, and a chapter left in the Studio unwritten is one he cannot read.
        if (line && repo.chapterIsClear(seam.chapterId) && needsRunAfterIgnore(chapterRunning(seam.chapterId))) {
            startBatch(listOf(seam.chapterId), emptyMap())
        }
        return line
    }

    /**
     * He accepts one unit as it is: it leaves the list and the export draws nothing across that join.
     *
     * When it was the last thing unfinished in its chapter, the chapter is written - the same call the unit's own retry
     * makes here, and the same one an accepted page gets.
     */
    suspend fun acceptUnit(seam: UnfinishedSeam) {
        val row = repo.seamRow(seam.hostPageId, seam.unitId) ?: return
        repo.acceptSeam(row.id)
        RunLog.add("series ignore unit: ${seam.unitId}")
        if (repo.chapterIsClear(seam.chapterId) && needsRunAfterIgnore(chapterRunning(seam.chapterId))) {
            startBatch(listOf(seam.chapterId), emptyMap())
        }
    }

    /**
     * The sheet's one press for "not wanted": the ticked pages are accepted, the ticked units are answered, and only
     * then are their chapters queued - one run per chapter, started after every answer has landed.
     *
     * Two presses were two launches, so the page answer and the unit answer raced each other and each started a batch of
     * its own: a chapter could be queued while a unit in it was still unanswered, or queued twice. Returns how many
     * answers landed - pages and units together.
     */
    suspend fun ignoreAll(failures: SeriesFailures, units: List<UnfinishedSeam>, selected: Set<Long>? = null): Int {
        val wanted = failures.selection(selected ?: failures.pages.mapTo(linkedSetOf()) { it.pageId })
        val pageChapters = wanted.keys.toSet()
        var pages = 0
        wanted.forEach { (chapterId, pageIds) ->
            settings.ignoreStudioPages(chapterId, pageIds)
            // A unit on a page he accepted goes with the page: it will never be read again, so it can never be answered.
            repo.acceptSeamsOnPages(pageIds)
            pages += pageIds.size
        }
        val unitChapters = linkedSetOf<Long>()
        var answered = 0
        for (seam in units) {
            val row = repo.seamRow(seam.hostPageId, seam.unitId) ?: continue
            // A unit the page answer already took is not answered twice.
            if (row.ignored || row.accepted) continue
            repo.ignoreSeam(row.id)
            answered++
            unitChapters += seam.chapterId
        }
        if (pages > 0) RunLog.add("series ignore: $pages page(s) in ${pageChapters.size} chapter(s)")
        if (answered > 0) RunLog.add("series ignore units: $answered unit(s) in ${unitChapters.size} chapter(s)")
        val chapters = pageChapters + unitChapters
        if (chapters.isEmpty()) return 0
        settings.dropProblem { it.chapterId in chapters || it.chapterIds.any { id -> id in chapters } }
        // A chapter with an accepted page is run so it can finish and be written; one whose only answers were units is
        // written once nothing else in it is left to answer.
        val toRun = chapters.filter {
            (it in pageChapters || repo.chapterIsClear(it)) && needsRunAfterIgnore(chapterRunning(it))
        }
        if (toRun.isNotEmpty()) startBatch(toRun, emptyMap())
        return pages + answered
    }

    /**
     * The sheet's one press for "try again": every ticked unit is asked on its own, one after another, and then the
     * ticked pages' run is started once.
     *
     * One call at a time is his rule for the device's work: a unit's ask is a solo call, and starting the pages' batch
     * first would have it running beside the unit calls. A chapter whose only ticked work was a unit is written here
     * once it is clear; the chapters with ticked pages are in the batch. Returns pages and units asked together.
     */
    suspend fun retryAll(failures: SeriesFailures, units: List<UnfinishedSeam>, selected: Set<Long>? = null): Int {
        val unitChapters = linkedSetOf<Long>()
        var askedUnits = 0
        for (seam in units) {
            val row = repo.seamRow(seam.hostPageId, seam.unitId) ?: continue
            if (row.ignored || row.accepted) continue
            RunLog.add("series retry unit: ${seam.unitId}")
            if (!askUnit(seam.hostPageId, seam.unitId)) continue
            askedUnits++
            unitChapters += seam.chapterId
        }
        if (askedUnits > 0) RunLog.add("series retry units: $askedUnits unit(s) in ${unitChapters.size} chapter(s)")
        val wanted = failures.selection(selected ?: failures.pages.mapTo(linkedSetOf()) { it.pageId })
        val pages = wanted.values.sumOf { it.size }
        if (pages > 0) RunLog.add("series retry: $pages page(s) in ${wanted.size} chapter(s)")
        // A chapter whose only ticked work was a unit that came back with a line is there to be written; the chapters
        // with ticked pages are queued with those pages. One press, one run, whichever it carries.
        val toWrite = unitChapters.filter {
            it !in wanted.keys && repo.chapterIsClear(it) && needsRunAfterIgnore(chapterRunning(it))
        }
        // A clear chapter has nothing left to ask: the press itself read the unit's line, stored it and cleaned the
        // unit's canvas, so the chapter is written through the batch's own writer instead of being queued. A run would
        // re-read the pages its units join, and a re-read clears the page's later stages - the chapter the user paid for
        // a second time on every retry. A chapter a unit's ask left unfinished is not clear, so it is written by
        // nothing: it stays in the series' list, where his next press asks that one unit again. A run for it would pay
        // for every page to ask about one line, which is the cost this path exists to remove.
        val written = toWrite.filter { runner.writeOnly(it) }
        if (written.isNotEmpty()) {
            RunLog.add("series retry: ${written.size} chapter(s) written without a run")
        }
        val chapters = (wanted.keys + toWrite.filter { it !in written }).toList()
        if (chapters.isEmpty()) return pages + askedUnits
        startBatch(chapters, if (selected == null) emptyMap() else wanted)
        return pages + askedUnits
    }

    /**
     * Tries [failures] again - all of them, or only the pages in [selected] - and nothing else.
     *
     * Only their chapters are queued, in the series' order, and inside them only the pages that still have no
     * translation: a chapter with nothing unfinished is not queued at all, a page that worked is not touched, and a
     * selection leaves the pages he did not tick alone. Returns how many pages that is, for the line the run log keeps.
     */
    suspend fun retry(failures: SeriesFailures, selected: Set<Long>? = null): Int {
        val wanted = failures.selection(selected ?: failures.pages.mapTo(linkedSetOf()) { it.pageId })
        if (wanted.isEmpty()) return 0
        val pages = wanted.values.sumOf { it.size }
        RunLog.add("series retry: $pages page(s) in ${wanted.size} chapter(s)")
        startBatch(wanted.keys.toList(), if (selected == null) emptyMap() else wanted)
        return pages
    }

    /**
     * Accepts [failures] as they are - all of them, or only the pages in [selected] - then runs their chapters once more
     * so they finish and are written with those pages left alone.
     *
     * The problem rows about those chapters go with the same press: a chapter held in the list because of pages that
     * are now accepted would otherwise stay there saying it still cannot be written. Returns how many pages that is.
     */
    suspend fun ignore(failures: SeriesFailures, selected: Set<Long>? = null): Int {
        val wanted = failures.selection(selected ?: failures.pages.mapTo(linkedSetOf()) { it.pageId })
        if (wanted.isEmpty()) return 0
        wanted.forEach { (chapterId, pageIds) ->
            settings.ignoreStudioPages(chapterId, pageIds)
            // A unit on a page he accepted goes with the page: it will never be read again, so it can never be answered.
            repo.acceptSeamsOnPages(pageIds)
        }
        val chapters = wanted.keys.toSet()
        settings.dropProblem { it.chapterId in chapters || it.chapterIds.any { id -> id in chapters } }
        val pages = wanted.values.sumOf { it.size }
        RunLog.add("series ignore: $pages page(s) in ${chapters.size} chapter(s)")
        // A chapter whose pages are now all accepted (or were already translated) finishes and is written; one with
        // pages still unfinished is left unsaved by the run itself, which is the truth about it.
        //
        // A chapter whose run is still going needs no run of its own: that run reads the accepted pages again before it
        // decides how the chapter ended, so the pages stop being failed pages and the chapter finishes and is written by
        // the run that was already going. Starting one here stopped the running batch at its next page boundary and ran
        // the whole chapter again.
        val toRun = chapters.filter { needsRunAfterIgnore(chapterRunning(it)) }
        if (toRun.isNotEmpty()) startBatch(toRun, emptyMap())
        return pages
    }

    /**
     * Retries the pages in [selected] and accepts the rest of their chapters, in one press.
     *
     * "The rest" is the other unfinished pages of the chapters the selection touched, and never a chapter he did not
     * point at: accepting pages in a chapter he is not looking at would write out a chapter he never asked for. Those
     * pages are accepted before the batch starts, so the run attempts the ticked ones only and the chapter finishes with
     * the others left as drawn - which is what makes it writable at all.
     *
     * The accept is a setting, not work: nothing is translated by it, so it lands before the batch and never beside it.
     * Returns how many pages were retried.
     */
    suspend fun retryAndIgnoreRest(failures: SeriesFailures, selected: Set<Long>): Int {
        val wanted = failures.selection(selected)
        if (wanted.isEmpty()) return 0
        val chapters = wanted.keys
        val rest = failures.pages.filter { it.chapterId in chapters && it.pageId !in selected }
        rest.groupBy { it.chapterId }.forEach { (chapterId, pages) ->
            val ids = pages.mapTo(linkedSetOf()) { it.pageId }
            settings.ignoreStudioPages(chapterId, ids)
            repo.acceptSeamsOnPages(ids)
        }
        settings.dropProblem { it.chapterId in chapters || it.chapterIds.any { id -> id in chapters } }
        val pages = wanted.values.sumOf { it.size }
        RunLog.add("series retry+ignore: $pages retried, ${rest.size} accepted, in ${chapters.size} chapter(s)")
        startBatch(chapters.toList(), wanted)
        return pages
    }
}
