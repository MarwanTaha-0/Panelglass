package com.smnexstudio.panelglass.core.data.studio

import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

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
) {
    /** When this leaves the trash by age, unless the cap removes it sooner. */
    val expiresAt: Long get() = deletedAt + StudioTrash.KEEP_MS
}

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
data class TrashSweep(val byAge: List<TrashEntry> = emptyList(), val byCap: List<TrashEntry> = emptyList()) {
    val removed: List<TrashEntry> get() = byAge + byCap
    val isEmpty: Boolean get() = removed.isEmpty()
}

/**
 * The trash's own directory and index (`trash/<entryId>/…` with `trash/index.json`). The index is a file rather than a
 * database table for two reasons: the Studio's schema stays as it is, and an entry's rows, files and index line all
 * move together, so a restore reads only its own directory.
 *
 * Two limits hold it down, both applied oldest first: an entry older than [KEEP_DAYS] goes, and the trash as a whole
 * stays under [CAP_BYTES].
 */
class StudioTrash(private val files: StudioFiles) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun indexFile(): File = File(files.trashRoot(), INDEX)

    /** Every entry the index holds, oldest first. A missing or unreadable index reads as an empty trash. */
    fun load(): List<TrashEntry> = runCatching {
        val f = indexFile()
        if (!f.exists()) emptyList() else json.decodeFromString<List<TrashEntry>>(f.readText())
    }.getOrDefault(emptyList()).sortedBy { it.deletedAt }

    /** Writes the index through a temporary file, so a crash mid-write leaves the previous index rather than half of one. */
    fun save(entries: List<TrashEntry>) {
        val f = indexFile()
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "$INDEX.tmp")
        tmp.writeText(json.encodeToString(entries.sortedBy { it.deletedAt }))
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }

    fun writeSnapshot(id: String, snapshot: TrashSnapshot) {
        val dir = files.trashDir(id)
        dir.mkdirs()
        File(dir, ROWS).writeText(json.encodeToString(snapshot))
    }

    fun readSnapshot(id: String): TrashSnapshot? = runCatching {
        val f = File(files.trashDir(id), ROWS)
        if (!f.exists()) null else json.decodeFromString<TrashSnapshot>(f.readText())
    }.getOrNull()

    /** Applies both limits to [entries]: returns what stays, and what went and why. */
    fun sweep(entries: List<TrashEntry>, now: Long): Pair<List<TrashEntry>, TrashSweep> {
        val byAge = entries.filter { now - it.deletedAt >= KEEP_MS }
        var kept = entries.filter { now - it.deletedAt < KEEP_MS }.sortedBy { it.deletedAt }
        val byCap = mutableListOf<TrashEntry>()
        var total = kept.sumOf { it.bytes }
        while (total > CAP_BYTES && kept.isNotEmpty()) {
            val oldest = kept.first()
            kept = kept.drop(1)
            total -= oldest.bytes
            byCap += oldest
        }
        return kept to TrashSweep(byAge = byAge, byCap = byCap)
    }

    /** Directories under `trash/` that no entry in [kept] claims: the files of an entry whose index line never landed. */
    fun orphans(kept: List<TrashEntry>): List<String> {
        val claimed = kept.map { it.id }.toSet()
        return files.trashRoot().listFiles().orEmpty().filter { it.isDirectory && it.name !in claimed }.map { it.name }
    }

    fun delete(id: String) = files.deleteTrashEntry(id)

    companion object {
        /** How long an entry may sit in the trash before a sweep removes it. */
        const val KEEP_DAYS = 15
        const val KEEP_MS = KEEP_DAYS * 24L * 60L * 60L * 1000L
        /** What the trash may hold in total; past this the oldest entries go. */
        const val CAP_BYTES = 1L shl 30
        const val INDEX = "index.json"
        const val ROWS = "rows.json"
    }
}
