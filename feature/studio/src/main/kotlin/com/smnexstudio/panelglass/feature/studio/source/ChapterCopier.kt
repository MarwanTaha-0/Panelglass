package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.BatchSource
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.feature.studio.importer.ImportRefused
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Copies a batch's chapter back into the Studio from the Mihon tree.
 *
 * A batch holds one chapter's pages at a time, so a chapter it has not reached yet has no working copy to run, and a
 * chapter a cancel took back has none either. Both are copied in from the tree again, which is why the record keeps the
 * chapter's source: the tree is the only place the chapter still exists.
 *
 * A seam, like [ChapterWriter], so the runner's own tests say what a batch does about a chapter that cannot be copied
 * in without needing a tree, a scanner and a database.
 */
interface ChapterCopier {
    /**
     * Copies [source] in as a chapter of [mangaId], or of a series named after the source when that series is gone or
     * was never named, and answers the new chapter's id. Null when the chapter cannot be read or holds no pages, which
     * is the batch's to report rather than a reason to run an empty chapter.
     */
    suspend fun copy(source: BatchSource, mangaId: Long?): Long?

    /** A copier that cannot copy: a batch wired with it stops at a chapter whose copy is gone rather than guessing. */
    object None : ChapterCopier {
        override suspend fun copy(source: BatchSource, mangaId: Long?): Long? = null
    }
}

/** The copy itself: the same reader and importer the gate uses, so a chapter copied back in is the one it copied first. */
@Singleton
class SourceCopier @Inject constructor(
    private val repo: StudioRepository,
    private val settings: SettingsRepository,
    private val scan: MihonScan,
    private val importer: StudioImporter,
) : ChapterCopier {
    override suspend fun copy(source: BatchSource, mangaId: Long?): Long? {
        val chapter = source.chapter() ?: return null
        // A chapter it can stage no page of is refused rather than answered empty: the contract here is a null, so the
        // batch records that chapter and goes on instead of the whole drive dying on it.
        val staging = try {
            when (chapter.format) {
                ChapterFormat.FOLDER -> importer.images(scan.pages(chapter)) { _, _ -> }
                else -> importer.archive(chapter.uri) { _, _ -> }
            }
        } catch (e: ImportRefused) {
            if (e.reason == ImportRefused.Reason.NO_PAGES) return null
            throw e
        }
        val pages = staging.pages.map { it.page }
        if (pages.isEmpty()) return null
        val open = mangaId?.takeIf { repo.getManga(it) != null } ?: newSeries(source)
        return repo.import(
            ImportTarget.NewChapter(open, Chapter(mangaId = 0, number = chapter.number, title = chapter.title)),
            pages,
        )
    }

    /**
     * The series a chapter is copied back into when the one it came from is gone: named as it was, and in the languages it
     * was copied in with.
     *
     * The record's own pair rather than the app's defaults: the batch dropped this series' row with its last chapter, and
     * a chapter that came back in the default pair was translated into a language the user never chose for it - or not at
     * all, when the defaults are one language on both sides.
     */
    private suspend fun newSeries(source: BatchSource): Long {
        val now = settings.current()
        return repo.createManga(
            Manga(
                title = source.series.trim(),
                srcLang = langOf(source.srcLang) ?: now.defaultSourceLang,
                tgtLang = langOf(source.tgtLang) ?: now.defaultTargetLang,
            ),
        )
    }

    /** A language code from the record, or null when the record has none or names one this build does not know. */
    private fun langOf(code: String?): Lang? = code?.let { c -> Lang.entries.firstOrNull { it.code.equals(c, ignoreCase = true) } }

    /** The source as the scanner's own chapter, or null when the record names a format nothing can read. */
    private fun BatchSource.chapter(): SourceChapter? {
        val kind = ChapterFormat.entries.firstOrNull { it.name == format } ?: return null
        if (!kind.readable) return null
        return SourceChapter(
            name = name,
            uri = Uri.parse(uri),
            format = kind,
            number = number,
            title = title,
            pages = pages,
            size = 0,
            info = null,
        )
    }
}
