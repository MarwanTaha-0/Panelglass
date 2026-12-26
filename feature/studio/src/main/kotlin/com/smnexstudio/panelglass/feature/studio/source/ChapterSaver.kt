package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.SaveFailure
import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.feature.studio.StorageSpace
import com.smnexstudio.panelglass.feature.studio.export.ExportContent
import com.smnexstudio.panelglass.feature.studio.export.ExportNames
import com.smnexstudio.panelglass.feature.studio.export.PageComposer
import com.smnexstudio.panelglass.feature.studio.export.PageQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** What became of a finished chapter's save. */
sealed interface ChapterSave {
    /**
     * Written into the library: [folder] holds [pages] pages. [wrote] is the entry this save created, when it created
     * one, so a cancel that removes can take back this batch's own chapters and nothing that was already there.
     */
    data class Saved(val folder: String, val pages: Int, val wrote: String? = null) : ChapterSave

    /** No save folder has been picked: the chapter is finished and nothing is written back. */
    data object NotChosen : ChapterSave

    /** The save folder was picked and the app can no longer write to it (the grant is gone, the card is out). */
    data object FolderGone : ChapterSave

    /**
     * The write itself failed. [failure] says why in a form the record can keep and the screen can turn into a sentence,
     * [path] is the folder or page it was about, and [reason] stays the writer's own words for the case where there is
     * no typed reason to give.
     *
     * This does not promise that the folder is as it was. A save into a folder this tool created writes its pages over
     * the ones already there, so a write that fails part-way leaves that folder holding some of the new pages and some
     * of the old, and the only copy of the chapter is then neither. [path] names the folder so the row can say which one
     * to look at. Writing the pages under temporary names and swapping them in at the end is the fix that would make
     * this true again, and it is not what this does yet.
     */
    data class Failed(
        val reason: String,
        val chapter: String = "",
        val series: String = "",
        val failure: SaveFailure? = null,
        val path: String = "",
    ) : ChapterSave
}

/**
 * Writes a finished chapter back into the Mihon library. A seam: the batch runner decides what a save's outcome means
 * for the batch, and its own tests need no library folder, no composer and no database to say so.
 */
interface ChapterWriter {
    /**
     * Writes [chapterId] back into the library. [folder] is the series folder to write into when the batch is not using
     * the series' own name (the " trans" folder the gate offered); null writes into the series' own folder.
     *
     * [replace] is true only for a chapter the gate answered "run it anyway" about: the one answer that lets this save
     * write into a folder in the save destination that this tool did not make. False everywhere else, including for a
     * chapter nobody answered about, so an answer nobody gave can never cost the user a page.
     */
    suspend fun save(
        chapterId: Long,
        folder: String? = null,
        sourceSeries: String? = null,
        beside: Boolean = false,
        replace: Boolean = false,
        sourceChapter: String? = null,
    ): ChapterSave

    /**
     * Translates the series' description once, when the app has no translated one yet, so the save that follows reuses
     * it. Called before a chapter is written; a batch with no save folder, a series already in its target language, or
     * a series with no description does nothing and spends no call.
     */
    suspend fun prepareSummary(chapterId: Long, sourceChapter: String?, sourceSeries: String?) = Unit

    /**
     * Takes back a chapter this batch wrote, given the entry it recorded; false when it could not, so the batch can
     * leave that chapter as it stands rather than claim it is gone. The default writes nothing, so a batch with no save
     * folder has nothing to take back.
     */
    suspend fun remove(wrote: String): Boolean = false

    /**
     * Deletes the save folder's own copy of a chapter for good, by the name the gate's row showed, and says whether it
     * is gone.
     *
     * The default refuses rather than claims: a batch with no save folder has nothing of his to delete, and an answer
     * that says a folder is gone when it is still there is the one thing this row must never do. A false answer stops
     * the run before a page is copied.
     */
    suspend fun deleteForever(series: String, name: String): Boolean = false

    /** A batch with nothing to write into: every chapter finishes, none is written back. */
    object None : ChapterWriter {
        override suspend fun save(
            chapterId: Long,
            folder: String?,
            sourceSeries: String?,
            beside: Boolean,
            replace: Boolean,
            sourceChapter: String?,
        ): ChapterSave = ChapterSave.NotChosen
    }
}

/**
 * The save a batch actually performs: the chapter as the Studio has it now (the translated page, exactly what an export
 * would write) into the folder and shape the user picked.
 *
 * It reads everything at the moment of saving rather than when the batch started, because a batch can run for an hour
 * and a phone changes under it: the save folder's access can be revoked, and the chapter's pages are only all there
 * once the chapter's run has finished. The name on disk is the export's own chapter name, so a saved chapter and an
 * exported one are found the same way, and the series folder is found by name key rather than by exact string.
 */
@Singleton
class ChapterSaver @Inject constructor(
    private val repo: StudioRepository,
    private val settings: SettingsRepository,
    private val destination: SaveDestination,
    private val composer: PageComposer,
    private val scan: MihonScan,
    /** The one call a series' description costs, made before the save that reuses it. */
    private val summaries: SummarySource? = null,
) : ChapterWriter {

    override suspend fun prepareSummary(chapterId: Long, sourceChapter: String?, sourceSeries: String?) {
        try {
            summaries?.prepare(chapterId, sourceChapter, sourceSeries)
        } catch (e: CancellationException) {
            // A cancel is the user saying stop, not the description failing. `runCatching` caught it with everything
            // else, so a batch cancelled while the description was being translated went on into the save he had
            // already cancelled and wrote the chapter anyway.
            throw e
        } catch (e: Throwable) {
            // Anything else is the description's own trouble: the save builds the description itself, which costs one
            // call rather than being wrong. That stays quiet.
        }
    }

    override suspend fun save(
        chapterId: Long,
        folder: String?,
        sourceSeries: String?,
        beside: Boolean,
        replace: Boolean,
        /** The chapter in the source tree, so its own ComicInfo can be copied rather than rebuilt. */
        sourceChapter: String?,
    ): ChapterSave {
        val chapter = repo.getChapter(chapterId) ?: return ChapterSave.Failed("chapter $chapterId is gone")
        val manga = repo.getManga(chapter.mangaId) ?: return ChapterSave.Failed("the chapter's series is gone")
        val pages = repo.pageList(chapterId)
        // The pages he accepted as they are. They are written as they are, and the written image carries the mark that
        // says so: the mark goes on the output only, never on the source, the clean layer or the page he reviews.
        val acceptedIds = settings.studioIgnoredPages().of(chapterId)
        // The folder the gate chose, or the series' own name: a " trans" batch writes beside the series it copies and
        // never into the folder that was already there.
        val seriesName = folder?.takeIf { it.isNotBlank() } ?: manga.title
        // A chapter that is not in its own list (deleted from under the screen) is named as the first, not the zeroth:
        // "Chapter 0" was the fallback name it got.
        val position = repo.chapterList(manga.id).indexOfFirst { it.id == chapter.id }.takeIf { it >= 0 }?.plus(1) ?: 1
        val name = ExportNames.chapterFolder(chapter, position)
        // Beside his chapter, never over it: the suffix is the same word a batch uses when it writes beside a series it
        // did not write, so a library with both reads as one shape.
        val written = if (beside) BatchPreflight.besideName(name) else name
        if (pages.isEmpty()) {
            return ChapterSave.Failed("no pages", written, manga.title, failure = SaveFailure.PAGE_FAILED, path = written)
        }
        val ready = destination.ready(settings.current().studioSaveTreeUri, settings.current().studioSaveFormat)
        val ok = when (ready) {
            is SaveDestination.Ready.Ok -> ready
            SaveDestination.Ready.NotChosen -> return ChapterSave.NotChosen
            SaveDestination.Ready.PermissionLost -> return ChapterSave.FolderGone
        }
        val order = repo.chapterList(manga.id)
        val source = SourceChapter(
            name = written,
            uri = Uri.EMPTY,
            format = ChapterFormat.FOLDER,
            number = chapter.number,
            title = chapter.title,
            pages = pages.size,
            size = 0L,
            info = null,
        )
        // JPEG, at the exporter's own quality, and named for it: a saved chapter is read by a reader, not edited, and
        // lossless PNG of a page of line art and screentone came out several times the size of what the site served -
        // a 9 MB chapter written back as tens of MB. The cover already goes through this same encoder.
        val names = pages.indices.map { ExportNames.pageFile(it, pages.size, PageQuality.JPEG.extension) }
        val lang = chapter.language ?: manga.tgtLang
        // The chapter is marked as this app's own work as it is written, so a folder moved or copied elsewhere still
        // answers "did Panelglass translate this?" from the chapter itself.
        // The series' own ComicInfo, copied from the folder the batch read rather than rebuilt, so every field this app
        // does not model survives into the library. LanguageISO is set to the language the pages are now in, because
        // that is the one field the copy would otherwise get wrong.
        val seriesInfo = sourceSeries
            ?.let { runCatching { scan.seriesInfo(Uri.parse(it)) }.getOrNull() }
            ?.let { ComicInfoXml.withMarker(ComicInfoXml.withLanguage(it, lang.code)).toByteArray(Charsets.UTF_8) }
        // The chapter's own file, copied rather than rebuilt: every field this app does not model survives - the writer,
        // the genre, the source page, the namespaced elements - and only what translating made wrong is changed. A real
        // Mihon chapter file has no LanguageISO and no PageCount at all, so both are added; a file that already says a
        // page count is corrected only when it disagrees. A source with no such file gets the four fields, as before.
        // The description is a property of the series: a translated one the app already has is reused as it is, and
        // nothing is translated here - the save path holds no engine, and a chapter is not the place to spend a call.
        val sourceInfo = sourceChapter?.let { runCatching { scan.chapterInfoXml(it) }.getOrNull() }
        // The source's own words, so a description already in this language can be told from a rewritten one.
        val sourceSummary = sourceInfo?.let { ComicInfo.parse(it).summary }
        // A series translated into the language it is already in needs nothing: the source's own description is the
        // right one, and asking for a translation of it would spend a call to get the same words back.
        val sameLanguage = manga.srcLang == lang
        val translatedSummary = if (sameLanguage) sourceSummary else (ready as? SaveDestination.Ready.Ok)
            ?.let { runCatching { it.save.translatedSummary(seriesName, lang, sourceSummary) }.getOrNull() }
        val chapterInfo = sourceInfo
            ?.let {
                val withSummary = translatedSummary?.let { s -> SummaryReuse.withSummary(it, s) } ?: it
                ComicInfoXml.withMarker(ComicInfoXml.withPageCount(ComicInfoXml.withLanguage(withSummary, lang.code), pages.size))
            }
            ?.toByteArray(Charsets.UTF_8)
        // The page is drawn into the destination as it is written: a batch holds one page in memory, never a chapter.
        val body: suspend (Int, OutputStream) -> Unit = { index, out ->
            val drawn = composer.write(
                pages[index], lang, out, PageQuality.JPEG, ExportContent.TRANSLATED,
                accepted = pages[index].id in acceptedIds,
            )
            if (!drawn) throw LocalSave.SaveFailed(LocalSave.SaveFailed.Reason.PAGE_FAILED, names[index])
        }
        return try {
            val written = when (ok.format) {
                SaveFormat.FOLDER -> ok.save.chapter(
                    seriesName, source, names, seriesInfo, replace = replace, chapterInfo = chapterInfo, body = body,
                )
                SaveFormat.CBZ -> ok.save.archive(
                    seriesName, source, names, seriesInfo, replace = replace, chapterInfo = chapterInfo, body = body,
                )
                SaveFormat.ZIP -> ok.save.archive(
                    seriesName, source, names, seriesInfo, extension = "zip", replace = replace, chapterInfo = chapterInfo, body = body,
                )
            }
            ChapterSave.Saved(
                written.chapterFolder, written.pages,
                wrote = if (written.ours) written.entry.ifEmpty { null } else null,
            )
        } catch (e: CancellationException) {
            // A cancel is the user's, not a save failure: LocalSave has already taken back what it wrote, so the
            // cancellation goes on to the caller instead of being reported as a problem with the chapter.
            throw e
        } catch (e: LocalSave.SaveFailed) {
            // A disk that fills up while a page is being written reaches here wrapped by the writer, and it is still the
            // one write failure with a fix the user can carry out: the row offers another folder, where "try again" is a
            // loop. The writer keeps the platform's own exception as the cause, so it is the cause that says which.
            val full = e.cause?.let { StorageSpace.isFull(it) } == true
            ChapterSave.Failed(
                "${e.reason.name} ${e.about}", written, manga.title,
                failure = if (full) SaveFailure.NO_SPACE else typed(e.reason), path = e.about,
            )
        } catch (e: java.io.IOException) {
            // A full device arrives as an IOException whose text carries the platform's own errno, and it is the one
            // write failure with a fix the user can carry out, so it is kept apart from the rest: "free space" is
            // advice, "try again" is a loop.
            val full = e.message.orEmpty().let { it.contains("ENOSPC") || it.contains("No space left", ignoreCase = true) }
            ChapterSave.Failed(e.message.orEmpty(), written, manga.title, failure = if (full) SaveFailure.NO_SPACE else SaveFailure.WRITE_FAILED)
        } catch (e: SecurityException) {
            ChapterSave.Failed(e.message.orEmpty(), written, manga.title, failure = SaveFailure.WRITE_FAILED)
        }
    }

    /**
     * Takes back a chapter this batch wrote into the picked folder. The destination is read again here, for the same
     * reason the save is: a cancel can come an hour after the batch started, and the folder's grant can be gone by then,
     * in which case nothing is removed and the batch says so rather than pretending the chapter is gone.
     */
    override suspend fun remove(wrote: String): Boolean {
        val ready = destination.ready(settings.current().studioSaveTreeUri, settings.current().studioSaveFormat)
        val ok = ready as? SaveDestination.Ready.Ok ?: return false
        return withContext(Dispatchers.IO) { ok.save.remove(wrote) }
    }

    /**
     * Removes a chapter of his from the save folder for good. The destination is read here and not remembered: the
     * grant can be gone, and a folder that cannot be reached is reported as still there rather than removed.
     */
    override suspend fun deleteForever(series: String, name: String): Boolean {
        val ready = destination.ready(settings.current().studioSaveTreeUri, settings.current().studioSaveFormat)
        val ok = ready as? SaveDestination.Ready.Ok ?: return false
        return runCatching { ok.save.deleteForever(series, name) }.getOrDefault(false)
    }
}

/** The writer's reason as the record keeps it, so the screen never has to read a name off the code. */
private fun typed(reason: LocalSave.SaveFailed.Reason): SaveFailure = when (reason) {
    LocalSave.SaveFailed.Reason.NO_LOCAL -> SaveFailure.NO_LOCAL
    LocalSave.SaveFailed.Reason.NO_SERIES_FOLDER -> SaveFailure.NO_SERIES_FOLDER
    LocalSave.SaveFailed.Reason.NO_CHAPTER_FOLDER -> SaveFailure.NO_CHAPTER_FOLDER
    LocalSave.SaveFailed.Reason.WRITE_FAILED -> SaveFailure.WRITE_FAILED
    LocalSave.SaveFailed.Reason.PAGE_FAILED -> SaveFailure.PAGE_FAILED
}
