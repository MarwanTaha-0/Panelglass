package com.smnexstudio.panelglass.core.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.HistoryEntry
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.SeriesGlossaryBuild
import com.smnexstudio.panelglass.core.model.SeriesLine
import com.smnexstudio.panelglass.core.model.SeriesNotes
import com.smnexstudio.panelglass.core.model.SfxCacheEntry
import com.smnexstudio.panelglass.core.model.SfxKeyChapter
import com.smnexstudio.panelglass.core.model.Site
import kotlinx.coroutines.flow.Flow

/** [GlossaryDao.observeSummary]'s row: series with a glossary, and their terms together. */
data class GlossarySummary(val series: Int, val terms: Int)

@Dao
interface SiteDao {
    @Query("SELECT * FROM sites ORDER BY pinned DESC, sortOrder ASC, name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<Site>>

    @Query("SELECT * FROM sites WHERE id = :id")
    suspend fun byId(id: Long): Site?

    @Query("SELECT * FROM sites")
    suspend fun all(): List<Site>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(site: Site): Long

    @Update
    suspend fun update(site: Site)

    @Delete
    suspend fun delete(site: Site)

    @Query("SELECT COALESCE(MAX(sortOrder), 0) + 1 FROM sites")
    suspend fun nextSortOrder(): Int
}

@Dao
interface SfxCacheDao {
    @Query("SELECT translated FROM sfx_cache WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Query("SELECT * FROM sfx_cache WHERE `key` IN (:keys)")
    suspend fun getAll(keys: List<String>): List<SfxCacheEntry>

    /**
     * The rows of [keys] that are still inside the cache's month.
     *
     * The age limit is applied when the cache is written, so a phone that is not used for a month still holds rows that
     * expired in the meantime: serving them would hand back a translation the cache says it no longer keeps, and the
     * count on Settings would disagree with the limit. The cut-off is passed in, so the cache's own clock is the one
     * that decides.
     */
    @Query("SELECT * FROM sfx_cache WHERE `key` IN (:keys) AND `at` >= :cutoff")
    suspend fun getAllSince(keys: List<String>, cutoff: Long): List<SfxCacheEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(entries: List<SfxCacheEntry>)

    /** Drops every row cached before [cutoff]. */
    @Query("DELETE FROM sfx_cache WHERE `at` < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    /**
     * Keeps the [SFX_LIMIT] newest rows.
     *
     * The tie is broken by insertion order: a chapter's translations are all written with one time, so at the cap the
     * rows of a single batch share an `at` and `ORDER BY at` alone leaves the database free to keep an arbitrary half of
     * it - the ones just written included. The newest-written of a tie is the one that survives.
     */
    @Query("DELETE FROM sfx_cache WHERE `key` NOT IN (SELECT `key` FROM sfx_cache ORDER BY `at` DESC, rowid DESC LIMIT $SFX_LIMIT)")
    suspend fun trim()

    /** Drops the keys of one chapter's sound effects, when that chapter goes. */
    @Query("DELETE FROM sfx_cache WHERE `key` IN (:keys)")
    suspend fun deleteKeys(keys: List<String>)

    /** How many rows the cache holds: what Settings shows. */
    @Query("SELECT COUNT(*) FROM sfx_cache")
    suspend fun count(): Int

    /** How many of them are inside the month: what Settings shows, so the number and the limit agree. */
    @Query("SELECT COUNT(*) FROM sfx_cache WHERE `at` >= :cutoff")
    suspend fun countSince(cutoff: Long): Int

    /**
     * Writes [entries] and applies both limits in the same transaction, so the cache cannot grow past them and there is
     * no sweep to remember: a month of rows, and the newest [SFX_LIMIT] of those.
     */
    @Transaction
    suspend fun put(entries: List<SfxCacheEntry>, now: Long) {
        putAll(entries)
        deleteOlderThan(now - SFX_KEEP_MS)
        trim()
        // A row that just went took its chapter's record with it: the record is about what the cache holds, and a key
        // nobody caches any more would otherwise sit in the table for ever, growing it one trim at a time.
        deleteOrphanRecords()
    }

    /** Drops the chapter records of keys the cache no longer holds. Runs inside [put]'s transaction, with the trim. */
    @Query("DELETE FROM sfx_key_chapter WHERE `key` NOT IN (SELECT `key` FROM sfx_cache)")
    suspend fun deleteOrphanRecords()

    @Query("DELETE FROM sfx_cache")
    suspend fun clear()
}

/**
 * The keys one chapter put in the sound-effect cache, as they were written.
 *
 * The cache's own key is content, not a chapter, so a chapter that is being deleted cannot work its keys out again: the
 * bubble's text may have been edited, and what the engine read need never have been saved. This table is that record.
 */
@Dao
interface SfxKeyChapterDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun put(rows: List<SfxKeyChapter>)

    /** The keys one chapter recorded, when that chapter goes. */
    @Query("SELECT `key` FROM sfx_key_chapter WHERE chapterId = :chapterId")
    suspend fun keysOf(chapterId: Long): List<String>

    @Query("DELETE FROM sfx_key_chapter WHERE chapterId IN (:chapterIds)")
    suspend fun deleteChapters(chapterIds: List<Long>)
}

@Dao
interface GlossaryDao {
    @Query("SELECT * FROM glossary WHERE seriesKey = :seriesKey ORDER BY source")
    fun observe(seriesKey: String): Flow<List<GlossaryEntry>>

    @Query("SELECT * FROM glossary WHERE seriesKey = :seriesKey")
    suspend fun forSeries(seriesKey: String): List<GlossaryEntry>

    /** Every series' terms (Settings › Backup & restore). */
    @Query("SELECT * FROM glossary ORDER BY seriesKey, source")
    suspend fun all(): List<GlossaryEntry>

    /** How many series have a glossary, and how many terms they hold together (Settings › Languages). */
    @Query("SELECT COUNT(DISTINCT seriesKey) AS series, COUNT(*) AS terms FROM glossary")
    fun observeSummary(): Flow<GlossarySummary>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: GlossaryEntry)

    /** Every term one series holds, when the series itself goes. */
    @Query("DELETE FROM glossary WHERE seriesKey = :seriesKey")
    suspend fun deleteSeries(seriesKey: String)

    /**
     * Re-files one series' terms under [to]. The key is the site's host and path, so an edited address moves it, and
     * rows left behind would be unreachable - and a later delete would look for them under the new key and miss them.
     *
     * `OR REPLACE` because the target key may already hold a term for the same source: the moved row is the one that
     * was just edited into place, so it wins rather than failing the whole edit.
     */
    @Query("UPDATE OR REPLACE glossary SET seriesKey = :to WHERE seriesKey = :from")
    suspend fun moveSeries(from: String, to: String)

    @Delete
    suspend fun delete(entry: GlossaryEntry)

    /**
     * Marks one of the app's own terms as one a build did not find, rather than deleting it.
     *
     * A term leaves the prompt until a build finds it again, and keeps its pronoun and its count while it waits: a reply
     * that came back malformed, or one read over a window that moved, used to erase the row and everything it carried.
     */
    @Query("UPDATE glossary SET uncertain = 1 WHERE id = :id AND auto = 1")
    suspend fun markUncertain(id: Long)

    /** The proposals on his own rows, cleared before a build writes the new ones. */
    @Query("UPDATE glossary SET suggestion = NULL WHERE seriesKey = :seriesKey")
    suspend fun clearSuggestions(seriesKey: String)

    @Query("UPDATE glossary SET suggestion = :suggestion WHERE id = :id")
    suspend fun setSuggestion(id: Long, suggestion: String?)
}

/**
 * The lines a series' finished chapters filed for its automatic glossary: the material the build reads, since the
 * chapter's own working copy is deleted once it is written out.
 */
/**
 * The seam units' state: which two pages a unit joins, where it sits, and what became of it.
 *
 * The line itself is in the layer file beside the host page; nothing here carries a translation. A chapter's units are
 * ordered by their host page's place in the chapter and then by their box, which is the order the pages are read in -
 * computed here, never stored, so a page that moves takes its units with it without a column to keep in step.
 */
/**
 * One seam unit a run left without a line, with the chapter and the two pages it belongs to.
 *
 * The unit is not a page: it has no place of its own in the chapter, so the list that shows it needs the pages it joins
 * (their places, and the host page's image for a thumbnail) and the chapter that names it.
 */
data class UnfinishedSeamRow(
    val id: Long,
    val unitId: String,
    val chapterId: Long,
    val chapterNumber: Float? = null,
    val chapterTitle: String = "",
    /** The page that hosts the unit: what a page he accepted is matched against. */
    val hostPageId: Long = 0,
    /** 0-based places of the two pages, so the row can say "between 2 and 3" the way the chapter screen does. */
    val hostIndex: Int = 0,
    val belowIndex: Int = 0,
    /** The host page's image, relative to the Studio root, for the row's thumbnail. */
    val hostFile: String = "",
    val attempts: Int = 0,
    /** The chapter's place in the series, so a chapter that holds only units keeps its place in a list. */
    val chapterSort: Int = 0,
)

@Dao
interface SeamDao {
    /** REPLACE, not INSERT: the unit's own id and its host page are unique, so writing the same unit again is the same row. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(row: SeamRow): Long

    @Update
    suspend fun update(row: SeamRow)

    @Query("SELECT * FROM studio_seam WHERE id = :id")
    suspend fun row(id: Long): SeamRow?

    @Query("SELECT * FROM studio_seam WHERE hostPageId = :hostPageId AND unitId = :unitId")
    suspend fun unit(hostPageId: Long, unitId: String): SeamRow?

    @Query(
        "SELECT s.* FROM studio_seam s JOIN studio_page p ON p.id = s.hostPageId " +
            "WHERE p.chapterId = :chapterId ORDER BY p.`index`, s.boxTop, s.boxLeft",
    )
    suspend fun forChapter(chapterId: Long): List<SeamRow>

    /** The same list, as the chapter screen reads it: a unit saved by a run reaches the grid without a reload. */
    @Query(
        "SELECT s.* FROM studio_seam s JOIN studio_page p ON p.id = s.hostPageId " +
            "WHERE p.chapterId = :chapterId ORDER BY p.`index`, s.boxTop, s.boxLeft",
    )
    fun observeForChapter(chapterId: Long): Flow<List<SeamRow>>

    /** A chapter's units that have no line and that he has not accepted: what keeps a chapter from being finished. */
    @Query(
        "SELECT COUNT(*) FROM studio_seam s JOIN studio_page p ON p.id = s.hostPageId " +
            "WHERE p.chapterId = :chapterId AND s.failed IS NOT NULL AND s.accepted = 0",
    )
    suspend fun unfinished(chapterId: Long): Int

    /**
     * A series' units that have no line and that he has not accepted, chapter by chapter in the series' order.
     *
     * The same rule as the chapter's own gate ([unfinished]): a unit with a line is done and one he accepted is answered,
     * so neither is something left to do.
     */
    @Query(
        """
        SELECT s.id AS id, s.unitId AS unitId, p.chapterId AS chapterId, p.id AS hostPageId,
          c.number AS chapterNumber, c.title AS chapterTitle, p.`index` AS hostIndex, b.`index` AS belowIndex,
          p.file AS hostFile, s.attempts AS attempts, c.sortOrder AS chapterSort
        FROM studio_seam s
          JOIN studio_page p ON p.id = s.hostPageId
          JOIN studio_page b ON b.id = s.belowPageId
          JOIN studio_chapter c ON c.id = p.chapterId
        WHERE c.mangaId = :mangaId AND s.failed IS NOT NULL AND s.accepted = 0
        ORDER BY c.sortOrder, c.id, p.`index`, s.boxTop, s.boxLeft
        """,
    )
    fun observeUnfinished(mangaId: Long): Flow<List<UnfinishedSeamRow>>

    @Query("SELECT * FROM studio_seam WHERE hostPageId IN (:pageIds) OR belowPageId IN (:pageIds)")
    suspend fun forPages(pageIds: List<Long>): List<SeamRow>

    @Query("DELETE FROM studio_seam WHERE hostPageId IN (:pageIds) OR belowPageId IN (:pageIds)")
    suspend fun deleteForPages(pageIds: List<Long>): Int

    @Query("DELETE FROM studio_seam WHERE hostPageId = :hostPageId AND unitId = :unitId")
    suspend fun deleteUnit(hostPageId: Long, unitId: String)
}

@Dao
interface SeriesLineDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(lines: List<SeriesLine>)

    /** One chapter filed again (a re-run) replaces what it filed before rather than doubling it. */
    @Query("DELETE FROM series_line WHERE chapterId = :chapterId")
    suspend fun deleteChapter(chapterId: Long)

    @Query("DELETE FROM series_line WHERE seriesKey = :seriesKey")
    suspend fun deleteSeries(seriesKey: String)

    /**
     * The series' newest lines, up to [limit] of them, newest first.
     *
     * The oldest ones were read before this, and they were the wrong end: past [limit] lines the series was asked about
     * its first chapters for ever, and a character who first appeared later never entered the glossary however often
     * she came back.
     */
    @Query("SELECT * FROM series_line WHERE seriesKey = :seriesKey ORDER BY id DESC LIMIT :limit")
    suspend fun newest(seriesKey: String, limit: Int): List<SeriesLine>

    /** The lines of the series' first filed chapter: the cast as the series introduced it, oldest first. */
    @Query(
        "SELECT * FROM series_line WHERE seriesKey = :seriesKey AND chapterId = " +
            "(SELECT MIN(chapterId) FROM series_line WHERE seriesKey = :seriesKey) ORDER BY id",
    )
    suspend fun firstChapter(seriesKey: String): List<SeriesLine>

    /** How many chapters of the series have filed lines: what "three chapters" is measured in. */
    @Query("SELECT COUNT(DISTINCT chapterId) FROM series_line WHERE seriesKey = :seriesKey")
    suspend fun chapters(seriesKey: String): Int

    /**
     * Keeps the newest [keep] lines of one series, and [opening] of its opening chapter, so a long series cannot grow
     * this table without end and still keeps the chapter that introduced its cast.
     *
     * The newest lines alone were what it kept, and a series of more than [keep] lines lost chapter one: the build's
     * opening share then pointed at whatever chapter happened to be the oldest survivor, and moved as the window slid.
     */
    @Query(
        "DELETE FROM series_line WHERE seriesKey = :seriesKey AND id NOT IN " +
            "(SELECT id FROM series_line WHERE seriesKey = :seriesKey ORDER BY id DESC LIMIT :keep) AND id NOT IN " +
            "(SELECT id FROM series_line WHERE seriesKey = :seriesKey AND chapterId = " +
            "(SELECT MIN(chapterId) FROM series_line WHERE seriesKey = :seriesKey) ORDER BY id LIMIT :opening)",
    )
    suspend fun trim(seriesKey: String, keep: Int, opening: Int)
}

/** When each series' automatic glossary was last built, and how many translated chapters it had read by then. */
@Dao
interface GlossaryBuildDao {
    @Query("SELECT * FROM series_glossary_build WHERE seriesKey = :seriesKey")
    suspend fun get(seriesKey: String): SeriesGlossaryBuild?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(build: SeriesGlossaryBuild)

    @Query("DELETE FROM series_glossary_build WHERE seriesKey = :seriesKey")
    suspend fun delete(seriesKey: String)
}

@Dao
interface SeriesNotesDao {
    @Query("SELECT notes FROM series_notes WHERE seriesKey = :seriesKey")
    fun observe(seriesKey: String): Flow<String?>

    @Query("SELECT notes FROM series_notes WHERE seriesKey = :seriesKey")
    suspend fun get(seriesKey: String): String?

    /** Every series' notes (Settings › Backup & restore). */
    @Query("SELECT * FROM series_notes ORDER BY seriesKey")
    suspend fun all(): List<SeriesNotes>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(notes: SeriesNotes)

    @Query("DELETE FROM series_notes WHERE seriesKey = :seriesKey")
    suspend fun delete(seriesKey: String)

    /** The notes of one series, re-filed under [to] with the site they belong to. */
    @Query("UPDATE OR REPLACE series_notes SET seriesKey = :to WHERE seriesKey = :from")
    suspend fun move(from: String, to: String)
}

/** How many sound-effect translations the cache keeps, and how long one may stay. */
const val SFX_LIMIT = 5000
const val SFX_KEEP_MS = 30L * 24 * 60 * 60 * 1000

/**
 * How many visits the history keeps on disk, and how long one may stay.
 *
 * Fifteen was the whole history, which made the screen a list of the last few pages rather than a record of what was
 * read. Two thousand and a month are the limits it is held to now: the app generates this by itself, so it has to have a
 * bound it keeps without anyone asking, and a bound big enough that the screen is still worth opening.
 */
const val HISTORY_LIMIT = 2000
const val HISTORY_KEEP_MS = 30L * 24 * 60 * 60 * 1000

@Dao
interface HistoryDao {
    /**
     * The visits inside the history's month, newest first.
     *
     * The age limit is applied when a visit is written, so a phone that is not used for a month still holds the rows
     * that expired in the meantime: serving them would list a page the history says it no longer keeps, and the count
     * on Settings would disagree with the limit it names. The cut-off is passed in, so the clock that decided the
     * write is the one that decides the read.
     */
    @Query("SELECT * FROM history WHERE visitedAt >= :cutoff ORDER BY visitedAt DESC LIMIT $HISTORY_LIMIT")
    fun observeRecent(cutoff: Long): Flow<List<HistoryEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: HistoryEntry)

    /** Drops everything but the [HISTORY_LIMIT] most recent visits. */
    @Query("DELETE FROM history WHERE url NOT IN (SELECT url FROM history ORDER BY visitedAt DESC LIMIT $HISTORY_LIMIT)")
    suspend fun trim()

    /** How many rows the table holds, expired ones included: what a test measures the trim against, never Settings. */
    @Query("SELECT COUNT(*) FROM history")
    suspend fun count(): Int

    /** How many of them are inside the month: what Settings shows, so the number and the limit agree. */
    @Query("SELECT COUNT(*) FROM history WHERE visitedAt >= :cutoff")
    suspend fun countSince(cutoff: Long): Int

    /** Drops every visit older than [cutoff]. */
    @Query("DELETE FROM history WHERE visitedAt < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    /**
     * Only the [HISTORY_LIMIT] most recent visits, and none older than [HISTORY_KEEP_MS], are kept on disk.
     *
     * Both limits are applied on the way in, so the table never grows past them and there is no sweep to remember to run.
     * The age is measured from the visit being recorded rather than from a clock here: a row's own timestamp is what the
     * limit is about, and a test can then say what "a month ago" means without waiting.
     */
    @Transaction
    suspend fun put(entry: HistoryEntry) {
        insert(entry)
        deleteOlderThan(entry.visitedAt - HISTORY_KEEP_MS)
        trim()
    }

    @Delete
    suspend fun delete(entry: HistoryEntry)

    @Query("DELETE FROM history")
    suspend fun clear()
}
