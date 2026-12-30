package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AutoGlossary
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.LegacyTranslations
import com.smnexstudio.panelglass.core.model.Pronoun
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.SeriesGlossaryBuild
import com.smnexstudio.panelglass.core.model.SeriesLine
import com.smnexstudio.panelglass.core.model.TranslationOwner
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An installed version-9, -10, -11 or -12 file opened by this build.
 *
 * The migrations for these four steps shipped without a test each: the chain was proven only where the tests of the
 * steps before it happened to reach, and Room's schema check on open is what would have caught a wrong column - at the
 * user's first launch, on his own library. Each one is written here from the schema that version shipped, with rows in
 * it, and read back through the DAOs the app uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration9To13Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-9-13-test.db"

    @Before @After fun clean() {
        context.deleteDatabase(name)
    }

    /**
     * A file of [version] as that version shipped it: the version-8 schema with every later step's SQL applied up to it,
     * which is what the app itself would have done to it in the meantime.
     */
    private fun writeFile(version: Int) {
        context.deleteDatabase(name)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        V8.forEach(db::execSQL)
        for ((i, step) in DELTAS.withIndex()) if (i + 9 <= version) step.forEach(db::execSQL)
        // Rows that every one of these versions can hold: the columns are named, so a column a later step adds is left
        // at its default and a test that reaches it says what that default is.
        db.execSQL("INSERT INTO sites (name, url, pinned, sortOrder, sourceLang, adBlockEnabled, autoTranslate) VALUES ('Example', 'https://example.org/', 1, 0, 'JA', 1, 0)")
        db.execSQL("INSERT INTO glossary (seriesKey, source, target, pronoun) VALUES ('studio/7', 'ドン', 'بوم', 'SHE')")
        db.execSQL("INSERT INTO series_notes (seriesKey, notes) VALUES ('studio/7', 'he is the older brother')")
        db.execSQL("INSERT INTO studio_manga VALUES (1, 'series', '', '', '', '', '[]', 'UNKNOWN', 'JA', 'EN', NULL, 0)")
        db.execSQL("INSERT INTO studio_chapter (id, mangaId, number, volume, title, language, releaseDate, notes, sortOrder, createdAt) VALUES (1, 1, NULL, NULL, '', NULL, '', '', 0, 0)")
        db.execSQL("INSERT INTO studio_page (id, chapterId, `index`, file, width, height, stages, failed) VALUES (1, 1, 0, 'page.png', 100, 100, 'TRANSLATED', NULL)")
        db.execSQL("INSERT INTO studio_bubble (id, pageId, `order`, kind, polygon, sourceText, translatedText, style, region, sfx, ignored) VALUES (1, 1, 0, 'ENCLOSED', '[]', 'source', 'existing text', '{}', NULL, NULL, 0)")
        db.version = version
        db.close()
    }

    private fun open() = Room.databaseBuilder(context, PanelglassDb::class.java, name)
        .addMigrations(*PanelglassDb.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test fun version9KeepsItsTextAndSaysWhoWroteIt() = runBlocking<Unit> {
        writeFile(9)
        val db = open()
        try {
            assertEquals("Example", db.sites().all().single().name)
            val dao = db.studio()
            val kept = requireNotNull(dao.bubble(1))
            assertEquals("existing text", kept.translatedText)
            // 9 → 10: text that was there before the column existed was written by the user, not by this build.
            assertEquals(TranslationOwner.LEGACY, kept.translationOwner)
            assertFalse(kept.sourceFromCrop)
            assertEquals(LegacyTranslations.ASK, dao.chapter(1)?.legacyTranslations)
            // A bubble written from now on is the app's own: built the way the app builds one, so the model's own
            // default is what the file's column default has to agree with.
            val fresh = dao.insertBubbles(
                listOf(Bubble(pageId = 1, order = 1, kind = RegionKind.ENCLOSED, polygon = emptyList())),
            ).single()
            assertEquals(TranslationOwner.AUTO, dao.bubble(fresh)?.translationOwner)
        } finally {
            db.close()
        }
    }

    @Test fun version10KeepsItsLibraryAndGainsTheLedger() = runBlocking<Unit> {
        writeFile(10)
        val db = open()
        try {
            assertEquals("بوم", db.glossary().forSeries("studio/7").single().target)
            assertEquals("existing text", db.studio().bubble(1)?.translatedText)
            // 10 → 11: the ledger is new and empty, and it takes a row.
            val ledger = db.tokenUsage()
            ledger.record(TokenUsageRow(at = 5, engine = "GEMINI", model = "some-model", inputTokens = 10, outputTokens = 3))
            assertEquals(1, count(db, "SELECT COUNT(*) FROM token_usage"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM token_usage_hidden"))
        } finally {
            db.close()
        }
    }

    @Test fun version11KeepsHisTermsAndMakesRoomForTheAppsOwn() = runBlocking<Unit> {
        writeFile(11)
        val db = open()
        try {
            // 11 → 12: every term written before this is his, and none of them carries a proposal.
            val term = db.glossary().forSeries("studio/7").single()
            assertEquals("بوم", term.target)
            assertFalse(term.auto)
            assertNull(term.suggestion)
            // The two tables the build writes are there and usable.
            db.seriesLines().insertAll(listOf(SeriesLine(seriesKey = "studio/7", chapterId = 1, source = "ドン", target = "بوم", at = 1)))
            assertEquals(1, db.seriesLines().chapters("studio/7"))
            assertEquals(listOf("ドン"), db.seriesLines().newest("studio/7", 10).map { it.source })
            db.glossaryBuilds().put(SeriesGlossaryBuild("studio/7", 1, 2))
            assertEquals(1, db.glossaryBuilds().get("studio/7")?.chapters)
        } finally {
            db.close()
        }
    }

    @Test fun version12KeepsItsPagesAndRecordsTheirFailures() = runBlocking<Unit> {
        writeFile(12)
        val db = open()
        try {
            // 12 → 13: a page that exists has never failed under the new rule, so it starts at nothing.
            val dao = db.studio()
            assertEquals(0, dao.page(1)?.attempts)
            assertEquals("existing text", dao.bubble(1)?.translatedText)
            val chapter = requireNotNull(dao.chapter(1))
            val page = dao.insertPages(listOf(requireNotNull(dao.page(1)).copy(id = 0, index = 1))).single()
            assertEquals(0, dao.page(page)?.attempts)
            assertEquals(1, chapter.mangaId)
            assertTrue(db.glossary().forSeries("studio/7").isNotEmpty())
        } finally {
            db.close()
        }
    }

    @Test fun version13KeepsHisTermsAndStartsTheDissentCountAtNothing() = runBlocking<Unit> {
        writeFile(13)
        val db = open()
        try {
            // 13 → 14: a term written before this has been contradicted by no build it knows of.
            val term = db.glossary().forSeries("studio/7").single()
            assertEquals("بوم", term.target)
            assertEquals("the pronoun a version-13 file carried was lost", Pronoun.SHE, term.pronoun)
            assertEquals(0, term.pronounDissent)
            // And a row written now carries the count, so a build can record one.
            db.glossary().upsert(term.copy(id = 0, source = "バン", pronounDissent = 1))
            assertEquals(1, db.glossary().forSeries("studio/7").single { it.source == "バン" }.pronounDissent)
            // The page and its text are untouched by this step.
            assertEquals("existing text", db.studio().bubble(1)?.translatedText)
        } finally {
            db.close()
        }
    }

    @Test fun version14KeepsHisTermsAndGainsTheDissentValueAndTheQuietMark() = runBlocking<Unit> {
        writeFile(14)
        val db = open()
        try {
            // 14 → 15: no row has a dissent to attribute, and no build has failed to find it, so both start at nothing.
            val term = db.glossary().forSeries("studio/7").single()
            assertEquals("بوم", term.target)
            assertEquals(Pronoun.SHE, term.pronoun)
            assertNull(term.pronounDissentValue)
            assertEquals(0, term.pronounDissent)
            assertFalse(term.uncertain)
            // And a row the app's own build wrote carries both, so a build can record them: only the app's own rows are
            // ever marked, never one he typed himself, which is why the row here is an auto one.
            db.glossary().upsert(
                term.copy(id = 0, source = "バン", pronounDissent = 1, pronounDissentValue = Pronoun.HE, auto = true),
            )
            db.glossary().markUncertain(db.glossary().forSeries("studio/7").single { it.source == "バン" }.id)
            val moved = db.glossary().forSeries("studio/7").single { it.source == "バン" }
            assertEquals(Pronoun.HE, moved.pronounDissentValue)
            assertTrue("a term a build did not find was not marked", moved.uncertain)
        } finally {
            db.close()
        }
    }

    /**
     * The file a migration leaves is the file this build would have created: Room's own identity hash for the schema it
     * exports is written into `room_master_table` when a migrated file is opened, and it has to be the exported one.
     *
     * The old schemas here are hand-written SQL, which can only prove the steps agree with each other. This proves they
     * agree with the schema the build really ships.
     */
    @Test fun everyMigratedFileMatchesTheExportedSchema() = runBlocking<Unit> {
        val expected = exportedIdentityHash(DbSchema.VERSION)
        assertTrue("the build did not export a schema for version ${DbSchema.VERSION}", expected != null)
        for (from in listOf(9, 12, 13, 14)) {
            writeFile(from)
            val db = open()
            try {
                val hash = db.openHelper.readableDatabase
                    .query("SELECT identity_hash FROM room_master_table")
                    .use { c -> if (c.moveToFirst()) c.getString(0) else null }
                assertEquals("a file from version $from migrated to something else", expected, hash)
            } finally {
                db.close()
            }
        }
    }

    /** The identity hash the build exported for [version], read from the schema on the test classpath. */
    private fun exportedIdentityHash(version: Int): String? {
        val path = "com.smnexstudio.panelglass.core.data.db.PanelglassDb/$version.json"
        val text = javaClass.classLoader?.getResourceAsStream(path)?.bufferedReader()?.use { it.readText() } ?: return null
        return Regex("\"identityHash\":\\s*\"([0-9a-f]+)\"").find(text)?.groupValues?.get(1)
    }

    /** One number out of the file itself, for the tables no DAO reads back. */
    private fun count(db: PanelglassDb, sql: String): Int =
        db.openHelper.readableDatabase.query(sql).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    private companion object {
        /**
         * Room's own version-8 schema, as the version-8 build created it. Copied from `Migration8To9Test` rather than
         * shared with it: that test is the record of what version 8 was, and a later change to it must not move the
         * ground under this one.
         */
        val V8 = listOf(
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

        /** Each step's SQL, in the order the app runs them: 8→9, 9→10, 10→11, 11→12, 12→13. */
        val DELTAS = listOf(
            listOf(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_glossary_seriesKey_source` ON `glossary` (`seriesKey`, `source`)",
            ),
            listOf(
                "ALTER TABLE `studio_bubble` ADD COLUMN `translationOwner` TEXT NOT NULL DEFAULT 'AUTO'",
                "ALTER TABLE `studio_bubble` ADD COLUMN `sourceFromCrop` INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE `studio_chapter` ADD COLUMN `legacyTranslations` TEXT NOT NULL DEFAULT 'NONE'",
                "UPDATE `studio_bubble` SET `translationOwner` = 'LEGACY' WHERE `translatedText` <> ''",
                "UPDATE `studio_chapter` SET `legacyTranslations` = 'ASK' WHERE `id` IN " +
                    "(SELECT DISTINCT p.`chapterId` FROM `studio_page` p JOIN `studio_bubble` b ON p.`id` = b.`pageId` " +
                    "WHERE b.`translationOwner` = 'LEGACY')",
            ),
            listOf(
                "CREATE TABLE IF NOT EXISTS `token_usage` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`at` INTEGER NOT NULL, `engine` TEXT NOT NULL, `model` TEXT NOT NULL, " +
                    "`inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `reasoningTokens` INTEGER NOT NULL)",
                "CREATE INDEX IF NOT EXISTS `index_token_usage_at` ON `token_usage` (`at`)",
                "CREATE INDEX IF NOT EXISTS `index_token_usage_model` ON `token_usage` (`model`)",
                "CREATE TABLE IF NOT EXISTS `token_usage_hidden` (`model` TEXT NOT NULL, PRIMARY KEY(`model`))",
            ),
            listOf(
                "ALTER TABLE `glossary` ADD COLUMN `auto` INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE `glossary` ADD COLUMN `suggestion` TEXT",
                "CREATE TABLE IF NOT EXISTS `series_glossary_build` (`seriesKey` TEXT NOT NULL, " +
                    "`chapters` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`seriesKey`))",
                "CREATE TABLE IF NOT EXISTS `series_line` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`seriesKey` TEXT NOT NULL, `chapterId` INTEGER NOT NULL, `source` TEXT NOT NULL, " +
                    "`target` TEXT NOT NULL, `at` INTEGER NOT NULL)",
                "CREATE INDEX IF NOT EXISTS `index_series_line_seriesKey` ON `series_line` (`seriesKey`)",
                "CREATE INDEX IF NOT EXISTS `index_series_line_chapterId` ON `series_line` (`chapterId`)",
            ),
            listOf(
                "ALTER TABLE `studio_page` ADD COLUMN `attempts` INTEGER NOT NULL DEFAULT 0",
            ),
            listOf(
                "ALTER TABLE `glossary` ADD COLUMN `pronounDissent` INTEGER NOT NULL DEFAULT 0",
            ),
            listOf(
                "ALTER TABLE `glossary` ADD COLUMN `pronounDissentValue` TEXT",
                "ALTER TABLE `glossary` ADD COLUMN `uncertain` INTEGER NOT NULL DEFAULT 0",
            ),
            listOf(
                "ALTER TABLE `glossary` ADD COLUMN `targetDissent` INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE `glossary` ADD COLUMN `targetDissentValue` TEXT",
            ),
        )
    }

    /**
     * A count the series-wide rule wrote does not survive the upgrade.
     *
     * The previous version counted builds and not chapters, so a row carrying three of those could replace its rendering
     * on the first chapter the next build read. The upgrade clears the count and leaves the rendering; the chapters were
     * never recorded for it, which is what the build after the upgrade reads.
     */
    @Test fun version16ClearsACountThatWasNotMeasuredByChapter() = runBlocking<Unit> {
        writeFile(16)
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { raw ->
            raw.execSQL("UPDATE glossary SET targetDissent = 3, targetDissentValue = 'بوم جديد'")
        }
        val db = open()
        try {
            val term = db.glossary().forSeries("studio/7").single()
            assertEquals("بوم", term.target)
            assertEquals(0, term.targetDissent)
            assertNull(term.targetDissentValue)
            assertEquals(listOf(AutoGlossary.NEVER_RECORDED), term.seenChapters)
        } finally {
            db.close()
        }
    }
}
