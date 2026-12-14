package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.OnlineCovers
import com.smnexstudio.panelglass.core.model.BatchSource
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.feature.studio.importer.ImportRefused
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporter
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What a batch does before the translation starts: the series' row, the chapters copied in, and the cover he picked
 * written into the save folder.
 *
 * It is its own object so that this half of a batch can be run and checked without a translation engine behind it: what
 * it leaves on disk, the chapters and the cover file, is the whole of its work, and a test can read those files back.
 */
@Singleton
class BatchCopy @Inject constructor(
    private val scan: MihonScan,
    private val importer: StudioImporter,
    private val repo: StudioRepository,
    private val chapters: ChapterImport,
    private val covers: CoverChoices,
    private val online: OnlineCovers,
    private val saveDestination: SaveDestination,
    private val settings: SettingsRepository,
) {
    /**
     * Copies [chosen] in, writes [cover] into the save folder cropped to [crop], and returns where each copied chapter
     * came from, keyed by the chapter it became. An empty map means nothing was copied and the batch has nothing to run.
     *
     * [onDropped] gets each chapter that opened and held no page. It is not the same as a file left out of a chapter
     * that still arrived ([onSkipped]): the chapter itself is missing from the batch, and the caller is the only place
     * that can say so.
     *
     * [onChapter] is called with each chapter as the copy-in reaches it, before it is opened. A chapter the importer
     * refuses throws out of here, and the caller has nothing else that could name it.
     */
    suspend fun into(
        series: SourceSeries,
        chosen: List<SourceChapter>,
        cover: CoverPick?,
        crop: Pair<Float, Float>,
        folder: String?,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onSkipped: (Int) -> Unit = {},
        onDropped: (SourceChapter) -> Unit = {},
        onChapter: (SourceChapter) -> Unit = {},
    ): Map<Long, BatchSource> {
        val base = settings.settings.first()
        val info = series.info
        // Only what the series is, not what the file says about it: the summary, the writer, the artist, the genres and
        // the status are read from the folder's ComicInfo.xml when a screen shows them, and stored nowhere. A copy in
        // the row could only ever drift from the file it came from.
        val template = Manga(
            title = series.name.trim(),
            altTitle = info?.localizedSeries.orEmpty().trim(),
            srcLang = Lang.entries.firstOrNull { info != null && it.code.equals(info.languageIso, ignoreCase = true) } ?: base.defaultSourceLang,
            tgtLang = base.defaultTargetLang,
        )
        val existing = repo.allMangas().firstOrNull { it.title.trim().equals(template.title, ignoreCase = true) }
        var mangaId = existing?.id
        // What the copy-in had to leave behind, counted as it goes: a chapter whose folder held a file that is not a
        // page still arrives with fewer pages, and without this the batch would say nothing about it.
        var skipped = 0
        // Where each copied chapter came from, keyed by the chapter it became: a batch drops a chapter's pages once it
        // is saved and copies it back in only if it has to, so the record has to name the chapter in the tree.
        //
        // Insertion-ordered, because the caller starts the batch from these keys: a plain HashMap hands them back in
        // hash order, so a batch translated chapter 9 before chapter 3 and the list on screen counted 1 of 12 against
        // the wrong chapter. The copy-in walks [chosen] in order, so the map's order is the order he picked.
        val sources = LinkedHashMap<Long, BatchSource>()
        val copied = try {
            chapters.copy(
                madeManga = existing == null,
                chosen = chosen,
                onProgress = onProgress,
                onChapter = onChapter,
            ) { chapter ->
                val staging = try {
                    when (chapter.format) {
                        ChapterFormat.FOLDER -> importer.images(scan.pages(chapter)) { _, _ -> }
                        else -> importer.archive(chapter.uri) { _, _ -> }
                    }
                } catch (e: ImportRefused) {
                    // The importer refuses a chapter it could stage no page of rather than answering with an empty one, so
                    // a chapter that holds nothing readable arrives here as an exception. It is the same chapter this
                    // callback is for: it is handed back, and the batch carries on with the rest.
                    if (e.reason == ImportRefused.Reason.NO_PAGES) {
                        onDropped(chapter)
                        return@copy null
                    }
                    throw e
                }
                skipped += staging.skipped.size
                val pages = staging.pages.map { it.page }
                // A chapter that opened and held no page is dropped, and the batch is told: a series that comes back one
                // chapter short with nothing said about it reads as though the chapter was translated.
                if (pages.isEmpty()) {
                    onDropped(chapter)
                    return@copy null
                }
                val row = Chapter(mangaId = 0, number = chapter.number, title = chapter.title)
                val open = mangaId
                val id = if (open == null) {
                    repo.import(ImportTarget.NewManga(template, row), pages).also { mangaId = repo.getChapter(it)?.mangaId }
                } else {
                    repo.import(ImportTarget.NewChapter(open, row), pages)
                }
                sources[id] = BatchSource(
                    uri = chapter.uri.toString(),
                    name = chapter.name,
                    series = series.name,
                    format = chapter.format.name,
                    number = chapter.number,
                    title = chapter.title,
                    pages = chapter.pages,
                )
                id
            }
        } finally {
            onSkipped(skipped)
        }
        // The pair the series was copied in with goes into the record: a chapter this batch copies back in later has no
        // series row left to read it from, and rebuilding the series from the app's defaults would translate the rest of
        // it into the wrong language.
        mangaId?.let { id -> repo.getManga(id)?.let { m ->
            sources.replaceAll { _, source -> source.copy(srcLang = m.srcLang.code, tgtLang = m.tgtLang.code) }
        } }
        if (copied.chapterIds.isNotEmpty() && cover != null) {
            // A folder picture is read through the resolver; a catalogue one is fetched once, here, and never kept: the
            // address is all that was remembered, so nothing stale can be written days later.
            // The crop goes in here, on the way to the folder: the picture written is the one he framed on the cover
            // screen, not the whole image with a default window taken out of it.
            val bytes = when (cover) {
                is CoverPick.FromFolder -> covers.bytes(cover.uri, crop.first, crop.second)
                is CoverPick.FromCatalogue -> online.image(cover.cover.imageUrl)?.let { raw ->
                    covers.bytes(raw, crop.first, crop.second)
                }
                is CoverPick.FromPicture -> online.image(cover.url)?.let { raw ->
                    covers.bytes(raw, crop.first, crop.second)
                }
            }
            val now = settings.current()
            val ready = saveDestination.ready(now.studioSaveTreeUri, now.studioSaveFormat)
            // The cover goes in before the batch starts, and only into a folder that holds none: the write itself
            // refuses anything else, so nothing here can replace a cover this tool did not write. It goes into the
            // folder this batch writes into, which is the " trans" one when the gate sent it there.
            if (bytes != null && ready is SaveDestination.Ready.Ok) {
                val wrote = runCatching { ready.save.cover(folder ?: series.name, "cover.jpg", bytes) }
                    .getOrDefault(false)
                // The write refuses a folder that already holds a cover that is not ours. Said here, because a cover he
                // chose that never reached the folder has to be answerable from a log rather than silent.
                if (!wrote) {
                    android.util.Log.i("PanelglassCover", "cover refused series=${series.name} folder=${folder ?: series.name}")
                }
            } else {
                android.util.Log.i(
                    "PanelglassCover",
                    "cover skipped series=${series.name} folder=${folder ?: series.name} " +
                        "bytes=${bytes != null} ready=${ready::class.simpleName}",
                )
            }
        }
        return sources
    }
}
