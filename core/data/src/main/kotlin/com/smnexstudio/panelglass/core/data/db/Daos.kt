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
import com.smnexstudio.panelglass.core.model.SeriesNotes
import com.smnexstudio.panelglass.core.model.SfxCacheEntry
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(entries: List<SfxCacheEntry>)

    /** Drops every row cached before [cutoff]. */
    @Query("DELETE FROM sfx_cache WHERE `at` < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    /** Keeps the [SFX_LIMIT] newest rows. */
    @Query("DELETE FROM sfx_cache WHERE `key` NOT IN (SELECT `key` FROM sfx_cache ORDER BY `at` DESC LIMIT $SFX_LIMIT)")
    suspend fun trim()

    /** Drops the keys of one chapter's sound effects, when that chapter goes. */
    @Query("DELETE FROM sfx_cache WHERE `key` IN (:keys)")
    suspend fun deleteKeys(keys: List<String>)

    /** How many rows the cache holds: what Settings shows. */
    @Query("SELECT COUNT(*) FROM sfx_cache")
    suspend fun count(): Int

    /**
     * Writes [entries] and applies both limits in the same transaction, so the cache cannot grow past them and there is
     * no sweep to remember: a month of rows, and the newest [SFX_LIMIT] of those.
     */
    @Transaction
    suspend fun put(entries: List<SfxCacheEntry>, now: Long) {
        putAll(entries)
        deleteOlderThan(now - SFX_KEEP_MS)
        trim()
    }

    @Query("DELETE FROM sfx_cache")
    suspend fun clear()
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

    @Delete
    suspend fun delete(entry: GlossaryEntry)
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
    @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT $HISTORY_LIMIT")
    fun observeRecent(): Flow<List<HistoryEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: HistoryEntry)

    /** Drops everything but the [HISTORY_LIMIT] most recent visits. */
    @Query("DELETE FROM history WHERE url NOT IN (SELECT url FROM history ORDER BY visitedAt DESC LIMIT $HISTORY_LIMIT)")
    suspend fun trim()

    /** How many visits the history holds: what Settings shows, and what the limits above are measured against. */
    @Query("SELECT COUNT(*) FROM history")
    suspend fun count(): Int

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
