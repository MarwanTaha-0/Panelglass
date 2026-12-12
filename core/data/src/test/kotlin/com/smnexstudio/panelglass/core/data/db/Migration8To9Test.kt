package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.LegacyTranslations
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslationOwner
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An installed version-8 database opened by the version-9 app: the glossary keeps one row per series and term, the rows
 * that were already doubled are folded to the newest of each pair, and every other series' rows are left alone.
 *
 * The duplicate is not invented: "remember this effect" writes an entry with id 0, and version 8 had no key to conflict
 * with, so tapping it twice on the same text left two rows and the engines were handed whichever came last.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration8To9Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-8-9-test.db"

    @Before fun writeVersion8() {
        context.deleteDatabase(name)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        V8_SCHEMA.forEach(db::execSQL)
        // The same effect remembered twice, a second term of the same series, and another series' identical source.
        db.execSQL("INSERT INTO glossary (id, seriesKey, source, target, pronoun) VALUES (1, 'studio/7', 'ドン', 'بوم', NULL)")
        db.execSQL("INSERT INTO glossary (id, seriesKey, source, target, pronoun) VALUES (2, 'studio/7', 'ドン', 'دون', NULL)")
        db.execSQL("INSERT INTO glossary (id, seriesKey, source, target, pronoun) VALUES (3, 'studio/7', 'バン', 'بان', NULL)")
        db.execSQL("INSERT INTO glossary (id, seriesKey, source, target, pronoun) VALUES (4, 'one.example/series', 'ドン', 'بوم', 'SHE')")
        db.version = 8
        db.close()
    }

    @After fun cleanUp() {
        context.deleteDatabase(name)
    }

    private fun open() = Room.databaseBuilder(context, PanelglassDb::class.java, name)
        .addMigrations(*PanelglassDb.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test fun theNewestRowOfEachPairIsKeptAndTheTableHoldsTheKey() = runBlocking {
        val db = open()
        try {
            val studio = db.glossary().forSeries("studio/7").sortedBy { it.source }
            assertEquals(listOf("ドン", "バン"), studio.map { it.source })
            // The higher id of the pair: the rendering saved last, which is the one the user meant.
            assertEquals("دون", studio.first { it.source == "ドン" }.target)
            assertEquals(2L, studio.first { it.source == "ドン" }.id)
            assertEquals(3L, studio.first { it.source == "バン" }.id)
            // The key is the pair, not the source: another series keeps its own rendering of the same term.
            assertEquals("بوم", db.glossary().forSeries("one.example/series").single().target)
            assertTrue(
                "the glossary has no unique index, so a second write of a term would still add a row",
                "index_glossary_seriesKey_source" in uniqueIndices(db),
            )
        } finally {
            db.close()
        }
    }

    @Test fun rememberingTheSameEffectTwiceReplacesTheRow() = runBlocking {
        val db = open()
        try {
            // What ReviewViewModel.rememberEffect writes: no id, so the row is new every time unless the table says no.
            db.glossary().upsert(GlossaryEntry(seriesKey = "studio/8", source = "ドン", target = "بوم"))
            db.glossary().upsert(GlossaryEntry(seriesKey = "studio/8", source = "ドン", target = "دون"))

            val rows = db.glossary().forSeries("studio/8")
            assertEquals(1, rows.size)
            assertEquals("دون", rows.single().target)
        } finally {
            db.close()
        }
    }

    @Test fun version9KeepsTheTextAndOnlyAsksAboutChaptersWithLegacyTranslations() = runBlocking<Unit> {
        // Build the last shipped schema itself, not an in-memory v10 fixture. Opening it validates Room's schema too.
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { sql ->
            sql.execSQL("DELETE FROM glossary WHERE id = 1")
            sql.execSQL("CREATE UNIQUE INDEX index_glossary_seriesKey_source ON glossary (seriesKey, source)")
            sql.execSQL("""INSERT INTO studio_manga VALUES (1, 'series', '', '', '', '', '[]', 'UNKNOWN', 'JA', 'EN', NULL, 0)""")
            for (id in 1..2) {
                sql.execSQL("INSERT INTO studio_chapter VALUES ($id, 1, NULL, NULL, '', NULL, '', '', 0, 0)")
                sql.execSQL("""INSERT INTO studio_page VALUES ($id, $id, 0, 'page.png', 100, 100, 'TRANSLATED,REVIEWED', NULL)""")
            }
            sql.execSQL("""INSERT INTO studio_bubble VALUES (1, 1, 0, 'ENCLOSED', '[]', 'source', 'existing text', '{}', NULL, NULL, 0)""")
            sql.execSQL("""INSERT INTO studio_bubble VALUES (2, 2, 0, 'ENCLOSED', '[]', 'source', '', '{}', NULL, NULL, 0)""")
            sql.version = 9
        }
        val db = open()
        try {
            val dao = db.studio()
            assertEquals(LegacyTranslations.ASK, dao.chapter(1)?.legacyTranslations)
            assertEquals(LegacyTranslations.NONE, dao.chapter(2)?.legacyTranslations)
            assertTrue(dao.page(1)?.reviewed == true)
            val existing = requireNotNull(dao.bubble(1))
            assertEquals("existing text", existing.translatedText)
            assertEquals(TranslationOwner.LEGACY, existing.translationOwner)
            assertEquals(TranslationOwner.AUTO, dao.bubble(2)?.translationOwner)
            val newChapter = dao.insertChapter(Chapter(mangaId = 1))
            val newBubble = dao.insertBubbles(listOf(Bubble(pageId = 1, order = 1, kind = RegionKind.ENCLOSED, polygon = emptyList()))).single()
            assertEquals(LegacyTranslations.NONE, dao.chapter(newChapter)?.legacyTranslations)
            assertEquals(TranslationOwner.AUTO, dao.bubble(newBubble)?.translationOwner)
        } finally {
            db.close()
        }
    }

    /** The unique indices the file's glossary table really has, read from the file rather than from the annotation. */
    private fun uniqueIndices(db: PanelglassDb): Set<String> {
        val names = mutableSetOf<String>()
        db.openHelper.readableDatabase.query("SELECT name, `unique` FROM pragma_index_list('glossary')").use { c ->
            val name = c.getColumnIndexOrThrow("name")
            val unique = c.getColumnIndexOrThrow("unique")
            while (c.moveToNext()) if (c.getInt(unique) == 1) names += c.getString(name)
        }
        return names
    }

    private companion object {
        /** Room's own v8 schema: the v7 tables, with the chapter records the sound-effect cache gained. */
        val V8_SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS `sites` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, `iconUrl` TEXT, `pinned` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `sourceLang` TEXT, `targetLang` TEXT, `engineId` TEXT, `adBlockEnabled` INTEGER NOT NULL, `autoTranslate` INTEGER NOT NULL, `hideAdBoxes` INTEGER)",
            "CREATE TABLE IF NOT EXISTS `sfx_cache` (`key` TEXT NOT NULL, `translated` TEXT NOT NULL, `at` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`key`))",
            "CREATE TABLE IF NOT EXISTS `sfx_key_chapter` (`key` TEXT NOT NULL, `chapterId` INTEGER NOT NULL, PRIMARY KEY(`key`, `chapterId`))",
            "CREATE INDEX IF NOT EXISTS `index_sfx_key_chapter_chapterId` ON `sfx_key_chapter` (`chapterId`)",
            "CREATE TABLE IF NOT EXISTS `glossary` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `seriesKey` TEXT NOT NULL, `source` TEXT NOT NULL, `target` TEXT NOT NULL, `pronoun` TEXT)",
            "CREATE TABLE IF NOT EXISTS `series_notes` (`seriesKey` TEXT NOT NULL, `notes` TEXT NOT NULL, PRIMARY KEY(`seriesKey`))",
            "CREATE TABLE IF NOT EXISTS `history` (`url` TEXT NOT NULL, `title` TEXT NOT NULL, `host` TEXT NOT NULL, `visitedAt` INTEGER NOT NULL, PRIMARY KEY(`url`))",
            "CREATE TABLE IF NOT EXISTS `studio_manga` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `altTitle` TEXT NOT NULL, `author` TEXT NOT NULL, `artist` TEXT NOT NULL, `summary` TEXT NOT NULL, `genres` TEXT NOT NULL, `status` TEXT NOT NULL, `srcLang` TEXT NOT NULL, `tgtLang` TEXT NOT NULL, `exportTreeUri` TEXT, `createdAt` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `studio_chapter` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `mangaId` INTEGER NOT NULL, `number` REAL, `volume` INTEGER, `title` TEXT NOT NULL, `language` TEXT, `releaseDate` TEXT NOT NULL, `notes` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`mangaId`) REFERENCES `studio_manga`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_studio_chapter_mangaId` ON `studio_chapter` (`mangaId`)",
            "CREATE TABLE IF NOT EXISTS `studio_page` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `chapterId` INTEGER NOT NULL, `index` INTEGER NOT NULL, `file` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `stages` TEXT NOT NULL, `failed` TEXT, FOREIGN KEY(`chapterId`) REFERENCES `studio_chapter`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_studio_page_chapterId` ON `studio_page` (`chapterId`)",
            "CREATE TABLE IF NOT EXISTS `studio_bubble` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pageId` INTEGER NOT NULL, `order` INTEGER NOT NULL, `kind` TEXT NOT NULL, `polygon` TEXT NOT NULL, `sourceText` TEXT NOT NULL, `translatedText` TEXT NOT NULL, `style` TEXT NOT NULL, `region` TEXT, `sfx` TEXT, `ignored` INTEGER NOT NULL, FOREIGN KEY(`pageId`) REFERENCES `studio_page`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_studio_bubble_pageId` ON `studio_bubble` (`pageId`)",
            "CREATE TABLE IF NOT EXISTS `user_font` (`id` TEXT NOT NULL, `displayName` TEXT NOT NULL, `family` TEXT NOT NULL, `files` TEXT NOT NULL, `scripts` TEXT NOT NULL, `role` TEXT NOT NULL, `tags` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        )
    }
}
