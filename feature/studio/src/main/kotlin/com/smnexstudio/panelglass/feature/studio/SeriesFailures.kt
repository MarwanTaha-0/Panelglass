package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.data.db.FailedPageRow
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.StudioIgnoredPages
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The pages a series left failed, chapter by chapter, in the series' own order.
 *
 * A page he has accepted as it is is not in here: accepting a page is his answer about it, so it is not a page that
 * failed and not a page to try again. [chapters] is what a batch is started with, which is why the order matters - a
 * series' failed pages are tried in the order its chapters are listed.
 */
data class SeriesFailures(val byChapter: Map<Long, Set<Long>> = emptyMap()) {
    /** How many failed pages the series has, across every chapter. */
    val pages: Int get() = byChapter.values.sumOf { it.size }

    /** The chapters that still hold a failed page, in the series' order. */
    val chapters: List<Long> get() = byChapter.keys.toList()

    val isEmpty: Boolean get() = byChapter.isEmpty()
}

/**
 * What the series' failed pages are: every page a run left failed, minus the ones he accepted, chapter by chapter.
 *
 * [rows] arrive in the series' own order (the query sorts by chapter then by page), so the map keeps it: the batch is
 * given the chapters in the order the screen lists them, which is the order he reads.
 */
fun seriesFailures(rows: List<FailedPageRow>, ignored: StudioIgnoredPages): SeriesFailures {
    val byChapter = LinkedHashMap<Long, LinkedHashSet<Long>>()
    for (row in rows) {
        if (row.pageId in ignored.of(row.chapterId)) continue
        byChapter.getOrPut(row.chapterId) { LinkedHashSet() } += row.pageId
    }
    return SeriesFailures(byChapter.mapValues { it.value.toSet() })
}

/**
 * The two things the series' failed pages can be answered with, from the series screen's bar.
 *
 * Both go through the batch ([StudioBatchRunner.retry]), not the chapter screen's own run: a batch is what carries the
 * run service, the notification and the progress, so a press here keeps going when he leaves the app, and a batch is
 * also what writes a finished chapter into the save folder. The batch translates a chapter's pages that carry no
 * translation and are not accepted, so a page that worked is never paid for a second time.
 */
@Singleton
class SeriesFailureActions @Inject constructor(
    private val repo: StudioRepository,
    private val settings: SettingsRepository,
    private val runner: StudioBatchRunner,
) {
    /**
     * The batch's own entry point, behind a field so a test can see what a press asked for without running a batch.
     * Nothing in the app replaces it.
     */
    internal var startBatch: (List<Long>) -> Unit = { runner.retry(it) }

    /** The series' failed pages as they change: a page that translates, or one he accepts, leaves this list. */
    fun failures(mangaId: Long): Flow<SeriesFailures> =
        combine(repo.failedPages(mangaId), settings.studioIgnoredPagesFlow()) { rows, ignored ->
            seriesFailures(rows, ignored)
        }

    /**
     * Tries [failures] again: only their chapters are queued, in the series' order, and inside them only the pages that
     * still have no translation. Nothing else in the series is touched, and a chapter with no failed page is not queued
     * at all. Returns how many pages that is, for the line the run log keeps.
     */
    suspend fun retry(failures: SeriesFailures): Int {
        if (failures.isEmpty) return 0
        RunLog.add("series retry: ${failures.pages} failed page(s) in ${failures.chapters.size} chapter(s)")
        startBatch(failures.chapters)
        return failures.pages
    }

    /**
     * Accepts [failures] as they are, then runs their chapters once more so they finish and are written with those
     * pages left alone.
     *
     * The problem rows about those chapters go with the same press: a chapter held in the list because of pages that
     * are now accepted would otherwise stay there saying it still cannot be written. Returns how many pages that is.
     */
    suspend fun ignore(failures: SeriesFailures): Int {
        if (failures.isEmpty) return 0
        failures.byChapter.forEach { (chapterId, pageIds) -> settings.ignoreStudioPages(chapterId, pageIds) }
        val chapters = failures.chapters.toSet()
        settings.dropProblem { it.chapterId in chapters || it.chapterIds.any { id -> id in chapters } }
        RunLog.add("series ignore: ${failures.pages} failed page(s) in ${chapters.size} chapter(s)")
        startBatch(failures.chapters)
        return failures.pages
    }
}
