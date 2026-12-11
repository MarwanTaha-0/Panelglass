package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.repo.SfxCacheRepository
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
 * An installed version-6 database opened by the version-7 app: the sound-effect cache gains the time each row was
 * written. Rows cached before this have no time and take 0, which is older than any cut-off the cache measures, so the
 * first write after the upgrade drops them - they are the oldest rows the cache has, and losing one costs one more
 * translation, never anything the user wrote. The site column the version-6 app added is left alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration6To7Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-6-7-test.db"

    @Before fun writeVersion6() {
        context.deleteDatabase(name)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        V6_SCHEMA.forEach(db::execSQL)
        db.execSQL("INSERT INTO sfx_cache (`key`, translated) VALUES ('$OLD_KEY', 'بوم')")
        db.execSQL("INSERT INTO sites (name, url, pinned, sortOrder, adBlockEnabled, autoTranslate, hideAdBoxes) VALUES ('Reader', 'https://read.example/', 0, 0, 1, 0, 0)")
        db.version = 6
        db.close()
    }

    @After fun cleanUp() {
        context.deleteDatabase(name)
    }

    private fun open() = Room.databaseBuilder(context, PanelglassDb::class.java, name)
        .addMigrations(*PanelglassDb.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test fun aCachedTranslationKeepsItsTextAndTakesTheOldestTime() = runBlocking {
        val db = open()
        try {
            val entry = db.sfxCache().getAll(listOf(OLD_KEY)).single()
            assertEquals("بوم", entry.translated)
            assertEquals("a row from before the column is as old as the cache gets", 0L, entry.at)
            assertEquals(1, db.sfxCache().count())
            assertEquals("the version-6 site column is untouched", false, db.sites().all().single().hideAdBoxes)
        } finally {
            db.close()
        }
    }

    @Test fun aNewTranslationIsWrittenWithItsTimeAndTheUndatedRowGoes() = runBlocking {
        val db = open()
        try {
            val cache = SfxCacheRepository(db).apply { now = { NOW } }
            cache.store(mapOf(NEW_KEY to "جديد"))

            assertEquals("جديد", cache.lookup(listOf(NEW_KEY))[NEW_KEY])
            assertEquals(NOW, db.sfxCache().getAll(listOf(NEW_KEY)).single().at)
            assertTrue("the undated row is older than any cut-off", cache.lookup(listOf(OLD_KEY)).isEmpty())
            assertEquals(1, cache.count())
        } finally {
            db.close()
        }
    }

    private companion object {
        const val OLD_KEY = "ドン|JA|EN"
        const val NEW_KEY = "バン|JA|EN"
        const val NOW = 1_700_000_000_000L

        /** Room's own v6 schema: the v5 tables, with the ad-box column the version-6 app added to sites. */
        val V6_SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS `sites` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, `iconUrl` TEXT, `pinned` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `sourceLang` TEXT, `targetLang` TEXT, `engineId` TEXT, `adBlockEnabled` INTEGER NOT NULL, `autoTranslate` INTEGER NOT NULL, `hideAdBoxes` INTEGER)",
            "CREATE TABLE IF NOT EXISTS `sfx_cache` (`key` TEXT NOT NULL, `translated` TEXT NOT NULL, PRIMARY KEY(`key`))",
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
