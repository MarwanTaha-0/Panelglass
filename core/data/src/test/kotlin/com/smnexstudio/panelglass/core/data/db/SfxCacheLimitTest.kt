package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.SfxCacheRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.SfxCacheEntry
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.TextNorm
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The sound-effect cache is written by the app alone, so it keeps its own bound: a month of rows, and the newest five
 * thousand of those. A chapter that is deleted takes its own translations with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SfxCacheLimitTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var files: StudioFiles
    private lateinit var repo: StudioRepository
    private lateinit var sfx: SfxCacheRepository

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_700_000_000_000L
    private var clock = 0L

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        files = StudioFiles(File(context.filesDir, "sfx-limit-test").apply { deleteRecursively() })
        repo = StudioRepository(db, files)
        clock = now
        sfx = SfxCacheRepository(db).apply { now = { clock } }
    }

    @After fun tearDown() {
        db.close()
        files.root.deleteRecursively()
    }

    @Test fun aTranslationCachedOverAMonthAgoGoesOnTheNextStore() = runBlocking<Unit> {
        clock = now - 31 * day
        sfx.store(mapOf("old|JA|EN" to "قديم"))
        assertEquals(1, sfx.count())

        clock = now
        sfx.store(mapOf("new|JA|EN" to "جديد"))

        val kept = sfx.lookup(listOf("old|JA|EN", "new|JA|EN"))
        assertEquals(setOf("new|JA|EN"), kept.keys)
    }

    @Test fun onlyTheFiveThousandNewestAreKept() = runBlocking<Unit> {
        assertEquals(5000, SFX_LIMIT)
        sfx.store((1..5005).associate { "t$it|JA|EN" to "x$it" })
        assertEquals(5000, sfx.count())
    }

    /**
     * A row the cap throws away takes its chapter's record with it.
     *
     * The record says what the cache holds for a chapter; once the row is gone the record would be a line nobody can act
     * on, and a table that grows every time the cap is reached.
     */
    @Test fun aTrimmedRowTakesItsRecordWithIt() = runBlocking<Unit> {
        clock = now - day
        val doomed = "t0|JA|EN"
        sfx.store(mapOf(doomed to "قديم"))
        sfx.record(chapterId = 1, keys = listOf(doomed))
        assertEquals(listOf(doomed), db.sfxKeyChapter().keysOf(1))

        // Five thousand newer rows: the cap keeps the newest, so the row written a day earlier is the one that goes.
        clock = now
        sfx.store((1..5000).associate { "t$it|JA|EN" to "x$it" })

        assertEquals(5000, sfx.count())
        assertTrue("the record went with the row", db.sfxKeyChapter().keysOf(1).isEmpty())
    }

    /** A phone left alone for a month holds expired rows until the next write; they are neither served nor counted. */
    @Test fun aRowOlderThanAMonthIsNotServedAndNotCounted() = runBlocking<Unit> {
        sfx.store(mapOf("old|JA|EN" to "قديم"))
        assertEquals(1, sfx.count())

        clock = now + 31 * day

        assertTrue(sfx.lookup(listOf("old|JA|EN")).isEmpty())
        assertEquals(0, sfx.count())
    }

    /**
     * Deleting one page takes that page's translations and leaves the rest of the chapter alone.
     *
     * The record is kept per chapter, so a delete that forgot the whole chapter threw away the cache rows of the pages
     * that stayed with it - rows nothing could put back, and translations the next open pays for again.
     */
    @Test fun aDeletedPageTakesOnlyItsOwnSoundEffects() = runBlocking<Unit> {
        val mangaId = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN))
        fun newPage(index: Int): StudioPage {
            val (rel, dir) = files.newPageDir()
            File(dir, "original.png").writeText("art")
            return StudioPage(chapterId = 0, index = index, file = "$rel/original.png", width = 10, height = 20)
        }
        val chapterId = repo.import(
            ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = 1f)), listOf(newPage(0), newPage(1)),
        )
        val texts = listOf("ドン", "バン")
        val pages = db.studio().pages(chapterId)
        pages.forEachIndexed { i, p ->
            db.studio().insertBubbles(
                listOf(
                    Bubble(
                        pageId = p.id, order = 0, kind = RegionKind.SFX,
                        polygon = listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(0f, 1f)), sourceText = texts[i],
                    ),
                ),
            )
        }
        val keys = texts.map { SfxCacheEntry.keyOf(TextNorm.sfxKey(it), Lang.JA, Lang.EN) }
        sfx.store(keys.associateWith { "x" })
        sfx.record(chapterId, keys)

        repo.deletePages(listOf(pages[0].id))

        assertEquals("the page that stayed keeps its translation", setOf(keys[1]), sfx.lookup(keys).keys)
        assertEquals("and its record", listOf(keys[1]), db.sfxKeyChapter().keysOf(chapterId))
    }

    /**
     * A chapter takes the keys it recorded with it, even when nothing it holds now would produce them.
     *
     * This chapter has no bubbles at all, so nothing in it can be read back into a key: the only thing that ties the
     * cache row to it is the record written when the translation was made.
     */
    @Test fun aDeletedChapterTakesTheKeysItRecorded() = runBlocking<Unit> {
        val mangaId = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN))
        val (rel, dir) = files.newPageDir()
        File(dir, "original.png").writeText("art")
        val page = StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 10, height = 20)
        val chapterId = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = 1f)), listOf(page))
        val key = SfxCacheEntry.keyOf(TextNorm.sfxKey("ドン"), Lang.JA, Lang.EN)
        sfx.store(mapOf(key to "بوم"))
        sfx.record(chapterId, listOf(key))
        assertEquals(1, sfx.count())

        repo.deleteChapter(db.studio().chapter(chapterId)!!)

        assertEquals(0, sfx.count())
        assertTrue("the record goes with the chapter", db.sfxKeyChapter().keysOf(chapterId).isEmpty())
    }

    /** A deleted chapter takes its own sound effects: they are the cache's, and nothing else will ever ask for them. */
    @Test fun aDeletedChapterTakesItsSoundEffectsWithIt() = runBlocking<Unit> {
        val mangaId = repo.createManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN))
        val (rel, dir) = files.newPageDir()
        File(dir, "original.png").writeText("art")
        val page = StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 10, height = 20)
        val chapterId = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = 0, number = 1f)), listOf(page))
        val pageId = db.studio().pages(chapterId).first().id
        db.studio().insertBubbles(
            listOf(
                Bubble(
                    pageId = pageId, order = 0, kind = RegionKind.ENCLOSED,
                    polygon = listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(0f, 1f)), sourceText = "ドン",
                ),
            ),
        )
        val key = SfxCacheEntry.keyOf(TextNorm.sfxKey("ドン"), Lang.JA, Lang.EN)
        sfx.store(mapOf(key to "بوم"))
        assertEquals(1, sfx.count())

        repo.deleteChapter(db.studio().chapter(chapterId)!!)

        assertEquals(0, sfx.count())
        assertTrue(sfx.lookup(listOf(key)).isEmpty())
    }
}
