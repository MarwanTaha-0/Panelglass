package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.model.ChapterNumber
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.FolderName
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.feature.studio.export.ExportNames
import com.smnexstudio.panelglass.feature.studio.export.ExportTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writing a finished chapter back into Mihon's own library, merged into whatever is already there.
 *
 * Mihon's local source reads `local/<series>/<chapter>/`, so that is where a batch writes. An existing series folder
 * is found by its name key rather than its exact string ([FolderName]), and an existing chapter folder by its number
 * rather than its name, so a series is never split in two and chapter 7 never becomes a second folder beside `007`.
 * Nothing the folder already holds is rewritten: an existing `.nomedia` is left alone, and a file this tool did not
 * write is never replaced.
 *
 * A chapter that fails halfway takes back everything it created, and a folder it created goes with them. A chapter
 * written again over a folder this tool made is the one exception, and it is not covered by that: its pages are written
 * over the ones already there, so a failure part-way through leaves the folder holding some of the new pages and some of
 * the old. Undoing that would mean writing under temporary names and swapping them in at the end; until then the caller
 * is told the write failed and which folder it was, and is not told the folder is unchanged.
 */
class LocalSave(private val target: ExportTarget) {

    /**
     * What a chapter's save produced: the folders it landed in, whether the series folder was already there, and the
     * entry this save created ([entry], empty when it could not be identified) with [ours] saying whether it was this
     * save that created it. [ours] is what a later removal is allowed to act on: a folder or file that was already in
     * the library belongs to the user, however recently it was written to.
     */
    data class Written(
        val seriesFolder: String,
        val chapterFolder: String,
        val pages: Int,
        // Read by tests only: kept as part of what a save reports about the folder it wrote into.
        val reusedSeriesFolder: Boolean,
        val reusedChapterFolder: Boolean,
        val entry: String = "",
        val ours: Boolean = false,
    )

    /** Why a save failed, in a form the report can print: a typed reason and the folder it was about. */
    class SaveFailed(val reason: Reason, val about: String, cause: Throwable? = null) : IOException("${reason.name}: $about", cause) {
        enum class Reason { NO_LOCAL, NO_SERIES_FOLDER, NO_CHAPTER_FOLDER, WRITE_FAILED, PAGE_FAILED }
    }

    /**
     * The folder series folders go in: the library's own `local`, found or made, or the picked folder itself.
     *
     * Mihon's local source reads `local/<series>/<chapter>`, so a save pointed at a Mihon root writes into the `local`
     * inside it. A save pointed at that `local` folder itself - or at a library folder that already holds series - used
     * to get a second `local` made inside it, one level deeper than the folder he was on. Which of the two the pick is
     * is read from the pick: a `local` child means a root, a name of `local` means the library folder, and a folder that
     * already holds series folders is the library too. Decided once per save from the folder itself, not guessed.
     */
    fun local(): String {
        val root = target.root
        val children = runCatching { target.list(root) }.getOrNull()
        children?.firstOrNull { it.isDir && it.name.equals(LOCAL, ignoreCase = true) }?.let { return it.id }
        val picked = root.substringAfterLast(':').substringAfterLast('/')
        if (picked.equals(LOCAL, ignoreCase = true)) return root
        if (children.orEmpty().any { it.isDir }) return root
        return target.folder(root, LOCAL)
    }

    /** The series folder for [series], reusing the one already there when its name matches by key. */
    fun seriesFolder(series: String): Pair<String, Boolean> {
        val local = local()
        val existing = runCatching { target.list(local) }.getOrElse { throw SaveFailed(SaveFailed.Reason.NO_LOCAL, local, it) }
            .firstOrNull { it.isDir && FolderName.key(it.name) == FolderName.key(series) }
        if (existing != null) return existing.id to true
        // Named the way the export side names a manga folder, with the same sanitiser and the same fallback. A ComicInfo
        // Series can be "Fate/stay night", and a name carrying a separator is a path below the series folder that no
        // listing ever shows again: the next run cannot find it, and every chapter piles up in a folder of its own.
        return target.folder(local, ExportNames.sanitize(series.trim(), MANGA_FALLBACK)) to false
    }

    /**
     * Writes [pages] into the series' chapter folder, one page per [body] call, and returns where they landed. A
     * failure removes everything this call created, so a half-written chapter is never left on disk.
     */
    suspend fun chapter(
        series: String,
        chapter: SourceChapter,
        pages: List<String>,
        seriesInfo: ByteArray? = null,
        replace: Boolean = false,
        /** The chapter's own ComicInfo.xml, copied from the source and corrected; null builds the four fields instead. */
        chapterInfo: ByteArray? = null,
        body: suspend (index: Int, out: OutputStream) -> Unit,
    ): Written {
        if (pages.isEmpty()) throw SaveFailed(SaveFailed.Reason.PAGE_FAILED, chapter.name)
        val (seriesDir, reusedSeries) = seriesFolder(series)
        // The folder's own list, read once: what it already holds decides what here is this tool's to write into, and a
        // listing that cannot be read is not the same answer as a folder that holds nothing.
        val existing = runCatching { target.list(seriesDir) }
            .getOrElse { throw SaveFailed(SaveFailed.Reason.NO_CHAPTER_FOLDER, seriesDir, it) }
        val found = chapter.number?.let { number ->
            existing.firstOrNull { it.isDir && ChapterNumber.read(it.name).number == number }
        }
        // A chapter folder is written into again only when this tool made it, or when the gate's "run it anyway" answer
        // for this chapter said so. One the user's own tool made is never replaced, however well its number matches: an
        // answer nobody gave is not permission, and a page he made is not ours to lose.
        // Whether the folder is this tool's own work. It decides two things: that the folder may be written into again,
        // and that the pages it no longer holds are this tool's to take away.
        val mine = found != null && isOurs(found.id)
        val reuse = found != null && (replace || mine)
        val dir = if (reuse && found != null) {
            found.id
        } else {
            target.folder(seriesDir, freeChapterName(existing, chapter.name))
        }
        val reusedChapter = reuse
        val created = ArrayList<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>()
        // Pages moved aside while the staged ones take their names, with the names they belong under: put back if the
        // swap stops half-way, so a rewritten chapter is the one that was there or the one being written, never a mix.
        val aside = ArrayList<Pair<com.smnexstudio.panelglass.feature.studio.export.ExportEntry, String>>()
        try {
            // A series folder this call created is this call's to take back: a failed chapter must not leave an empty
            // series behind in the library, which is what the user would see as a series with nothing in it.
            if (!reusedSeries) created += com.smnexstudio.panelglass.feature.studio.export.ExportEntry(seriesDir, series.trim(), true)
            if (!reusedChapter) created += com.smnexstudio.panelglass.feature.studio.export.ExportEntry(dir, chapter.name, true)
            // A chapter folder this tool created carries a marker, so a later batch can tell its own output from the
            // user's own rips without a database: only what carries the marker may be replaced.
            if (!reusedChapter) write(dir, OURS, "application/octet-stream", created) { }
            // The series folder this save made is hidden from the gallery before its first page lands in it. A folder
            // that was already there gets the chapters and nothing else, marker included.
            if (!reusedSeries) hideFromGallery(seriesDir, created)
            // The series' own ComicInfo goes in with the folder it describes, and only into a folder this call made: a
            // series that was already there keeps the file it had, however stale, because it is not ours to rewrite.
            if (!reusedSeries && seriesInfo != null) {
                write(seriesDir, COMIC_INFO, "text/xml", created) { out -> out.write(seriesInfo) }
            }
            // A chapter written again over its own folder stages its pages: each goes down under a name of its own and
            // takes its real name only once every page is written. Written over the old ones directly, a failure
            // part-way left the folder holding a new first page beside the old third, a chapter that is neither the one
            // that was there nor the one being written, with nothing in it saying which page came from where.
            val staged = ArrayList<Pair<com.smnexstudio.panelglass.feature.studio.export.ExportEntry, String>>()
            pages.forEachIndexed { index, name ->
                if (mine) {
                    val temp = name + STAGED
                    write(dir, temp, mimeOf(name), created) { out -> body(index, out) }
                    val entry = runCatching { target.find(dir, temp) }.getOrNull()
                        ?: throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, dir)
                    staged += entry to name
                } else {
                    write(dir, name, mimeOf(name), created) { out -> body(index, out) }
                }
            }
            if (mine) {
                // Every page is down: the old ones go and the staged ones take their names. A page left behind by an
                // earlier, longer write would be read back as part of the chapter (Mihon takes every image in the folder
                // as a page), so it goes too. Only a folder this tool made, and only names that are its own pages.
                for ((entry, name) in staged) {
                    // The page that is there is moved aside rather than deleted, so a failure between the two steps
                    // leaves it recoverable instead of gone: it comes back under its own name in the catches below.
                    runCatching { target.find(dir, name) }.getOrNull()?.let { old ->
                        val moved = target.rename(old, name + STAGED_OLD) ?: throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, dir)
                        aside += moved to name
                    }
                    val renamed = target.rename(entry, name) ?: throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, dir)
                    // What the undo would delete is the page under the name it took, not the staged one it no longer is.
                    created.replaceAll { if (it.id == entry.id) renamed else it }
                }
                // Every page is in place: the ones that were moved aside are this save's to take away now.
                aside.forEach { (old, _) -> runCatching { target.delete(old) } }
                dropStalePages(dir, pages)
            }
            // Mihon's local source reads a chapter's number and title from this file; only a folder this call created
            // gets one, so a folder that was already there keeps whatever it had.
            if (!reusedChapter) {
                val info = chapterInfo ?: ComicInfo(
                    series = series.trim(),
                    number = chapter.numberLabel.orEmpty(),
                    title = chapter.title,
                    pageCount = pages.size,
                ).toXml().toByteArray()
                write(dir, COMIC_INFO, "text/xml", created) { out -> out.write(info) }
            }
        } catch (e: CancellationException) {
            // The user cancelled while this chapter was being written. Cancellation is not a failure to report, but it
            // is still a reason to leave nothing half-written behind, so the undo runs and the cancellation carries on.
            restoreAside(aside)
            undo(created)
            throw e
        } catch (e: SaveFailed) {
            restoreAside(aside)
            undo(created)
            throw e
        } catch (e: IOException) {
            restoreAside(aside)
            undo(created)
            throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, dir, e)
        } catch (e: SecurityException) {
            restoreAside(aside)
            undo(created)
            throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, dir, e)
        }
        return Written(seriesDir, dir, pages.size, reusedSeries, reusedChapter, entry = dir, ours = !reusedChapter)
    }

    /** Whether [chapterDir] is a folder this tool made: it carries the marker written beside its pages when it was. */
    private fun isOurs(chapterDir: String): Boolean =
        runCatching { target.list(chapterDir) }.getOrDefault(emptyList()).any { it.name == OURS }

    /**
     * The name a chapter's new folder gets: its own, or one with [BESIDE] after it when a folder of that name is in the
     * way. Never a name the series folder already holds, so creating this folder cannot write into one that is there.
     */
    private fun freeChapterName(existing: List<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>, name: String): String {
        // Sanitised here rather than at the call site, so the name this creates and the name a later run compares
        // against are the same string: a chapter titled "Ch 1/2" would otherwise be a path the folder never lists.
        val base = ExportNames.sanitize(name, "Chapter")
        if (existing.none { it.name.equals(base, ignoreCase = true) }) return base
        for (n in 1..MAX_TRIES) {
            val suffix = if (n == 1) BESIDE else "$BESIDE $n"
            val candidate = ExportNames.cut(base, ExportNames.MAX_NAME - suffix.length).trimEnd('.', ' ') + suffix
            if (existing.none { it.name.equals(candidate, ignoreCase = true) }) return candidate
        }
        return ExportNames.cut(base, ExportNames.MAX_NAME - 12).trimEnd('.', ' ') + "$BESIDE $MAX_TRIES"
    }

    /**
     * Removes the page files of a folder this tool wrote that the chapter no longer has.
     *
     * Pages are named by how many there are (`001.png` … `020.png`), so a chapter that comes back shorter leaves the
     * tail of the last write behind, and every image in the folder is a page to Mihon. Nothing else in the folder is
     * ever removed: a name that is not one of this tool's own page files is left exactly where it is. A part left by a
     * killed write goes with them - it is this tool's own name, and it is not a page.
     */
    private fun dropStalePages(dir: String, names: List<String>) {
        val keep = names.toSet()
        runCatching { target.list(dir) }.getOrDefault(emptyList())
            .filter { !it.isDir && it.name !in keep && (ExportNames.isPageFile(it.name) || ExportNames.isPageFile(it.name.removeSuffix(ExportNames.PART))) }
            .forEach { stale -> runCatching { target.delete(stale) } }
    }

    /**
     * Puts `.nomedia` in a folder this save is making, unless one is already there.
     *
     * Only the path that creates the folder calls this: a folder holding translated pages must not reach the gallery,
     * and a folder that was already there is not written into beyond the chapters themselves. A failure to write the
     * marker does not fail the save: the pages are the work, and a folder that is visible is reported rather than
     * costing him the chapter.
     */
    private suspend fun hideFromGallery(dir: String, created: MutableList<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>? = null) {
        val listing = runCatching { target.list(dir) }.getOrElse { return }
        if (listing.any { it.name.equals(NOMEDIA, ignoreCase = true) }) return
        runCatching { write(dir, NOMEDIA, "application/octet-stream", created ?: mutableListOf()) { } }
            .onFailure { android.util.Log.i("PanelglassSave", "no .nomedia in $dir: ${it.message}") }
    }

    /**
     * Writes [name] into [dir] and records the entry it created, so a failure can take it back; null when nothing
     * appeared under that name, which is a write the destination reported as done without doing.
     */
    private suspend fun write(
        dir: String,
        name: String,
        mime: String,
        created: MutableList<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>,
        body: suspend (OutputStream) -> Unit,
    ): com.smnexstudio.panelglass.feature.studio.export.ExportEntry? {
        // A file that was already there is the user's, however recently it was written: what this save created can be
        // taken back, and what it replaced cannot. Said by the name rather than by the entry's id, which a destination
        // that writes through a temporary file hands out fresh every time.
        val existed = runCatching { target.find(dir, name) }.getOrNull() != null
        val before = runCatching { target.list(dir).map { it.id } }.getOrDefault(emptyList())
        target.write(dir, name, mime, body)
        val entry = runCatching { target.list(dir).firstOrNull { it.id !in before } }.getOrNull()
        if (entry != null && !existed) created += entry
        return entry
    }

    /** Removes what this call created, newest first; a folder goes only once its own contents are gone. */
    /** Puts back every page the swap moved aside, so the chapter that was there is whole again. */
    private fun restoreAside(aside: List<Pair<com.smnexstudio.panelglass.feature.studio.export.ExportEntry, String>>) {
        aside.forEach { (entry, name) -> runCatching { target.rename(entry, name) } }
    }

    private fun undo(created: List<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>) {
        created.asReversed().forEach { runCatching { target.delete(it) } }
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "avif" -> "image/avif"
        else -> "image/jpeg"
    }

    /**
     * Writes the series' cover file into a series folder this call creates, and answers whether it did.
     *
     * A folder that was already there is not written into at all: false, and nothing on disk changes. It writes only
     * where the folder has no cover at all. A cover that is already there is left exactly as it is,
     * including the first page Mihon borrows when a series has none: the destination side cannot read a file's bytes
     * yet, so it cannot tell a borrowed page from a cover someone chose, and overwriting on a guess would destroy work
     * that is not ours. Replacing a borrowed page needs a read path on the destination first.
     */
    suspend fun cover(series: String, name: String, bytes: ByteArray): Boolean {
        val (dir, reused) = seriesFolder(series)
        // A cover belongs to the making of a folder. Into a folder that was already there this tool writes the chapters
        // and nothing else - no cover, no marker - so an existing folder is answered here and left exactly as it is.
        if (reused) return false
        val children = runCatching { target.list(dir) }.getOrDefault(emptyList())
        val existing = children.firstOrNull { entry ->
            !entry.isDir && entry.name.substringBeforeLast('.', "").equals("cover", ignoreCase = true)
        }
        // Only nothing, or Mihon's borrowed first page, may be replaced; a cover someone chose is never touched.
        val state = coverState(dir, existing?.name, children)
        if (state == BatchPreflight.CoverState.NOT_OURS) return false
        // A borrowed page is replaced in place, under the name it already has, so the folder never ends up with two.
        val written = existing?.name ?: name
        val created = mutableListOf<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>()
        try {
            // The cover is a picture in a folder of translated pages, and this is the step that makes that folder
            // first: it is hidden here, before the picture, so a batch that stops before its first chapter still
            // leaves a folder the gallery does not read.
            hideFromGallery(dir, created)
            write(dir, written, mimeOf(written), created) { out -> out.write(bytes) }
        } catch (e: java.io.IOException) {
            undo(created)
            throw e
        }
        return true
    }

    /**
     * Writes the chapter as one archive, `<chapter>.cbz` or `<chapter>.zip` ([extension]), beside the folder chapters
     * of its series. The archive holds the pages, the chapter's `ComicInfo.xml` and the marker this tool leaves in
     * what it wrote, so a later batch can tell it apart.
     *
     * It is built under a name of its own and only takes the chapter's name once it is whole: a cancel, a page that
     * cannot be drawn or a device with no room then leaves an archive that was already there exactly as it was, where
     * writing straight into the chapter's name cut it down to whatever had been written by then.
     *
     * [replace] is the gate's "run it anyway" answer and nothing else. An archive already under that name is the
     * user's, so without that answer this save writes its own beside it, under a free name, the way a chapter folder
     * is written beside one that is there: an answer nobody gave never costs him the file he had.
     */
    suspend fun archive(
        series: String,
        chapter: SourceChapter,
        pages: List<String>,
        seriesInfo: ByteArray? = null,
        extension: String = "cbz",
        replace: Boolean = false,
        /** As [chapter]'s: the source chapter's own file, copied and corrected, or null for the four fields. */
        chapterInfo: ByteArray? = null,
        body: suspend (index: Int, out: OutputStream) -> Unit,
    ): Written {
        if (pages.isEmpty()) throw SaveFailed(SaveFailed.Reason.PAGE_FAILED, chapter.name)
        val (seriesDir, reusedSeries) = seriesFolder(series)
        // A file name inside the series folder, sanitised exactly as a folder's is: a separator in it is a path the
        // folder never shows, so the next run would write a second archive beside the one it cannot see.
        val name = ExportNames.sanitize(chapter.name, "Chapter") + "." + extension
        // What the folder already holds decides where this save may write, so a folder that cannot be listed is a
        // failed save rather than a folder guessed to be empty.
        val children = runCatching { target.list(seriesDir) }
            .getOrElse { throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, seriesDir, it) }
        val inTheWay = children.firstOrNull { !it.isDir && it.name.equals(name, ignoreCase = true) }
        // Only the gate's answer for this chapter lets this save write over an archive that is already there.
        val replacing = inTheWay != null && replace
        val written = if (inTheWay == null || replacing) name else freeArchiveName(children, name)
        val created = ArrayList<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>()
        // Pages moved aside while the staged ones take their names, with the names they belong under: put back if the
        // swap stops half-way, so a rewritten chapter is the one that was there or the one being written, never a mix.
        val aside = ArrayList<Pair<com.smnexstudio.panelglass.feature.studio.export.ExportEntry, String>>()
        try {
            if (!reusedSeries) created += com.smnexstudio.panelglass.feature.studio.export.ExportEntry(seriesDir, series.trim(), true)
            if (!reusedSeries && seriesInfo != null) {
                write(seriesDir, COMIC_INFO, "text/xml", created) { out -> out.write(seriesInfo) }
            }
            // The marker goes inside the series folder, beside the cover, where the folder format already puts it: a
            // .nomedia hides the images of the folder it sits in, so a library saved as archives stops being visible
            // to the media scanner without a file appearing next to the manhwa folders. Only into a folder this save
            // made: one that was already there gets the archives and nothing else.
            if (!reusedSeries) hideFromGallery(seriesDir, created)
            // The archive is built under a name of its own. A copy left by a save that died in the middle of one is
            // this tool's own and is cleared first: a listing that already held the name would hide the new file.
            val stagedName = "." + written + PART
            runCatching { target.find(seriesDir, stagedName)?.let { target.delete(it) } }
            val staged = write(seriesDir, stagedName, ARCHIVE_MIME, created) { out ->
                val zip = ZipOutputStream(out).apply { setLevel(Deflater.BEST_SPEED) }
                pages.forEachIndexed { index, page ->
                    zip.putNextEntry(ZipEntry(page))
                    body(index, zip)
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry(COMIC_INFO))
                zip.write(
                    chapterInfo ?: ComicInfo(
                        series = series.trim(), number = chapter.numberLabel.orEmpty(), title = chapter.title, pageCount = pages.size,
                    ).toXml().toByteArray(),
                )
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(OURS))
                zip.closeEntry()
                zip.finish()
            } ?: throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, seriesDir)
            // Whole, and only now given its name: the archive it replaces is put back if that last step is refused.
            val placed = place(seriesDir, staged, written, if (replacing) inTheWay else null)
                ?: throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, seriesDir)
            created.remove(staged)
            created += placed
        } catch (e: CancellationException) {
            undo(created)
            throw e
        } catch (e: SaveFailed) {
            undo(created)
            throw e
        } catch (e: IOException) {
            undo(created)
            throw SaveFailed(SaveFailed.Reason.WRITE_FAILED, seriesDir, e)
        }
        return Written(
            seriesDir, "$seriesDir/$written", pages.size, reusedSeries, reusedChapterFolder = false,
            entry = created.lastOrNull()?.id.orEmpty(), ours = !replacing,
        )
    }

    /**
     * Puts the whole file [staged] in place as [name], and answers the entry it became, or null when the destination
     * would not take it.
     *
     * [replacing] is the archive already under that name, and only the gate's own answer brings one here: it is moved
     * aside first and deleted only once the new file holds the name, so a destination that refuses the last rename
     * still has the user's archive to put back under its own name. A destination that cannot rename at all fails
     * here, with nothing of the user's changed.
     */
    private fun place(
        dir: String,
        staged: com.smnexstudio.panelglass.feature.studio.export.ExportEntry,
        name: String,
        replacing: com.smnexstudio.panelglass.feature.studio.export.ExportEntry?,
    ): com.smnexstudio.panelglass.feature.studio.export.ExportEntry? {
        if (replacing == null) return target.rename(staged, name)
        // A name only this call makes. A copy a save that died between the two renames left there is older than the
        // archive in the way, and it would be in the way of the first rename itself.
        val aside = "." + name + ASIDE
        runCatching { target.find(dir, aside)?.let { target.delete(it) } }
        val moved = target.rename(replacing, aside) ?: return null
        val placed = target.rename(staged, name)
        if (placed == null) {
            runCatching { target.rename(moved, name) }
            return null
        }
        runCatching { target.delete(moved) }
        return placed
    }

    /**
     * The name an archive gets when one is already there and this save may not replace it: its own with the word a
     * chapter folder written beside another carries, or one with a number after that, and never a name the series
     * folder already holds.
     */
    private fun freeArchiveName(
        existing: List<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>,
        name: String,
    ): String {
        val base = name.substringBeforeLast('.')
        val extension = name.substringAfterLast('.')
        for (n in 1..MAX_TRIES) {
            val suffix = if (n == 1) BESIDE else "$BESIDE $n"
            val candidate = ExportNames.cut(base, ExportNames.MAX_NAME - suffix.length).trimEnd('.', ' ') + suffix + "." + extension
            if (existing.none { it.name.equals(candidate, ignoreCase = true) }) return candidate
        }
        return ExportNames.cut(base, ExportNames.MAX_NAME - 12).trimEnd('.', ' ') + "$BESIDE $MAX_TRIES." + extension
    }

    /**
     * Takes back the entry [entry] this tool created: the chapter folder with everything inside it, or the archive file.
     *
     * It goes deepest first because a document provider only deletes a folder once it is empty. Nothing here decides
     * what is allowed to go: only an entry the batch recorded as this tool's own write ever reaches this call.
     */
    fun remove(entry: String): Boolean {
        if (entry.isBlank()) return false
        val children = runCatching { target.list(entry) }.getOrDefault(emptyList())
        var ok = true
        children.forEach { child ->
            if (child.isDir) ok = remove(child.id) && ok
            else if (runCatching { target.delete(child) }.isFailure) ok = false
        }
        val gone = runCatching { target.delete(com.smnexstudio.panelglass.feature.studio.export.ExportEntry(entry, "", true)) }.isSuccess
        return gone && ok
    }

    /**
     * Deletes the chapter [name] in [series] for good, and says whether it is gone.
     *
     * Mihon's own bin keeps a deleted chapter for fifteen days, but the save folder is a tree this app only writes
     * into: there is no bin here, so nothing removed through this call can be brought back. That is why the sheet asks
     * for this answer by the folder's exact name, in a confirmation of its own, and never preselects it. A false answer
     * means the folder is still on disk, and a batch that was told to remove it must not go on as though it were gone.
     */
    fun deleteForever(series: String, name: String): Boolean {
        val local = runCatching { target.list(local()) }.getOrDefault(emptyList())
        val seriesDir = local.firstOrNull { it.isDir && FolderName.key(it.name) == FolderName.key(series) }
            ?: return false
        val entry = runCatching { target.list(seriesDir.id) }.getOrDefault(emptyList())
            .firstOrNull { FolderName.key(it.name) == FolderName.key(name) } ?: return false
        val removed = remove(entry.id)
        // Asked of the folder rather than trusted from the removal: a document provider can refuse a delete without
        // raising anything, so the name still being listed is the only proof that it did not go.
        val stillThere = runCatching { target.list(seriesDir.id) }.getOrDefault(emptyList())
            .any { FolderName.key(it.name) == FolderName.key(name) }
        return removed && !stillThere
    }

    /**
     * The series folder's own `ComicInfo.xml`, as it is written, or null when the folder holds none.
     *
     * Read, never remembered: the file is the record, and a screen that shows the writer or the year reads them here
     * each time it opens rather than from a copy that could have drifted.
     */
    suspend fun seriesInfo(series: String): String? {
        val (dir, _) = seriesFolder(series)
        val entry = runCatching { target.list(dir) }.getOrDefault(emptyList())
            .firstOrNull { !it.isDir && it.name.equals(COMIC_INFO, ignoreCase = true) } ?: return null
        return target.read(dir, entry.name)?.toString(Charsets.UTF_8)
    }

    /**
     * The translated Summary this series already has in the app's own output, or null when it has none.
     *
     * Read from the files the app wrote itself: the series' ComicInfo.xml, then the chapter folders beside it. A file the
     * app did not write is never a source, and neither is a Summary the app copied rather than translated - [SummaryReuse]
     * answers both questions from the file itself. Archives are not opened here: reuse is a saving, not a reason to
     * unpack a chapter, and the series file or a folder chapter answers it when either exists.
     */
    suspend fun translatedSummary(series: String, tgt: Lang, sourceSummary: String? = null): String? = withContext(Dispatchers.IO) {
        // Read-only, and deliberately so: [seriesFolder] creates the folder when it is missing, and a save that finds a
        // folder it made itself a moment earlier takes it for one that was already there - which is exactly what stops
        // the gallery hiding and the marker being written. Looking for a description must not change the library.
        val local = local()
        val dir = runCatching { target.list(local) }.getOrDefault(emptyList())
            .firstOrNull { it.isDir && FolderName.key(it.name) == FolderName.key(series) }?.id
            ?: return@withContext null
        val own = runCatching { target.list(dir) }.getOrDefault(emptyList())
        own.firstOrNull { !it.isDir && it.name.equals(COMIC_INFO, ignoreCase = true) }
            ?.let { target.read(dir, it.name)?.toString(Charsets.UTF_8) }
            ?.let { SummaryReuse.translated(it, tgt, sourceSummary) }
            ?.let { return@withContext it }
        for (child in own.filter { it.isDir }) {
            val info = runCatching { target.list(child.id) }.getOrDefault(emptyList())
                .firstOrNull { !it.isDir && it.name.equals(COMIC_INFO, ignoreCase = true) } ?: continue
            val xml = target.read(child.id, info.name)?.toString(Charsets.UTF_8) ?: continue
            SummaryReuse.translated(xml, tgt, sourceSummary)?.let { return@withContext it }
        }
        null
    }

    /**
     * Puts [summary] into the series' ComicInfo.xml, and only when that file is the app's own: a file the user or Mihon
     * wrote is never touched, and a series with no file at all gets none - the chapter's own file carries the
     * description instead, and the next save finds it there.
     */
    suspend fun writeSummary(series: String, summary: String): Boolean = withContext(Dispatchers.IO) {
        val local = local()
        val dir = runCatching { target.list(local) }.getOrDefault(emptyList())
            .firstOrNull { it.isDir && FolderName.key(it.name) == FolderName.key(series) }?.id ?: return@withContext false
        val own = runCatching { target.list(dir) }.getOrDefault(emptyList())
            .firstOrNull { !it.isDir && it.name.equals(COMIC_INFO, ignoreCase = true) } ?: return@withContext false
        val xml = target.read(dir, own.name)?.toString(Charsets.UTF_8) ?: return@withContext false
        if (!ComicInfoXml.isMarked(xml)) return@withContext false
        val updated = SummaryReuse.withSummary(xml, summary)
        runCatching { target.write(dir, own.name, "text/xml") { it.write(updated.toByteArray(Charsets.UTF_8)) } }
        true
    }

    /** Whether the library already holds a folder with this name, matched the way a series folder is matched. */
    suspend fun hasFolder(name: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { target.list(local()) }.getOrDefault(emptyList())
            .any { it.isDir && FolderName.key(it.name) == FolderName.key(name) }
    }

    /**
     * What the series folder already holds, in the shape the pre-flight asks its questions about: its chapter folders
     * with their numbers, whether one is this tool's own output (it carries the marker), and whether the folder is
     * marked `.nomedia`. Null when there is no series folder yet, which is the new-series path.
     */
    suspend fun destination(series: String): BatchPreflight.Destination? = withContext(Dispatchers.IO) {
        val local = runCatching { target.list(local()) }.getOrDefault(emptyList())
        val folder = local.firstOrNull { it.isDir && FolderName.key(it.name) == FolderName.key(series) } ?: return@withContext null
        val children = runCatching { target.list(folder.id) }.getOrDefault(emptyList())
        val chapters = children.mapNotNull { entry ->
            when {
                entry.isDir -> {
                    val inside = runCatching { target.list(entry.id) }.getOrDefault(emptyList())
                    BatchPreflight.ExistingChapter(entry.name, ChapterNumber.read(entry.name).number, ours = inside.any { it.name == OURS })
                }
                // An archive this tool wrote carries the same marker inside it, but the destination side cannot read
                // an archive yet, so it is reported as not ours: the pre-flight then asks before replacing it, which
                // is the safe side of not knowing.
                entry.name.substringAfterLast('.', "").lowercase() in ARCHIVES -> BatchPreflight.ExistingChapter(
                    name = entry.name.substringBeforeLast('.'),
                    number = ChapterNumber.read(entry.name.substringBeforeLast('.')).number,
                    ours = false,
                )
                else -> null
            }
        }
        val cover = children.firstOrNull { !it.isDir && it.name.substringBeforeLast('.', "").equals("cover", ignoreCase = true) }
        BatchPreflight.Destination(
            folderName = folder.name,
            chapters = chapters,
            hasNomedia = children.any { it.name.equals(NOMEDIA, ignoreCase = true) },
            cover = coverState(folder.id, cover?.name, children),
        )
    }

    /**
     * What the cover in the series folder is: none, Mihon's borrowed first page, or one we did not write.
     *
     * Mihon writes the first page of the first chapter as a series' cover when nothing else is there, so a byte-identical
     * copy is that fallback and not a choice, and it can be replaced. Anything else is left alone: a cover could be
     * someone's work, and a destination that cannot read cannot tell a good one from a bad one, so "cannot tell" is
     * reported as one we did not write.
     */
    private fun coverState(folderId: String, coverName: String?, children: List<com.smnexstudio.panelglass.feature.studio.export.ExportEntry>): BatchPreflight.CoverState {
        if (coverName == null) return BatchPreflight.CoverState.NONE
        val coverBytes = target.read(folderId, coverName) ?: return BatchPreflight.CoverState.NOT_OURS
        val firstChapter = children.firstOrNull { it.isDir } ?: return BatchPreflight.CoverState.NOT_OURS
        // The chapter's own first page: an image, not the marker or the ComicInfo written beside it, and a folder's
        // listing has no promised order, so the extension decides rather than the position.
        val page = runCatching { target.list(firstChapter.id) }.getOrDefault(emptyList())
            .filter { !it.isDir && it.name.substringAfterLast('.', "").lowercase() in PAGES }
            .minByOrNull { it.name } ?: return BatchPreflight.CoverState.NOT_OURS
        val pageBytes = target.read(firstChapter.id, page.name) ?: return BatchPreflight.CoverState.NOT_OURS
        return if (BatchPreflight.borrowedCover(coverBytes, pageBytes)) {
            BatchPreflight.CoverState.BORROWED_FIRST_PAGE
        } else {
            BatchPreflight.CoverState.NOT_OURS
        }
    }

    private companion object {
        const val LOCAL = "local"

        /**
         * What a staged page is called while a rewritten chapter is being written: beside its own name, so a folder
         * holding one is a folder mid-write, and never a name Mihon reads as a page.
         */
        const val STAGED = ".staged"

        /** What a page is called while the staged one takes its name: put back if the swap stops half-way. */
        const val STAGED_OLD = ".staged-old"
        const val NOMEDIA = ExportNames.NO_MEDIA

        /** The marker a chapter folder this tool created carries; nothing else in the library has one. */
        const val OURS = ".panelglass"

        /** What a series folder is called when its name leaves nothing behind, as the export side names a manga. */
        const val MANGA_FALLBACK = "Manga"

        /** What a chapter's folder is called when one of its own name is already there, and how many times it may grow. */
        const val BESIDE = " trans"
        const val MAX_TRIES = 99

        const val COMIC_INFO = "ComicInfo.xml"

        /** What an archive is announced as: the type a chapter written as one file has. */
        const val ARCHIVE_MIME = "application/vnd.comicbook+zip"

        /**
         * What a save leaves beside an archive while it is being built, and where the archive it replaces waits until
         * the new one holds the name: `.Chapter 3.cbz.part` and `.Chapter 3.cbz.old`, both hidden from a file browser.
         */
        const val PART = ".part"
        const val ASIDE = ".old"

        /** Image extensions a chapter's pages carry; the cover is compared against the first of them by name. */
        val PAGES = setOf("jpg", "jpeg", "png", "webp", "gif", "avif")

        /** Archive formats a chapter may be written as, and that the destination side counts as chapters. */
        val ARCHIVES = setOf("cbz", "zip", "cb7", "7z")
    }
}
