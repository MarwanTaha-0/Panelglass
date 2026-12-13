package com.smnexstudio.panelglass.core.data.studio

import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** What a trash entry holds: a whole series, one chapter of one, or pages taken out of a chapter. */
@Serializable
enum class TrashKind { MANGA, CHAPTER, PAGES }

/**
 * One thing in the trash, as the trash screen lists it: what it was, when it was deleted, how much it takes, and where
 * its files went. The rows themselves live beside the files in [TrashSnapshot], so restoring needs nothing but the
 * entry's own directory.
 */
@Serializable
data class TrashEntry(
    val id: String,
    val kind: TrashKind,
    /** The series' title, for every kind: a chapter or a page belongs to a series and is listed under it. */
    val title: String,
    /** The chapter's printed number, when the entry is a chapter or a set of pages out of one. */
    val number: Float? = null,
    val chapterTitle: String = "",
    val deletedAt: Long,
    val bytes: Long,
    val pages: Int,
    val chapters: Int = 0,
    /** Studio-relative page directories moved into the trash (`pages/<key>`). */
    val dirs: List<String> = emptyList(),
    /** Whether the series' cover file is in the trash with it. */
    val cover: Boolean = false,
    /**
     * Whether a batch left this here rather than the user deleting it.
     *
     * A batch drops the working copy of every chapter it finishes. When the save folder is known to hold the chapter the
     * copy goes outright; when it is not, the copy may be the only one, so it goes through the trash instead. The entry
     * is the same shape either way, which is why it cannot say why it is there unless it is told.
     *
     * Optional with a default, so an index written before this field existed still reads: those entries come back with
     * false, which is what every entry made before this was.
     */
    val fromSweep: Boolean = false,
)

/**
 * The rows a deleted thing was made of, saved beside its files so a restore puts back what was there and not an empty
 * shell. Ids are not kept: a restore inserts fresh rows, because the old ids may belong to something made since.
 */
@Serializable
data class TrashSnapshot(
    val manga: Manga? = null,
    val chapters: List<TrashedChapter> = emptyList(),
) {
    /**
     * Folds another snapshot of the same series into this one, so one series is one entry: a chapter deleted earlier
     * joins the series' own entry instead of becoming a chapter whose series no longer exists.
     */
    fun merge(other: TrashSnapshot): TrashSnapshot {
        var chapters = this.chapters
        for (c in other.chapters) {
            val at = chapters.indexOfFirst { it.chapter.id == c.chapter.id }
            chapters = if (at >= 0) chapters.toMutableList().also { it[at] = it[at].copy(pages = it[at].pages + c.pages) } else chapters + c
        }
        return copy(chapters = chapters)
    }
}

@Serializable
data class TrashedChapter(val chapter: Chapter, val pages: List<TrashedPage>)

@Serializable
data class TrashedPage(val page: StudioPage, val bubbles: List<Bubble>)

/** What one sweep of the trash removed, and why, so the screen can say it instead of the item just vanishing. */
data class TrashSweep(
    val byAge: List<TrashEntry> = emptyList(),
    val byCap: List<TrashEntry> = emptyList(),
    /**
     * The index could not be read, so the sweep did nothing at all.
     *
     * Its own state rather than an empty sweep, because the two are opposite things: an empty sweep means the trash is
     * within its limits, and this means the trash could not be looked at. What used to happen is that a damaged index
     * read as an empty trash, every directory under `trash/` then looked like the leftover of a delete whose index line
     * never landed, and a sweep deleted all of them.
     */
    val unreadable: Boolean = false,
    /**
     * How many entries - or directories no index line ever named - are still on disk because their files would not go.
     *
     * A limit says an entry is due, not that it is gone. The sweep used to drop the index line whatever the removal
     * answered, so the trash said it had removed something whose files were still there, and the screen drew the trash
     * as empty while it was not. Those stay listed, and this is the number the card says.
     */
    val filesStuck: Int = 0,
    /**
     * The list of what is in the trash could not be saved, so the index on disk still says what it said before.
     *
     * Nothing is deleted on the strength of a list that did not land - the directories it would have named are the only
     * copy of those pages - and the card says so instead of drawing the sweep as finished.
     */
    val indexNotWritten: Boolean = false,
) {
    val removed: List<TrashEntry> get() = byAge + byCap

    /**
     * Whether there is nothing to say: nothing was due, the index was read, every file that was due is gone and the list
     * landed. A stuck file or an unsaved list is not that state, and drawing the card as empty over one of them is the
     * thing this card exists to prevent.
     */
    val isEmpty: Boolean get() = removed.isEmpty() && !unreadable && filesStuck == 0 && !indexNotWritten
}

/**
 * The trash's own directory and index (`trash/<entryId>/…` with `trash/index.json`). The index is a file rather than a
 * database table for two reasons: the Studio's schema stays as it is, and an entry's rows, files and index line all
 * move together, so a restore reads only its own directory.
 *
 * Two limits hold it down, both applied oldest first: an entry older than the days the user chose goes, and the trash
 * as a whole stays under the size he chose. Both are his numbers (Settings › Studio) rather than constants here: the
 * trash is the only thing that ever destroys what he deleted, so how long it holds it and how much room it takes are
 * his to set, and a phone that never touched them gets fifteen days and a gigabyte.
 */
class StudioTrash(private val files: StudioFiles) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun indexFile(): File = File(files.trashRoot(), INDEX)

    /**
     * Every entry the index holds, oldest first; empty when there is no index yet, and null when there is one that cannot
     * be read.
     *
     * The null is the whole point. A damaged index used to be indistinguishable from an empty trash, and the sweep that
     * follows decides what to delete by comparing the index against the directories on disk: with an empty index every
     * directory looks unclaimed, so one unreadable file deleted every series waiting in the trash. A caller that cannot
     * tell the two apart must not delete anything, and this is how it tells.
     */
    fun loadOrNull(): List<TrashEntry>? {
        val f = indexFile()
        // No index file is an empty trash only when the trash itself is empty. A delete writes the entry's own directory
        // before the index line that names it, and a save that could not be written - a full card is exactly when that
        // happens - leaves that state behind for good. Reading it as "nothing is claimed" is what let one sweep delete
        // every series waiting in the trash, so a directory with no index to name it is unknown, not empty.
        if (!f.exists()) return if (hasEntries()) null else emptyList()
        return runCatching { json.decodeFromString<List<TrashEntry>>(f.readText()) }.getOrNull()?.sortedBy { it.deletedAt }
    }

    /**
     * Whether the index file is there at all.
     *
     * A file that is there and cannot be read is a trash whose lines were written and lost, and nothing may guess at
     * them. No file at all is a different state: the directories are the only copy, and their own rows say what they
     * are, so they can be healed back into an index. A caller that only knows "the index did not read" cannot tell the
     * two apart, and this is how it tells.
     */
    fun hasIndex(): Boolean = indexFile().exists()

    /** Whether `trash/` holds any entry directory at all, index or no index. */
    private fun hasEntries(): Boolean = files.trashRoot().listFiles().orEmpty().any { it.isDirectory }

    /** The index, or an empty trash when it cannot be read. For display only: never decide a delete from this. */
    fun load(): List<TrashEntry> = loadOrNull().orEmpty()

    /**
     * Writes the index through a temporary file, and answers whether the new one landed.
     *
     * The old index is moved over, never deleted and then replaced: between those two steps there is no index at all, and
     * a sweep that runs in that window reads "no index" as "nothing is claimed" and deletes every directory it finds.
     * A failed write leaves the previous index in place and says so, which is the answer the sweep needs before it
     * touches a single directory.
     */
    fun save(entries: List<TrashEntry>): Boolean {
        val f = indexFile()
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "$INDEX.tmp")
        return try {
            tmp.writeText(json.encodeToString(entries.sortedBy { it.deletedAt }))
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                // A file system that refuses an atomic move still gets the replace, just not atomically.
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } catch (_: Exception) {
            // The half-written file goes with the failure, as an entry's rows do: a `.tmp` left in the trash's root is
            // one more thing the next sweep has to look at, and it is never the index.
            tmp.delete()
            false
        }
    }

    /**
     * Writes the entry's rows through a temporary file, and answers whether they landed.
     *
     * The rows are the only description of what the entry holds: a write that truncates them and then fails - the card
     * filled up mid-write - leaves an entry whose files are there and whose rows are gone, which is a restore that can
     * never happen. The old file is replaced, never written over, so a failed write leaves the previous rows readable
     * and says so to the delete that was about to trust them.
     */
    fun writeSnapshot(id: String, snapshot: TrashSnapshot): Boolean {
        val dir = files.trashDir(id)
        dir.mkdirs()
        val f = File(dir, ROWS)
        val tmp = File(dir, "$ROWS.tmp")
        return try {
            tmp.writeText(json.encodeToString(snapshot))
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }

    fun readSnapshot(id: String): TrashSnapshot? = runCatching {
        val f = File(files.trashDir(id), ROWS)
        if (!f.exists()) null else json.decodeFromString<TrashSnapshot>(f.readText())
    }.getOrNull()

    /**
     * Applies both limits to [entries]: returns what stays, and what went and why. [keepMs] is how long an entry may
     * stay and [capBytes] how much the whole trash may hold, both as the user set them.
     */
    fun sweep(entries: List<TrashEntry>, now: Long, keepMs: Long, capBytes: Long): Pair<List<TrashEntry>, TrashSweep> {
        val byAge = entries.filter { now - it.deletedAt >= keepMs }
        var kept = entries.filter { now - it.deletedAt < keepMs }.sortedBy { it.deletedAt }
        val byCap = mutableListOf<TrashEntry>()
        var total = kept.sumOf { it.bytes }
        while (total > capBytes && kept.isNotEmpty()) {
            val oldest = kept.first()
            kept = kept.drop(1)
            total -= oldest.bytes
            byCap += oldest
        }
        return kept to TrashSweep(byAge = byAge, byCap = byCap)
    }

    /**
     * Directories under `trash/` that no entry in [kept] claims: the files of an entry whose index line never landed.
     *
     * One written to within the last [GRACE_MS] is left alone. A delete creates the entry's own directory before the
     * index line that names it, so an unclaimed directory is either a delete that is still running or one that died
     * there, and the two look the same from here. The grace period is what tells them apart: a delete in flight, or one
     * that died a moment ago with its files the only copy of those pages, is younger than the hour, so the sweep after
     * that is the first one allowed to take it.
     *
     * A directory holding its rows is not one of them, however: it is an entry to put back into the index, and
     * [recoverable] is what names those. Only a directory with nothing left to read goes.
     */
    fun orphans(
        kept: List<TrashEntry>,
        now: Long = System.currentTimeMillis(),
        graceMs: Long = GRACE_MS,
    ): List<String> = unclaimed(kept, now, graceMs).filter { !File(files.trashDir(it), ROWS).isFile }

    /**
     * Unclaimed directories that hold their rows: entries whose index line never landed.
     *
     * A delete creates the entry's own directory and writes its rows before the index line that names it, so a save that
     * could not be written - a full card is exactly when that happens - leaves an entry that is complete except for the
     * one thing that says it is one. Its rows are the only description of what it holds, which is why the sweep puts it
     * back into the index instead of taking it as the leftover of a delete that died.
     */
    fun recoverable(
        kept: List<TrashEntry>,
        now: Long = System.currentTimeMillis(),
        graceMs: Long = GRACE_MS,
    ): List<String> = unclaimed(kept, now, graceMs).filter { File(files.trashDir(it), ROWS).isFile }

    /**
     * Every directory under `trash/` that [kept] does not name and that is old enough for the caller to judge.
     *
     * [graceMs] is the caller's rule, not this one's: a sweep waits the hour, and the button that destroys the trash
     * waits for nothing, because a directory it skipped would be an "Empty trash" that left the trash not empty.
     */
    fun unclaimed(
        kept: List<TrashEntry>,
        now: Long = System.currentTimeMillis(),
        graceMs: Long = GRACE_MS,
    ): List<String> {
        val claimed = kept.map { it.id }.toSet()
        return files.trashRoot().listFiles().orEmpty()
            .filter { it.isDirectory && it.name !in claimed && now - it.lastModified() >= graceMs }
            .map { it.name }
    }

    /** Whether the series' cover file is in the entry's directory, so an adopted entry reports it as the trash does. */
    fun coverInTrash(id: String): Boolean = File(files.trashDir(id), StudioFiles.COVER_IN_TRASH).isFile

    /** When the entry's directory was last written: the closest thing to a delete's own time that survives a lost index. */
    fun dirTime(id: String): Long = files.trashDir(id).lastModified()

    fun delete(id: String) = files.deleteTrashEntry(id)

    companion object {
        const val INDEX = "index.json"
        const val ROWS = "rows.json"
        /**
         * How long an unclaimed directory under `trash/` is left alone before a sweep may take it. Longer than any
         * delete takes - the folders are renamed within one file system, and the rows after them are a single write -
         * and short enough that the leftovers of a killed delete are gone within the hour.
         */
        const val GRACE_MS = 60L * 60 * 1000
    }
}
