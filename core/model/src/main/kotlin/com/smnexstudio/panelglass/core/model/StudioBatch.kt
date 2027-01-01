package com.smnexstudio.panelglass.core.model

import kotlinx.serialization.Serializable

/** Where one chapter of a batch stands. */
@Serializable
enum class BatchStatus {
    /** Still to be done. */
    QUEUED,
    /** Being read and translated now. */
    RUNNING,
    /** Read and translated, every page. */
    DONE,
    /** Stopped by a failure that would fail every page the same way (no key, no model, no network). */
    FAILED,
    /** Stopped by the user. */
    CANCELLED,
    /**
     * Its copies are gone, or a copy was cut short: the chapter has to be copied from the folder again before it can
     * run. A batch keeps its chapter copies only while it works on that chapter (a whole series copied into app storage
     * is exactly what a phone short of room cannot hold), so a crash between saving a chapter's output and marking it
     * done leaves it here rather than done, and a resume copies it again.
     */
    NEEDS_COPY,
}

/**
 * One chapter in a batch: which chapter, how far it got, and the destination entry this batch created for it.
 *
 * [wrote] is remembered per chapter so a cancel can take back exactly what this batch wrote: it is recorded only when
 * the save itself created the entry, so a chapter written into a folder that was already there, or over a file that was
 * already there, records nothing and is never removed. Null also covers a chapter the batch never reached and one whose
 * entry id never got written down: no record means no removal, which is the safe side of not knowing.
 */
@Serializable
data class BatchItem(
    val chapterId: Long,
    val status: BatchStatus = BatchStatus.QUEUED,
    val wrote: String? = null,
    /**
     * Whether the chapter was written into the save folder at all.
     *
     * [wrote] is only the entry this batch created, which a save into a folder that was already there does not have, so
     * it cannot tell "written" from "nothing was written". This can: a batch that finished with no save folder picked
     * says so instead of counting every chapter as done with nothing on disk.
     */
    val written: Boolean = false,
    /** Where the chapter came from, so it can be copied back in once its working copy is gone. */
    val source: BatchSource? = null,
    /**
     * The pages of this chapter the batch is about, when it was started for a selection: null means the whole chapter.
     *
     * The series screen's list of unfinished pages retries the pages he ticked and nothing else, so the selection has to
     * travel with the batch that runs it - a selection that only narrowed the start would be lost the moment the batch
     * was carried on after a stop.
     */
    val pageIds: List<Long>? = null,
)

/**
 * The chapter a batch item was copied from, kept so the copy can be made again.
 *
 * A batch holds one chapter's pages at a time: a chapter that has been saved has no working copy, and one the batch has
 * not reached yet is copied in when it gets there. That makes the library the only place a chapter lives between those
 * two moments, so the record has to name the chapter it came from - the folder or archive inside the Mihon tree - or a
 * batch resumed after a kill would have nothing to run.
 */
@Serializable
data class BatchSource(
    /** The chapter's own document URI inside the Mihon tree, exactly as the scan found it. */
    val uri: String,
    val name: String,
    /** The series it belongs to, so a chapter can be copied back in after the series itself was dropped. */
    val series: String,
    /** The chapter's format as [ChapterFormat]'s name: a folder of images, or an archive the importer can open. */
    val format: String,
    val number: Float? = null,
    val title: String = "",
    val pages: Int = 0,
    /**
     * The language pair the series was copied in with, as [Lang] codes, so a chapter copied back in after the series'
     * own row is gone is read and written in the series' languages and not in the app's defaults.
     *
     * A batch drops a chapter's working copy once it is written, and the series row goes with the last chapter it held:
     * a chapter copied back in afterwards had nothing to read the pair from, and a series the user had set to his own
     * target language came back in the default one - or refused to run at all when the defaults are the same language.
     */
    val srcLang: String? = null,
    val tgtLang: String? = null,
)

/**
 * A whole batch, as it is remembered between processes: the chapters in the order they were picked, the chapter being
 * worked on, and the pages done so far. It lives in DataStore rather than in the database so a batch survives a crash,
 * a process kill or a reboot without a schema change, and it carries page counts because the notification has to say
 * how far along the batch is, not only how far along the chapter.
 *
 * [pagesDone] counts finished pages across the whole batch (the chapters before [current] plus the current chapter's
 * own progress), so [percent] and [etaSeconds] describe the batch, and the resume point is [current] plus the page
 * stages already saved in the database.
 */
@Serializable
data class BatchQueue(
    val items: List<BatchItem> = emptyList(),
    /** Index into [items] of the chapter the batch is on. */
    val current: Int = 0,
    /**
     * The folder this batch writes into, when it is not the series' own folder: the " trans" folder the gate offered
     * beside one that was already there. Null means the series' own name, which is what a batch writes into by default.
     */
    val folder: String? = null,
    /**
     * The series folder in the Mihon tree this batch was copied from, when there is one: what a save copies the series'
     * own `ComicInfo.xml` from, so the library gets the source's file rather than one rebuilt from a row.
     */
    val sourceSeries: String? = null,
    /**
     * The chapters this batch writes beside the ones the folder already holds, by the name the source gave them.
     *
     * The gate's answer for a chapter whose number is taken: his folder stays exactly as it is, and ours is written
     * under a name of its own next to it. Names rather than ids because the name is what the writer changes, and it
     * survives a batch being dropped and picked up again.
     */
    val beside: List<String> = emptyList(),
    /**
     * The chapters this batch may write into a folder of the save destination that this tool did not make: the gate's
     * "run it anyway" answer, by the name the source gave them.
     *
     * Its own list rather than the absence of a [beside] entry, because the writer refuses to replace a folder it did
     * not create unless it is told to: an answer nobody gave must never be read as permission.
     */
    val replace: List<String> = emptyList(),
    /**
     * A provider refusal this batch is waiting out: the moment it carries on by itself, in milliseconds, or null when
     * it is not waiting. Written down with the attempt count so the wait outlives the process: the service is re-armed
     * from it, and a phone that was off comes back to the problem row rather than to a batch that quietly vanished.
     */
    val retryAt: Long? = null,
    /** Which refusal this is: 1 or 2. The third stops for good and leaves the problem row. */
    val retryAttempt: Int = 0,
    /**
     * The batch sheet's seam answer for this batch: true or false when he set it there, null when the sheet left it to
     * the stored setting. Carried with the batch because it is a choice about this run, and written down so a batch
     * picked up after a restart still runs the seams he asked for.
     */
    val seams: Boolean? = null,

    /** Pages of the current chapter finished so far. */
    val pagesInCurrent: Int = 0,
    /** Pages the current chapter has; 0 until it is known. */
    val pagesInChapter: Int = 0,
    /** Finished pages of the chapters before [current]. */
    val pagesBefore: Int = 0,
    /** Pages the whole batch has; 0 until every chapter has been counted. */
    val pagesTotal: Int = 0,
    /** The user's pause, so a batch paused before a process kill stays paused when it comes back. */
    val paused: Boolean = false,
    /** When the batch started, in wall-clock milliseconds; what a row is named by, not what [etaSeconds] is built from. */
    val startedAt: Long = 0,
    /**
     * Pages whose work is in [workMs]: the pages this batch has worked through since it last started. Counted here rather
     * than read off [pagesDone] because a page that is read, translated and cleaned is one page of work, and because a
     * resumed batch starts the count again.
     */
    val workPages: Int = 0,
    /**
     * Milliseconds actually spent working on the pages after the first [FREE_PAGES], pauses taken out: the gate's waits
     * (a hot phone, a low battery, the reader, the network, his own pause) and the pause between two pages never land
     * here, because the run times the page itself and not the wall clock around it.
     */
    val workMs: Long = 0,
    /** When this record was last written, so a stale batch can be recognised. */
    val updatedAt: Long = 0,
) {
    val size: Int get() = items.size

    /** The chapter the batch is on, 1-based, for "chapter X of Y". */
    val position: Int get() = (current + 1).coerceIn(1, size.coerceAtLeast(1))

    /** Pages done across the batch. */
    val pagesDone: Int get() = (pagesBefore + pagesInCurrent).coerceAtMost(pagesTotal.coerceAtLeast(0))

    /** Whether any chapter is still to be done. A chapter waiting to be copied again is still to be done. */
    val active: Boolean get() = items.any {
        it.status == BatchStatus.RUNNING || it.status == BatchStatus.QUEUED || it.status == BatchStatus.NEEDS_COPY
    }

    /** How much of the batch is done, 0–100. */
    fun percent(): Int = when {
        pagesTotal > 0 -> (pagesDone * 100 / pagesTotal).coerceIn(0, 100)
        else -> if (size > 0) items.count { it.status == BatchStatus.DONE } * 100 / size else 0
    }

    /**
     * A rough time left, from the average of the pages that were worked on: null until more pages are timed than
     * [FREE_PAGES] (the model is loading during those, and their cost says nothing about the rest of the series), and
     * null when the batch has no page count yet.
     *
     * The wall clock is not the base of this. Time since [startedAt] counted the hours a batch sat paused, the waits a
     * hot phone or a flat battery forced, and the pause between two pages, so a batch stopped overnight came back saying
     * hours left.
     */
    fun etaSeconds(): Long? {
        if (pagesTotal <= 0) return null
        val timed = workPages - FREE_PAGES
        if (timed <= 0 || workMs <= 0L) return null
        val left = pagesTotal - pagesDone
        if (left <= 0) return 0
        return (workMs / timed) * left / 1000
    }

    /**
     * This record with [pages] more finished pages behind it, [ms] of work across them. The first [FREE_PAGES] pages of
     * a batch are counted and not timed, and their share of [ms] goes with them.
     */
    fun withWork(pages: Int, ms: Long): BatchQueue {
        if (pages <= 0) return this
        val timedBefore = (workPages - FREE_PAGES).coerceAtLeast(0)
        val timedAfter = (workPages + pages - FREE_PAGES).coerceAtLeast(0)
        val timed = timedAfter - timedBefore
        // What is left of the time once the free pages have been taken out: a page and a half of two counts half of it.
        val kept = if (timed <= 0) 0L else ms.coerceAtLeast(0L) * timed / pages
        return copy(workPages = workPages + pages, workMs = workMs + kept)
    }

    /**
     * This record with the estimate starting over: what a batch does when it carries on after a stop. The pages it did
     * before the stop say nothing about this run - the model is loaded again, and the phone is in another state - so the
     * estimate is built again from the pages this run works through.
     */
    fun withFreshEstimate(): BatchQueue = copy(workPages = 0, workMs = 0)

    /** This record with [item] replaced, so a status change cannot lose the rest of the queue. */
    fun withStatus(index: Int, status: BatchStatus): BatchQueue =
        if (index !in items.indices) this else copy(items = items.toMutableList().also { it[index] = it[index].copy(status = status) })

    /** This record with [index]'s written entry set (or cleared), so a removal cannot lose the rest of the queue. */
    fun withWrote(index: Int, entry: String?): BatchQueue =
        if (index !in items.indices) this else copy(items = items.toMutableList().also { it[index] = it[index].copy(wrote = entry) })

    /** This record with [index] marked as written (or not), so a save's outcome cannot lose the rest of the queue. */
    fun withWritten(index: Int, written: Boolean): BatchQueue =
        if (index !in items.indices) this else copy(items = items.toMutableList().also { it[index] = it[index].copy(written = written) })

    /**
     * This record with [index]'s chapter set to [chapterId]: what a chapter copied back in becomes. The entry a previous
     * save recorded is cleared with it, because the new chapter has never been written anywhere.
     */
    fun withChapter(index: Int, chapterId: Long): BatchQueue =
        if (index !in items.indices) this
        else copy(items = items.toMutableList().also { it[index] = it[index].copy(chapterId = chapterId, wrote = null) })

    /**
     * This record with [chapterId] filed as done, for a batch that was waiting on a chapter something else wrote.
     *
     * A press runs a chapter a running batch is still holding as its current item. That batch kept it as work to do, so
     * when the room came back the drive looked for the chapter in the Studio, found nothing - the press had written it and
     * its working copy was gone - and copied it in from the source tree again: the chapter translated a second time, from
     * page one, after it was already in the library. Filed as done here, [resumeIndex] moves past it and the batch carries
     * on with the chapter behind it.
     */
    fun settledChapter(chapterId: Long): BatchQueue {
        val at = items.indexOfFirst { it.chapterId == chapterId && it.status != BatchStatus.DONE }
        return if (at < 0) this else withStatus(at, BatchStatus.DONE)
    }

    /** The first chapter still to be done: where a resumed batch starts, and where one waiting to be copied again does. */
    fun resumeIndex(): Int? = items
        .indexOfFirst { it.status == BatchStatus.QUEUED || it.status == BatchStatus.RUNNING || it.status == BatchStatus.NEEDS_COPY }
        .takeIf { it >= 0 }

    companion object {
        /**
         * Pages a batch works before its estimate starts counting: the model is loading during them, and on a phone that
         * is seconds a page for the first one or two, which would make every estimate after them pessimistic.
         */
        const val FREE_PAGES = 2

        /** A batch of [chapterIds] in the order given, every chapter still to do. */
        fun of(chapterIds: List<Long>, now: Long): BatchQueue =
            BatchQueue(items = chapterIds.map { BatchItem(it) }, startedAt = now, updatedAt = now)

        /**
         * A batch of [chapterIds] with the chapter each one was copied from, in the same order. A chapter with no source
         * in [sources] is remembered without one: it can still be run, it just cannot be copied back in.
         */
        fun of(chapterIds: List<Long>, now: Long, sources: Map<Long, BatchSource>): BatchQueue =
            BatchQueue(
                items = chapterIds.map { BatchItem(it, source = sources[it]) },
                startedAt = now,
                updatedAt = now,
            )

        /**
         * A batch of [chapterIds] where each chapter runs only the pages in [pageTargets], for the series screen's
         * selection. A chapter with no entry in [pageTargets] runs whole.
         */
        fun of(chapterIds: List<Long>, now: Long, sources: Map<Long, BatchSource>, pageTargets: Map<Long, List<Long>>): BatchQueue =
            BatchQueue(
                items = chapterIds.map { BatchItem(it, source = sources[it], pageIds = pageTargets[it]?.takeIf { p -> p.isNotEmpty() }) },
                startedAt = now,
                updatedAt = now,
            )
    }
}

/** Why a chapter is waiting on the problem list; the screen turns it into words, so the record holds no UI text. */
@Serializable
enum class ProblemKind {
    /** The chapter was translated but could not be written into the save folder. */
    SAVE_FAILED,

    /** Pages of the chapter could not be read or translated; the chapter was left unsaved rather than half-written. */
    PAGES_FAILED,

    /** The chapter's run stopped before it finished, for a reason that belonged to the chapter and not the batch. */
    CHAPTER_FAILED,

    /**
     * The batch stopped because of a failure every chapter would hit (no key, no quota, no network). [BatchProblem.
     * chapterIds] holds the chapters that were left, so the whole remainder can be started again once the cause is
     * fixed; leaving them cancelled with no way back is what this kind exists to prevent.
     */
    RUN_STOPPED,

    /**
     * The batch stopped because the save folder can no longer be written to (the grant was revoked, or the card it sits
     * on is gone). [BatchProblem.chapterIds] holds the chapters that were left, the one that could not be written
     * included, so starting it again once the folder is back writes them without translating a page twice. Its own kind
     * and not [SAVE_FAILED], because the cause is the destination and not any one chapter: a batch that stopped here
     * used to leave the user with a failed chapter and no word about why.
     */
    SAVE_STOPPED,

    /**
     * The batch did not start because a chapter he answered "delete it for good" about is still in the save folder.
     *
     * Its own kind and not a save failure: nothing was copied and nothing was written, and the fix is outside the batch
     * (the folder has to be removed, or the answer changed). [BatchProblem.detail] holds the folder's name, because the
     * one thing he needs to know is which one refused to go.
     */
    DELETE_FAILED,

    /**
     * A chapter opened and held no page that could be read, so it was never copied in and never ran.
     *
     * Its own kind and not [PAGES_FAILED]: nothing of that chapter reached a page, and there is no chapter in the Studio
     * to open. The batch carried on without it, and the row is the only place it is named.
     */
    CHAPTER_EMPTY,

    /**
     * A chapter the batch reached could not be copied back in from the Mihon folder, so it never ran.
     *
     * Its own kind because it is not a chapter that failed at its own pages: the file it was copied from could not be
     * read, and the tree is the one thing a retry can find changed. Nothing of it is in the Studio to open either.
     */
    CHAPTER_COPY_FAILED,
}

/**
 * Why a chapter could not be written into the save folder, in the record rather than in the writer's own exception.
 *
 * The writer knows these as its own reasons, but a record read on the next launch has no writer behind it: the kind has
 * to stand on its own so the screen can turn it into a sentence. A code on the screen is not a message, and "no space"
 * and "the folder is gone" are the two failures a user can actually do something about, so they must not read alike.
 */
@Serializable
enum class SaveFailure {
    /** The picked folder has no `local` folder in it and could not be given one. */
    NO_LOCAL,

    /** The series folder could not be made under `local`. */
    NO_SERIES_FOLDER,

    /** The chapter's own folder could not be made inside the series folder. */
    NO_CHAPTER_FOLDER,

    /**
     * The write itself failed partway: a removed card, a folder taken away, a permission that went with them. Space is
     * not one of these any more: a full phone is [NO_SPACE], because that is the one a user can clear and the only one
     * where trying again is the wrong advice.
     */
    WRITE_FAILED,

    /**
     * The device ran out of room while the chapter was being written. Its own reason so the row can say to free space
     * instead of offering a retry that will fail at the same byte: a user reading "try again" on a full phone tries
     * again, and the chapter fails identically every time.
     */
    NO_SPACE,

    /** A page could not be drawn to be written, so the chapter was left out rather than saved half-finished. */
    PAGE_FAILED,
}

/**
 * Why a chapter's pages could not be finished, as far as the run could tell.
 *
 * The row's action depends on it: a page the engine could not answer for is worth asking again, while a page the app
 * could not read from the file will fail the same way every time, and offering a retry there is offering a loop.
 */
@Serializable
enum class PageFailure {
    /** No engine failure was reported: the pages themselves could not be read or drawn from the source file. */
    SOURCE,

    /** The engine could not answer for one of the pages; asking it again can end differently. */
    ENGINE,
}

/**
 * A chapter that went wrong while it was being worked on, kept until the user deals with it.
 *
 * It is deliberately not a status on the queue: the batch carries on past it, and the record has to outlive the batch
 * (a batch the user dismissed still left a chapter unfinished). It lives in the same DataStore record as the queue, so
 * it survives a process kill without a database change. It holds a [kind] rather than a sentence, so the words the
 * screen shows stay in the string resources and can be translated.
 */
@Serializable
data class BatchProblem(
    val chapterId: Long,
    /** The chapter's name as the user saw it, so the record reads without the database. */
    val chapter: String,
    /** The series it belongs to. */
    val series: String,
    val kind: ProblemKind,
    /** How many pages went wrong, for [ProblemKind.PAGES_FAILED]; 0 otherwise. */
    val pages: Int = 0,
    /** The technical detail underneath, shown small: the folder or page a failed write was about. */
    val detail: String = "",

    /** For [ProblemKind.PAGES_FAILED]: whether the file or the engine was the cause, so the row knows what to offer. */
    val pageFailure: PageFailure? = null,

    /** Why a write failed, for [ProblemKind.SAVE_FAILED]; null when the chapter failed before any write. */
    val failure: SaveFailure? = null,
    /** For [ProblemKind.RUN_STOPPED]: the chapters left to run, in the order the batch would have taken them. */
    val chapterIds: List<Long> = emptyList(),
    val at: Long = 0,
) {
    /**
     * Whether [other] is this same thing waiting for him.
     *
     * A row about a chapter is replaced by the next row about that chapter, and a row about a batch-wide stop by the next
     * row about the same chapters; two rows about different chapters are different work and both stay. The chapter is
     * compared by name as well as by id, because a chapter that never reached the Studio has no id of its own.
     */
    fun sameAs(other: BatchProblem): Boolean =
        kind == other.kind && series == other.series && chapter == other.chapter && chapterId == other.chapterId
}

/**
 * The cover the user picked for each series, by the series' name key.
 *
 * It is remembered per series rather than per batch: a cover is a property of the series, and asking again on the next
 * batch would be asking a question he has already answered. Kept as one JSON map so the preference count does not grow
 * with the library.
 */
@Serializable
data class StudioCovers(val byKey: Map<String, String> = emptyMap())

/**
 * The pages the user accepted as they are, per chapter, so a chapter with one bad page can still be written.
 *
 * A page he has told the Studio to ignore is not a page that failed: it is a page he has looked at and decided to keep
 * as it is. Without this, one bad page held the whole chapter out of the save folder, because a run with any failed
 * page ends failed and only a finished run is written.
 *
 * Kept per chapter rather than per page, and kept after the chapter is written: a retry has to know exactly which pages
 * to attempt again, and those are the ones he ignored. A JSON map rather than a column, so the page rows need no schema
 * change, and a settings backup carries it with the rest.
 */
@Serializable
data class StudioIgnoredPages(val byChapter: Map<Long, List<Long>> = emptyMap()) {
    /** The pages ignored in [chapterId]; empty when he has ignored none there. */
    fun of(chapterId: Long): Set<Long> = byChapter[chapterId]?.toSet().orEmpty()

    /** This map with [pageIds] ignored in [chapterId], the ones already there left alone. */
    fun plus(chapterId: Long, pageIds: Collection<Long>): StudioIgnoredPages {
        if (pageIds.isEmpty()) return this
        return StudioIgnoredPages(byChapter + (chapterId to (of(chapterId) + pageIds).toList()))
    }

    /**
     * This map with [pageIds] no longer ignored in [chapterId], or with the whole chapter forgotten when [pageIds] is
     * null; a chapter left with nothing ignored leaves the map, so a finished chapter costs no preference at all.
     */
    fun minus(chapterId: Long, pageIds: Collection<Long>? = null): StudioIgnoredPages {
        val left = if (pageIds == null) emptySet() else of(chapterId) - pageIds.toSet()
        return if (left.isEmpty()) StudioIgnoredPages(byChapter - chapterId)
        else StudioIgnoredPages(byChapter + (chapterId to left.toList()))
    }
}
