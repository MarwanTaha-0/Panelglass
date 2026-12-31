package com.smnexstudio.panelglass.core.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.LegacyTranslations
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.UserFont
import kotlinx.coroutines.flow.Flow

/** A manga with what its card shows. [coverFile] is its first page (Studio-root relative), null while it has none. */
data class MangaSummary(
    @Embedded val manga: Manga,
    val chapterCount: Int,
    val pageCount: Int,
    val reviewedCount: Int,
    val coverFile: String?,
)

/**
 * One chapter's progress, for the Studio's "Continue" strip: how many pages it has, how many are reviewed and how many
 * carry a translation. Counted for every chapter in one pass, so the strip does not load every chapter's pages to find
 * the three it shows.
 */
data class ChapterProgress(
    val chapterId: Long,
    val mangaId: Long,
    /** The chapter's place in its series, so the strip can keep the order the chapters are listed in. */
    val chapterSort: Int,
    val pageCount: Int,
    val reviewedCount: Int,
    val translatedCount: Int,
)

/**
 * One page a run left failed, with the chapter it belongs to.
 *
 * The series screen counts these across every chapter and acts on them, so it needs the page's id and not only a count:
 * accepting a page is a write about that page, and trying one again is a batch about its chapter.
 */
data class FailedPageRow(
    val chapterId: Long,
    val pageId: Long,
    /** The chapter's printed number, for the row that names it; null when the chapter has none. */
    val chapterNumber: Float? = null,
    /** The chapter's own title, shown when it has no number to name it by. */
    val chapterTitle: String = "",
    /** 0-based place in the chapter, so the sheet says "page 4" the way the chapter screen does. */
    val pageIndex: Int = 0,
    /** The page's image, relative to the Studio root, for the sheet's thumbnail. */
    val file: String = "",
    /** How many runs have left this page failed: two or more is a page that failed again after a retry. */
    val attempts: Int = 0,
    /** The chapter's place in the series: what puts a chapter that holds only units in its own place in a list. */
    val chapterSort: Int = 0,
)

/** A chapter with its progress (`12/20 reviewed`) and first page. */
data class ChapterSummary(
    @Embedded val chapter: Chapter,
    val pageCount: Int,
    val reviewedCount: Int,
    val coverFile: String?,
)

@Dao
interface StudioDao {
    // ---- manga -----------------------------------------------------------------------------------

    /**
     * The library list: every series with what its card says.
     *
     * The three counts come from two grouped passes over the chapters and the pages, not from a subquery per series per
     * count. The old shape ran three correlated counts for every series - the page count and the reviewed count each
     * walked every page of that series - so the list cost three passes over the whole page table every time a page
     * changed, and a page changes after every page a batch translates. One pass over each table answers all of them.
     * The cover is still a per-series lookup: it is one row by an indexed column, ordered by the chapter's own place.
     */
    @Query(
        """
        SELECT m.*,
          COALESCE(c.chapterCount, 0) AS chapterCount,
          COALESCE(p.pageCount, 0) AS pageCount,
          COALESCE(p.reviewedCount, 0) AS reviewedCount,
          (SELECT pg.file FROM studio_page pg JOIN studio_chapter ch ON pg.chapterId = ch.id
             WHERE ch.mangaId = m.id ORDER BY ch.sortOrder, pg.`index` LIMIT 1) AS coverFile
        FROM studio_manga m
        LEFT JOIN (SELECT c0.mangaId AS mangaId, COUNT(*) AS chapterCount
                     FROM studio_chapter c0 GROUP BY c0.mangaId) c ON c.mangaId = m.id
        LEFT JOIN (SELECT ch0.mangaId AS mangaId, COUNT(*) AS pageCount,
                     SUM(CASE WHEN pg0.stages LIKE '%REVIEWED%' THEN 1 ELSE 0 END) AS reviewedCount
                     FROM studio_page pg0 JOIN studio_chapter ch0 ON pg0.chapterId = ch0.id
                     GROUP BY ch0.mangaId) p ON p.mangaId = m.id
        ORDER BY m.createdAt DESC, m.id DESC
        """,
    )
    fun observeMangas(): Flow<List<MangaSummary>>

    @Query("SELECT * FROM studio_manga ORDER BY title COLLATE NOCASE")
    suspend fun allMangas(): List<Manga>

    @Query("SELECT * FROM studio_manga WHERE id = :id")
    fun observeManga(id: Long): Flow<Manga?>

    @Query("SELECT * FROM studio_manga WHERE id = :id")
    suspend fun manga(id: Long): Manga?

    @Insert suspend fun insertManga(manga: Manga): Long
    @Update suspend fun updateManga(manga: Manga)
    @Delete suspend fun deleteManga(manga: Manga)

    // ---- chapters --------------------------------------------------------------------------------

    @Query(
        """
        SELECT c.*,
          (SELECT COUNT(*) FROM studio_page p WHERE p.chapterId = c.id) AS pageCount,
          (SELECT COUNT(*) FROM studio_page p WHERE p.chapterId = c.id AND p.stages LIKE '%REVIEWED%') AS reviewedCount,
          (SELECT p.file FROM studio_page p WHERE p.chapterId = c.id ORDER BY p.`index` LIMIT 1) AS coverFile
        FROM studio_chapter c WHERE c.mangaId = :mangaId ORDER BY c.sortOrder, c.id
        """,
    )
    fun observeChapters(mangaId: Long): Flow<List<ChapterSummary>>

    @Query("SELECT * FROM studio_chapter WHERE mangaId = :mangaId ORDER BY sortOrder, id")
    suspend fun chapters(mangaId: Long): List<Chapter>

    /**
     * Every chapter's page, reviewed and translated counts, in one pass over the pages.
     *
     * The Studio's "Continue" strip needs to know which chapters are half done. It used to ask per chapter, loading
     * every chapter's pages in turn - thousands of queries on a library where nothing qualifies, repeated after every
     * page a batch saves. One grouped pass answers all of them; the three chapters it picks are then read for their
     * pages, which is three queries.
     */
    @Query(
        """
        SELECT p.chapterId AS chapterId, c.mangaId AS mangaId, c.sortOrder AS chapterSort, COUNT(*) AS pageCount,
          SUM(CASE WHEN p.stages LIKE '%REVIEWED%' THEN 1 ELSE 0 END) AS reviewedCount,
          SUM(CASE WHEN p.stages LIKE '%TRANSLATED%' THEN 1 ELSE 0 END) AS translatedCount
        FROM studio_page p JOIN studio_chapter c ON p.chapterId = c.id
        GROUP BY p.chapterId, c.mangaId, c.sortOrder
        """,
    )
    suspend fun chapterProgress(): List<ChapterProgress>

    /**
     * Every page of a series that a run left failed, chapter by chapter in the series' own order.
     *
     * The pages the user accepted as they are are not taken out here: that list lives in the settings, not in the
     * database, and the screen subtracts it. A page that translated on a later run has its failure cleared where the
     * stage is saved, so a page in this list is a page that is still failed.
     */
    @Query(
        """
        SELECT p.chapterId AS chapterId, p.id AS pageId, c.number AS chapterNumber, c.title AS chapterTitle,
          p.`index` AS pageIndex, p.file AS file, p.attempts AS attempts, c.sortOrder AS chapterSort
        FROM studio_page p JOIN studio_chapter c ON p.chapterId = c.id
        WHERE c.mangaId = :mangaId AND p.failed IS NOT NULL
        ORDER BY c.sortOrder, c.id, p.`index`
        """,
    )
    fun observeFailedPages(mangaId: Long): Flow<List<FailedPageRow>>

    /**
     * A run left this page failed: its reason is kept and the count of failures goes up by one.
     *
     * One write, so a page's reason and its count can never disagree about the same run, and so nothing that records a
     * failure can forget the count.
     */
    @Query("UPDATE studio_page SET failed = :reason, attempts = attempts + 1 WHERE id = :id")
    suspend fun markPageFailed(id: Long, reason: String)

    /**
     * A chapter's pages a run left failed, by id: the other half of what keeps it from being written.
     *
     * The ids rather than a count, because a page he accepted as it is has no answer left to give and the chapter is
     * not waiting for it: the caller takes the accepted ones out and asks what is left.
     */
    @Query("SELECT id FROM studio_page WHERE chapterId = :chapterId AND failed IS NOT NULL")
    suspend fun failedPageIds(chapterId: Long): List<Long>

    @Query("SELECT * FROM studio_chapter WHERE id = :id")
    fun observeChapter(id: Long): Flow<Chapter?>

    @Query("SELECT * FROM studio_chapter WHERE id = :id")
    suspend fun chapter(id: Long): Chapter?

    @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM studio_chapter WHERE mangaId = :mangaId")
    suspend fun nextChapterOrder(mangaId: Long): Int

    @Insert suspend fun insertChapter(chapter: Chapter): Long
    @Update suspend fun updateChapter(chapter: Chapter)

    @Query("UPDATE studio_chapter SET legacyTranslations = :choice WHERE id = :chapterId AND legacyTranslations = 'ASK'")
    suspend fun chooseLegacyTranslations(chapterId: Long, choice: LegacyTranslations)

    @Query("""
        UPDATE studio_bubble SET translationOwner = CASE WHEN :keep AND translatedText <> '' THEN 'KEPT' ELSE 'AUTO' END
        WHERE translationOwner = 'LEGACY' AND pageId IN (SELECT id FROM studio_page WHERE chapterId = :chapterId)
    """)
    suspend fun settleLegacyBubbles(chapterId: Long, keep: Boolean)
    @Update suspend fun updateChapters(chapters: List<Chapter>)
    @Delete suspend fun deleteChapter(chapter: Chapter)

    // ---- pages -----------------------------------------------------------------------------------

    @Query("SELECT * FROM studio_page WHERE chapterId = :chapterId ORDER BY `index`, id")
    fun observePages(chapterId: Long): Flow<List<StudioPage>>

    @Query("SELECT * FROM studio_page WHERE chapterId = :chapterId ORDER BY `index`, id")
    suspend fun pages(chapterId: Long): List<StudioPage>

    @Query("SELECT p.* FROM studio_page p JOIN studio_chapter c ON p.chapterId = c.id WHERE c.mangaId = :mangaId")
    suspend fun pagesOfManga(mangaId: Long): List<StudioPage>

    @Query("SELECT * FROM studio_page WHERE id = :id")
    suspend fun page(id: Long): StudioPage?

    @Query("SELECT * FROM studio_page WHERE id IN (:ids)")
    suspend fun pagesById(ids: List<Long>): List<StudioPage>

    @Query("SELECT file FROM studio_page")
    suspend fun allPageFiles(): List<String>

    @Query("SELECT COALESCE(MAX(`index`), -1) + 1 FROM studio_page WHERE chapterId = :chapterId")
    suspend fun nextPageIndex(chapterId: Long): Int

    @Insert suspend fun insertPages(pages: List<StudioPage>): List<Long>
    @Update suspend fun updatePage(page: StudioPage)
    @Update suspend fun updatePages(pages: List<StudioPage>)
    @Delete suspend fun deletePages(pages: List<StudioPage>)

    /** A new chapter and its pages in one transaction, so an interrupted import leaves no half chapter. */
    @Transaction
    suspend fun insertChapterWithPages(chapter: Chapter, pages: List<StudioPage>): Long {
        val id = insertChapter(chapter)
        insertPages(pages.map { it.copy(chapterId = id) })
        return id
    }

    /** A new manga, its first chapter and the chapter's pages, all or nothing. */
    @Transaction
    suspend fun insertMangaWithChapter(manga: Manga, chapter: Chapter, pages: List<StudioPage>): Long {
        val mangaId = insertManga(manga)
        return insertChapterWithPages(chapter.copy(mangaId = mangaId), pages)
    }

    /** Pages appended to an existing chapter, numbered after the last one. */
    @Transaction
    suspend fun appendPages(chapterId: Long, pages: List<StudioPage>) {
        val start = nextPageIndex(chapterId)
        insertPages(pages.mapIndexed { i, p -> p.copy(chapterId = chapterId, index = start + i) })
    }

    // ---- bubbles ---------------------------------------------------------------------------------

    @Query("SELECT * FROM studio_bubble WHERE pageId = :pageId ORDER BY `order`, id")
    fun observeBubbles(pageId: Long): Flow<List<Bubble>>

    @Query("SELECT * FROM studio_bubble WHERE pageId = :pageId ORDER BY `order`, id")
    suspend fun bubbles(pageId: Long): List<Bubble>

    /** One bubble by its own id, whatever page it is on: a save that outlived its page still finds its row. */
    @Query("SELECT * FROM studio_bubble WHERE id = :id")
    suspend fun bubble(id: Long): Bubble?

    /** Every bubble of [ids], in page order: what a delete saves so a restore brings the lettering back with the page. */
    @Query("SELECT * FROM studio_bubble WHERE pageId IN (:ids) ORDER BY pageId, `order`, id")
    suspend fun bubblesOfPages(ids: List<Long>): List<Bubble>

    @Insert suspend fun insertBubbles(bubbles: List<Bubble>): List<Long>
    @Update suspend fun updateBubble(bubble: Bubble)
    @Delete suspend fun deleteBubble(bubble: Bubble)

    @Query("DELETE FROM studio_bubble WHERE pageId = :pageId")
    suspend fun deleteBubbles(pageId: Long)

    // ---- the series' own translations, for the automatic glossary ----------------------------------

    /**
     * The bubbles of [mangaId] the app has translated: what the glossary build reads, in reading order.
     *
     * A bubble he left as it is ([Bubble.ignored]) and one with no translation are not material: the first was never
     * translated, and the second has nothing to pair. [limit] bounds one call's worth of text.
     */
    @Query(
        "SELECT b.sourceText AS source, b.translatedText AS target FROM studio_bubble b " +
            "JOIN studio_page p ON b.pageId = p.id JOIN studio_chapter c ON p.chapterId = c.id " +
            "WHERE c.mangaId = :mangaId AND b.ignored = 0 AND b.sourceText <> '' AND b.translatedText <> '' " +
            "ORDER BY c.sortOrder, p.`index`, b.`order`, b.id LIMIT :limit",
    )
    suspend fun translatedPairs(mangaId: Long, limit: Int): List<GlossaryPair>

    /**
     * One chapter's translated bubbles, for the series' glossary: what [captureLines] files before the copy is dropped.
     *
     * Each line carries the page it sits on, so the caller can file a seam unit's line where it sits in the chapter: a
     * unit is not a bubble and has no order of its own, and its place is the end of its page.
     */
    @Query(
        "SELECT b.pageId AS pageId, b.sourceText AS source, b.translatedText AS target FROM studio_bubble b " +
            "JOIN studio_page p ON b.pageId = p.id WHERE p.chapterId = :chapterId AND b.ignored = 0 " +
            "AND b.sourceText <> '' AND b.translatedText <> '' ORDER BY p.`index`, b.`order`, b.id",
    )
    suspend fun chapterLines(chapterId: Long): List<ChapterLine>

    /** How many of the series' chapters hold a translated page: the build runs once per chapter that adds one. */
    @Query(
        "SELECT COUNT(DISTINCT c.id) FROM studio_chapter c JOIN studio_page p ON p.chapterId = c.id " +
            "JOIN studio_bubble b ON b.pageId = p.id WHERE c.mangaId = :mangaId AND b.translatedText <> ''",
    )
    suspend fun translatedChapters(mangaId: Long): Int
}

/** One bubble's original text and the translation the app made of it. */
data class GlossaryPair(val source: String, val target: String)

/** One translated line of a chapter and the page it sits on: what [StudioDao.chapterLines] answers. */
data class ChapterLine(val pageId: Long, val source: String, val target: String)

@Dao
interface UserFontDao {
    /** Bubbles whose style names the font [quotedId] (`"user:…"` with its quotes, as the style JSON holds it). */
    @Query("SELECT COUNT(*) FROM studio_bubble WHERE style LIKE '%' || :quotedId || '%'")
    suspend fun bubblesUsing(quotedId: String): Int

    @Query("SELECT * FROM user_font ORDER BY displayName COLLATE NOCASE")
    fun observeAll(): Flow<List<UserFont>>

    @Query("SELECT * FROM user_font")
    suspend fun all(): List<UserFont>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(font: UserFont)

    @Delete
    suspend fun delete(font: UserFont)
}
