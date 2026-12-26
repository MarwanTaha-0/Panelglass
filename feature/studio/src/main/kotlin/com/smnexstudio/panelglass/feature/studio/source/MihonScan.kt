package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.core.model.ChapterNumber
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.NaturalOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** How a chapter is stored: a folder of images, or one archive. */
enum class ChapterFormat {
    FOLDER, CBZ, ZIP, SEVEN_Z, CB7,

    /** A RAR archive: recognised, listed, and refused by the importer, exactly as a single pick refuses it. */
    RAR,

    /** Anything else a series folder may hold (a tar, an epub): listed, never read. */
    OTHER,
    ;

    /** Whether the importer can read a chapter in this format. */
    val readable: Boolean get() = this == FOLDER || this == CBZ || this == ZIP || this == SEVEN_Z || this == CB7
}

/**
 * One chapter of a series on disk: its number as printed, its own title, how many pages it holds and how it is stored.
 * Nothing here is a path: [uri] is the folder or the archive itself, and [name] is only ever used to label and order.
 */
data class SourceChapter(
    val name: String,
    val uri: Uri,
    val format: ChapterFormat,
    /** From the chapter's `ComicInfo.xml` `Number`, else from its folder name; null when it has neither. */
    val number: Float?,
    /** The chapter's own title: `ComicInfo` `Title`, else what the name says after the number. */
    val title: String,
    val pages: Int,
    val size: Long,
    val info: ComicInfo?,
    /** The first page, when the chapter is a folder of images; a series without a cover file borrows it. */
    val cover: Uri? = null,
) {
    /** The number as it is printed (`12`, `12.5`); null when the chapter has none. */
    val numberLabel: String? get() = ChapterNumber.label(number)

    val readable: Boolean get() = format.readable

    /** Whether [pages] has been read yet: an archive is counted when the series is opened, not while the list is read. */
    val pagesKnown: Boolean get() = pages >= 0
}

/**
 * One series found under the picked folder, with every chapter it holds. [key] is its path under the picked folder
 * (`local/Blue Box`, `downloads/MangaDex/Blue Box`), which is what a second scan recognises it by.
 */
data class SourceSeries(
    val name: String,
    val uri: Uri,
    val key: String,
    /** The series' own `ComicInfo.xml`, else the first chapter's (Mihon's own fallback order). */
    val info: ComicInfo?,
    val chapters: List<SourceChapter>,
    /** The series' `cover.*` file when it has one, else the first page of the first folder chapter. */
    val cover: Uri? = null,
) {
    val pages: Int get() = chapters.sumOf { if (it.pages > 0) it.pages else 0 }

    /** Whether every chapter's page count is in: a series of archives says so only once it has been opened. */
    val pagesKnown: Boolean get() = chapters.all { it.pagesKnown }

    val size: Long get() = chapters.sumOf { it.size }

    /** The title to show: the one `ComicInfo` names, else the folder's (a folder name may be sanitised). */
    val title: String get() = info?.series?.trim().orEmpty().ifEmpty { name }
}

/**
 * What a Mihon folder holds, read without writing anything. Both layouts are read the same way: a series is
 * `<picked>/local/<series>/` or `<picked>/downloads/<source>/<series>/`, its chapters are folders of images or single
 * archives, and the folder above a series (Mihon's source name) is recognised and skipped rather than listed as a
 * series itself. The picked folder may be any of the three levels — `Mihon`, `Mihon/local`, or one series — and the
 * same walk finds what is below it.
 *
 * Chapters come back in numeric order (`10`, `10.5`, `11`), from the numbers the chapters carry, never from the order
 * the folders sort in as text. Hidden entries (`.nomedia`, `.noxml`) and Mihon's `_tmp` leftovers are skipped, as
 * Mihon itself skips them. The scan only lists names and sizes: no page is read, so a series costs one listing per
 * folder and one archive index per archive.
 */
@Singleton
class MihonScan @Inject constructor(private val tree: SourceTree) {

    /** Every series under [root], by name; empty when it holds none. Throws [SourceGone] when it cannot be read. */
    suspend fun library(
        root: Uri,
        step: () -> Unit = {},
        /** Each series the moment it is found, so a folder of many gigabytes is useful before it is finished. */
        emit: (SourceSeries) -> Unit = {},
    ): List<SourceSeries> = withContext(Dispatchers.IO) {
        val found = ArrayList<SourceSeries>()
        val children = visible(tree.children(root))
        when (classify(children, step)) {
            Kind.SERIES -> found += series(tree.name(root), root, children, tree.name(root), step).also(emit)
            Kind.SOURCE -> children.filter { it.directory }.forEach { walk(it, it.name, 1, found, step, emit) }
            Kind.OTHER -> Unit
        }
        found.sortedWith(Comparator { a, b -> NaturalOrder.compare(a.name, b.name) })
    }

    private suspend fun walk(
        dir: SourceEntry,
        key: String,
        depth: Int,
        into: MutableList<SourceSeries>,
        step: () -> Unit,
        emit: (SourceSeries) -> Unit,
    ) {
        currentCoroutineContext().ensureActive()
        if (depth > MAX_DEPTH) return
        step()
        val children = visible(tree.children(dir.uri))
        when (classify(children, step)) {
            Kind.SERIES -> into += series(dir.name, dir.uri, children, key, step).also(emit)
            Kind.SOURCE -> children.filter { it.directory }.forEach { walk(it, "$key/${it.name}", depth + 1, into, step, emit) }
            Kind.OTHER -> Unit
        }
    }

    /**
     * What a folder is: a series when its chapters are directly inside it, the folder above series when its own
     * children are series, or neither. Told apart by one level of evidence: the first few child folders either hold
     * pages (so they are chapters, and this folder is a series) or hold folders or archives (so they are series, and
     * this one is the source level Mihon puts above them).
     */
    private suspend fun classify(children: List<SourceEntry>, step: () -> Unit = {}): Kind {
        if (children.isEmpty()) return Kind.OTHER
        val folders = children.filter { it.directory }
        if (folders.isEmpty()) return if (children.any { archiveFormat(it.name) != null }) Kind.SERIES else Kind.OTHER
        var probes = 0
        for (folder in folders) {
            // A folder that holds nothing says nothing: a chapter he cleared out, or one whose download never finished.
            // It used to spend the evidence, so three empty chapter folders made the series not a series at all.
            if (probes++ >= MAX_PROBES) break
            step()
            val inner = visible(tree.children(folder.uri))
            if (inner.isEmpty()) continue
            // A folder holding folders or archives holds series: a chapter is a folder of pages or one archive file.
            if (inner.any { it.directory || archiveFormat(it.name) != null }) return Kind.SOURCE
            if (inner.any { isPage(it.name) }) return Kind.SERIES
        }
        return Kind.OTHER
    }

    /**
     * A series folder's own `ComicInfo.xml`, exactly as it is written, or null when it has none.
     *
     * The bytes rather than the parsed fields: a save copies them into the folder it creates, so a publisher, a year or
     * any other field this app does not model arrives in the library as it was instead of being dropped by a rebuild.
     */
    suspend fun seriesInfo(series: Uri): String? {
        val own = runCatching { tree.children(series) }.getOrNull()
            ?.firstOrNull { !it.directory && it.name.equals(COMIC_INFO, ignoreCase = true) }
            ?: return null
        return tree.read(own.uri, ComicInfo.MAX_BYTES)
    }

    private suspend fun series(name: String, uri: Uri, children: List<SourceEntry>, key: String, step: () -> Unit): SourceSeries {
        val chapters = children.filter { isChapter(it) }
            .map { chapter(it, step) }
            .sortedWith(Comparator { a, b -> ChapterNumber.compare(a.number, a.name, b.number, b.name) })
        val own = children.firstOrNull { !it.directory && it.name.equals(COMIC_INFO, ignoreCase = true) }
        val info = own?.let { tree.read(it.uri, ComicInfo.MAX_BYTES) }?.let(ComicInfo::parse)
            ?: chapters.firstNotNullOfOrNull { it.info }
        val cover = children.firstOrNull { !it.directory && isCover(it.name) }?.uri
            ?: chapters.firstNotNullOfOrNull { it.cover }
        return SourceSeries(name, uri, key, info, chapters, cover)
    }

    private suspend fun chapter(entry: SourceEntry, step: () -> Unit): SourceChapter {
        step()
        val name = if (entry.directory) entry.name else entry.name.substringBeforeLast('.', entry.name)
        if (!entry.directory) {
            // An archive is not opened here. Indexing one costs as much as reading the rest of the folder put together -
            // a library of 6 GB of archives is minutes of work - and the list needs only its name, its size and its
            // format. Its page count and its ComicInfo arrive from [detail] when the series is opened.
            val format = archiveFormat(entry.name) ?: ChapterFormat.OTHER
            return SourceChapter(
                name = name,
                uri = entry.uri,
                format = format,
                number = ChapterNumber.parse(null, name),
                title = title(name),
                pages = PAGES_UNKNOWN,
                size = entry.size,
                info = null,
            )
        }
        val children = visible(tree.children(entry.uri))
        val pages = children.filter { !it.directory && isPage(it.name) }.sortedWith(Comparator { a, b -> NaturalOrder.compare(a.name, b.name) })
        // A folder chapter's own ComicInfo is one small file, and it carries the number and title the library was built
        // with. Only the archives are left unread here: indexing one is what a big folder costs.
        val info = children.firstOrNull { !it.directory && it.name.equals(COMIC_INFO, ignoreCase = true) }
            ?.let { tree.read(it.uri, ComicInfo.MAX_BYTES) }?.let(ComicInfo::parse)
        return SourceChapter(
            name = name,
            uri = entry.uri,
            format = ChapterFormat.FOLDER,
            number = ChapterNumber.parse(info?.number, name),
            title = info?.title?.trim().orEmpty().ifEmpty { title(name) },
            pages = pages.size,
            size = children.sumOf { it.size },
            info = info,
            cover = pages.firstOrNull()?.uri,
        )
    }

    /**
     * One series read in full: each archive indexed for its page count and its `ComicInfo.xml`, and each folder's own
     * `ComicInfo.xml` read.
     *
     * This is the work the list no longer does. It is asked for one series at a time, when that series is opened, so a
     * folder of many gigabytes costs nothing until he looks inside one series, and the chapters keep the order the list
     * gave them so nothing that points at a chapter by its place moves under it.
     */
    suspend fun detail(
        series: SourceSeries,
        step: () -> Unit = {},
        /** The series as each chapter is filled in, so a row's page count arrives without waiting for the whole series. */
        emit: (SourceSeries) -> Unit = {},
    ): SourceSeries = withContext(Dispatchers.IO) {
        val filled = ArrayList<SourceChapter>(series.chapters.size)
        for (chapter in series.chapters) {
            step()
            val done = when {
                chapter.format == ChapterFormat.FOLDER -> comicInfo(chapter.uri)?.let { chapter.copy(info = it) } ?: chapter
                !chapter.format.readable -> chapter.copy(pages = 0)
                else -> {
                    val archive = tree.archive(chapter.uri)
                    chapter.copy(pages = archive?.names?.count { isPage(it) } ?: 0, info = archive?.info)
                }
            }
            filled += done
            if (done != chapter) emit(series.copy(chapters = filled + series.chapters.drop(filled.size)))
        }
        series.copy(chapters = filled)
    }

    /**
     * A chapter's own `ComicInfo.xml`, as the file holds it, from a folder or from inside an archive; null when it has
     * none it can read. Read, never written: the copy the app makes of it goes into its own output, and the source
     * folder is not the app's to change.
     */
    suspend fun chapterInfoXml(uri: String): String? = withContext(Dispatchers.IO) {
        val chapter = Uri.parse(uri)
        val children = runCatching { tree.children(chapter) }.getOrNull()
        if (children != null) {
            val own = children.firstOrNull { !it.directory && it.name.equals(COMIC_INFO, ignoreCase = true) }
            if (own != null) return@withContext tree.read(own.uri, ComicInfo.MAX_BYTES)
        }
        runCatching { tree.archive(chapter) }.getOrNull()?.xml
    }

    /** A folder's own `ComicInfo.xml`, or null when it has none it can read. */
    private suspend fun comicInfo(directory: Uri): ComicInfo? {
        val children = runCatching { tree.children(directory) }.getOrNull() ?: return null
        val own = children.firstOrNull { !it.directory && it.name.equals(COMIC_INFO, ignoreCase = true) } ?: return null
        return tree.read(own.uri, ComicInfo.MAX_BYTES)?.let(ComicInfo::parse)
    }

    /**
     * A chapter's page files, in reading order: a folder's image files, or nothing for an archive, which the importer
     * reads whole from [SourceChapter.uri]. Only a batch needs this; a scan counts pages without listing them.
     */
    suspend fun pages(chapter: SourceChapter): List<Uri> = withContext(Dispatchers.IO) {
        if (chapter.format != ChapterFormat.FOLDER) return@withContext emptyList()
        visible(tree.children(chapter.uri))
            .filter { !it.directory && isPage(it.name) }
            .sortedWith(Comparator { a, b -> NaturalOrder.compare(a.name, b.name) })
            .map { it.uri }
    }

    private fun title(name: String): String = ChapterNumber.read(name).title

    /** A chapter: a folder of images, or one archive. Anything else a series folder holds is not a chapter. */
    private fun isChapter(entry: SourceEntry): Boolean = entry.directory || archiveFormat(entry.name) != null

    /** What the scan reads, as opposed to the series' own metadata and cover files. */
    private fun visible(entries: List<SourceEntry>): List<SourceEntry> = entries.filter { entry ->
        !entry.name.startsWith(".") &&
            !entry.name.endsWith("_tmp", ignoreCase = true) &&
            !entry.name.equals("Thumbs.db", ignoreCase = true)
    }

    private fun isCover(name: String): Boolean = name.substringBeforeLast('.', name).equals("cover", ignoreCase = true) && isPage(name)

    private enum class Kind { SERIES, SOURCE, OTHER }

    companion object {
        private const val COMIC_INFO = "ComicInfo.xml"

        /** A chapter whose page count has not been read yet: an archive the list pass deliberately does not open. */
        const val PAGES_UNKNOWN = -1

        /** How far below the picked folder a series can sit: `downloads/<source>/<series>` is three. */
        private const val MAX_DEPTH = 4

        /**
         * How many child folders are looked into before a folder is given up on.
         *
         * Three was the whole budget, and an empty chapter folder spent it: a series whose first three chapters were
         * empty - cleared out, or never finished downloading - was read as neither a series nor a source and vanished
         * from the library. An empty folder now costs a probe and says nothing, and the budget is what a folder with
         * this many children that all say nothing is worth looking into.
         */
        private const val MAX_PROBES = 32

        /** Extensions a page can have, as Mihon's own page loaders accept them. */
        private val PAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "jxl", "jp2", "heic", "heif", "jfif")

        fun isPage(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in PAGE_EXT

        /** The chapter format an archive's name promises; null for a name that is not an archive. */
        fun archiveFormat(name: String): ChapterFormat? = when (name.substringAfterLast('.', "").lowercase()) {
            "cbz" -> ChapterFormat.CBZ
            "zip" -> ChapterFormat.ZIP
            "cb7" -> ChapterFormat.CB7
            "7z" -> ChapterFormat.SEVEN_Z
            "rar", "cbr" -> ChapterFormat.RAR
            "tar", "cbt", "epub" -> ChapterFormat.OTHER
            else -> null
        }
    }
}
