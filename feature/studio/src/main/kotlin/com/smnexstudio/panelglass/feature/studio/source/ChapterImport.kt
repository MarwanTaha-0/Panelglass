package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Copies a batch's chapters into the Studio, and takes them back again if the copy is cancelled.
 *
 * A batch copies each chapter in as it reaches it, which for a long series is minutes of work before anything is
 * translated. The user can cancel that, and a cancel has to leave nothing behind: the chapters this pass imported are
 * deleted again, and a series this pass created goes with them once it has no chapters left. Undoing runs
 * [NonCancellable], because the cancellation has already happened by the time it is needed.
 */
@Singleton
class ChapterImport @Inject constructor(private val repo: StudioRepository) {

    /** What the copy produced: the series it went into, and the chapters it added in the order it added them. */
    data class Copied(val mangaId: Long?, val chapterIds: List<Long>)

    /**
     * Copies [chosen] in, one at a time, calling [onProgress] after each and [onChapter] before each. [import] imports
     * one chapter and answers its new id, or null when the chapter had no pages and was skipped. [madeManga] says the
     * series itself was created by this pass, so a cancel can remove it too.
     *
     * [onChapter] is what names the chapter a copy-in threw on: [import] is the only place that opens the chapter's
     * file, and an importer that refuses it throws out of here, where nothing else knows which chapter it was.
     */
    suspend fun copy(
        madeManga: Boolean,
        chosen: List<SourceChapter>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onChapter: (SourceChapter) -> Unit = {},
        import: suspend (SourceChapter) -> Long?,
    ): Copied {
        val created = ArrayList<Long>()
        try {
            chosen.forEachIndexed { index, chapter ->
                onChapter(chapter)
                import(chapter)?.let { id ->
                    created += id
                    onProgress(index + 1, chosen.size)
                }
            }
        } catch (e: CancellationException) {
            // Everything the undo needs is read inside [NonCancellable], the series included: a suspending call made
            // after the cancellation has landed throws before it runs, which would leave the whole undo undone.
            withContext(NonCancellable) {
                val series = created.firstOrNull()?.let { repo.getChapter(it)?.mangaId }
                undo(created, series, madeManga)
            }
            throw e
        } catch (t: Throwable) {
            // A copy that stops for any other reason - the phone full, a folder that would not open - leaves the same
            // pile the cancel path was written for: chapters staged in app storage with no batch and nothing that will
            // ever run them.
            withContext(NonCancellable) {
                val series = created.firstOrNull()?.let { repo.getChapter(it)?.mangaId }
                undo(created, series, madeManga)
            }
            throw t
        }
        return Copied(created.firstOrNull()?.let { repo.getChapter(it)?.mangaId }, created)
    }

    /** Removes what this pass imported, newest first, and the series itself when this pass made it and it is now empty. */
    private suspend fun undo(created: List<Long>, series: Long?, madeManga: Boolean) {
        created.asReversed().forEach { id -> repo.getChapter(id)?.let { repo.deleteChapter(it) } }
        if (!madeManga || series == null) return
        repo.getManga(series)?.let { manga -> if (repo.chapterList(manga.id).isEmpty()) repo.deleteManga(manga) }
    }
}
