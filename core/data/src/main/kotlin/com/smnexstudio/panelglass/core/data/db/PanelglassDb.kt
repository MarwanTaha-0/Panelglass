package com.smnexstudio.panelglass.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.HistoryEntry
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.SeriesGlossaryBuild
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.SeriesLine
import com.smnexstudio.panelglass.core.model.SeriesNotes
import com.smnexstudio.panelglass.core.model.SfxCacheEntry
import com.smnexstudio.panelglass.core.model.SfxKeyChapter
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.UserFont

/**
 * The schema version, named once.
 *
 * It lived as a bare 6 in the annotation, and the test that checks what happens to an old file carried its own copy of
 * the number. The two drifted the moment the schema moved, and the test then failed while the migration was fine.
 */
object DbSchema {
    /** Bump this with the annotation; everything that needs the number reads it here. */
    const val VERSION = 20
}

@Database(
    entities = [
        Site::class, SfxCacheEntry::class, SfxKeyChapter::class, GlossaryEntry::class, HistoryEntry::class,
        Manga::class, Chapter::class, StudioPage::class, Bubble::class, UserFont::class, SeriesNotes::class,
        TokenUsageRow::class, TokenUsageHidden::class, SeriesGlossaryBuild::class, SeriesLine::class, SeamRow::class,
    ],
    version = DbSchema.VERSION,
    // Room writes the schema of every version beside the entities (`core/data/schemas`) and refuses a build whose
    // schema changed without a version bump: a column added and not migrated used to be a crash on a phone and nothing
    // here. The files are the record a migration test can be checked against, and the diff of a version in review.
    exportSchema = true,
)
@TypeConverters(StudioConverters::class)
abstract class PanelglassDb : RoomDatabase() {
    abstract fun sites(): SiteDao
    abstract fun sfxCache(): SfxCacheDao
    abstract fun sfxKeyChapter(): SfxKeyChapterDao
    abstract fun glossary(): GlossaryDao
    abstract fun glossaryBuilds(): GlossaryBuildDao
    abstract fun seriesLines(): SeriesLineDao
    abstract fun seriesNotes(): SeriesNotesDao
    abstract fun tokenUsage(): TokenUsageDao
    abstract fun history(): HistoryDao
    abstract fun studio(): StudioDao
    abstract fun seams(): SeamDao
    abstract fun userFonts(): UserFontDao

    companion object {
        /**
         * Every migration, in order.
         *
         * There is no destructive fallback anywhere any more, so this list is the whole answer to "can this build open
         * an older file": a version with no path here is refused before the open ([DatabaseGate]), not rebuilt empty.
         * Versions 1 and 2 predate the Studio tables and have no migration, so a phone still on one gets the message
         * rather than a fresh empty library. `MigrationPathTest` holds the list to it, and `DatabaseGate` holds the file
         * that is actually on the phone.
         */
        val MIGRATIONS: Array<Migration> get() =
            arrayOf(
                MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
                MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20,
            )
    }
}

/**
 * 3 → 4: the Studio tables and `user_font`; the unused `url_etag` and `ocr_cache` go. Sites, history, glossary and
 * the SFX cache are kept. The SQL is Room's own for these entities (from the generated `PanelglassDb_Impl`): a
 * difference fails Room's schema check on open.
 */
/** What the tokens screen reads: the usage every provider reports, and the models he hid from the window. */
/**
 * 11 → 12: a glossary term the app found by itself, and the rendering it proposed for a term he already wrote, plus the
 * record of when a series' automatic glossary was last built. Every term written before this is his, which is what the
 * column's default says.
 */
/**
 * 14 -> 15: which gender the contradicting builds answered, and whether a term the app found has gone quiet.
 *
 * Both additive and defaulted. A row written before this has no dissent to attribute, and no build has failed to find
 * it, so both start at nothing rather than at a guess. No table is rebuilt and no row is touched.
 */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `pronounDissentValue` TEXT")
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `uncertain` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * 15 -> 16: how many builds have read a different rendering for an automatic row's translation.
 *
 * Additive and defaulted: a row written before this has been read no other way by any build it knows of, so it starts at
 * nothing rather than at a guess. No table is rebuilt and no row is touched.
 */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `targetDissent` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `targetDissentValue` TEXT")
    }
}

/**
 * 16 -> 17: the chapters a row's reading was already counted in.
 *
 * Additive and defaulted to `-1`, which is no chapter at all: a row written before this has no record of the chapters it
 * was counted in, and guessing them would make the upgrade itself evidence. The first build after it records what it
 * finds and counts nothing. The counts the previous version wrote came from a series-wide rule and not from chapters, so
 * they are cleared rather than carried into a rule they were never measured under. No table is rebuilt and no row is
 * dropped.
 */
val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // `-1` is no chapter: it is how a row written before this says its chapters were never recorded, and the first
        // build after the upgrade turns it into the chapters it really read.
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `seenChapters` TEXT NOT NULL DEFAULT '-1'")
        // The counts written before this version came from the series-wide rule, not from chapters: none of them may
        // stand behind a replacement, so they go. What is stored stays, and the build that follows starts from nothing.
        db.execSQL("UPDATE `glossary` SET `targetDissent` = 0, `targetDissentValue` = NULL WHERE `targetDissent` > 0")
    }
}

/**
 * 17 → 18: the seam units' state table.
 *
 * A unit's line already lives in the file beside its page; this table is the list's view of it - which two pages, which
 * box, what became of it. It starts empty: a unit from before this version has no row until the chapter's next run or
 * its backfill writes one, and a unit that failed before it has no row at all (it was only ever a line in the log).
 *
 * Both pages are foreign keys with CASCADE, so the unit goes when either page of the join does - a unit is about two
 * pages and is not a thing on its own. The indices are the two lookups the app makes: a page's own units, and a
 * chapter's (through its host pages).
 */
val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `studio_seam` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`unitId` TEXT NOT NULL, " +
                "`hostPageId` INTEGER NOT NULL, " +
                "`belowPageId` INTEGER NOT NULL, " +
                "`boxLeft` INTEGER NOT NULL, `boxTop` INTEGER NOT NULL, " +
                "`boxRight` INTEGER NOT NULL, `boxBottom` INTEGER NOT NULL, " +
                "`bandWidth` INTEGER NOT NULL, `bandRows` INTEGER NOT NULL, " +
                "`seamRow` INTEGER NOT NULL, `abovePageHeight` INTEGER NOT NULL, " +
                "`failed` TEXT, `attempts` INTEGER NOT NULL DEFAULT 0, " +
                "`accepted` INTEGER NOT NULL DEFAULT 0, `sourceText` TEXT, " +
                "`at` INTEGER NOT NULL DEFAULT 0, " +
                "FOREIGN KEY(`hostPageId`) REFERENCES `studio_page`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                "FOREIGN KEY(`belowPageId`) REFERENCES `studio_page`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        // The host page and the unit's own id are one row: the unique index is what keeps a unit from being stored twice.
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_studio_seam_hostPageId_unitId` " +
                "ON `studio_seam` (`hostPageId`, `unitId`)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_studio_seam_belowPageId` ON `studio_seam` (`belowPageId`)")
    }
}

/**
 * The unit's row learns whether its crossing sits in a balloon.
 *
 * A retry asks the reader for the unit's line again, and the floor that line is held to depends on that answer: one
 * letter inside a balloon, four on the art. The answer was decided by the run that recorded the row, where both pages'
 * balloons were in hand, and a retry has neither the plan nor the read pass to ask again. Rows written before this
 * version take the default, true, which is the same direction the pass takes for a boundary nothing judged.
 */
val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `studio_seam` ADD COLUMN `held` INTEGER NOT NULL DEFAULT 1")
    }
}

/**
 * 19 -> 20: a unit he answered as not wanted.
 *
 * Additive and defaulted to false: a row written before this was never ignored, and a default of true would take every
 * existing unit out of the export. Nothing is rebuilt and no row is touched.
 */
val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `studio_seam` ADD COLUMN `ignored` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * 13 -> 14: how many builds have contradicted a pronoun the app decided.
 *
 * Additive and defaulted: a row written before this has been contradicted by no build it knows of, so it starts at
 * nothing rather than at a guess. No table is rebuilt and no row is touched.
 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `pronounDissent` INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Additive and defaulted: every page that exists has never recorded a failure under the new rule, so it starts
        // at nothing rather than at a guess. No table is rebuilt and no row is touched.
        db.execSQL("ALTER TABLE `studio_page` ADD COLUMN `attempts` INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `auto` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `suggestion` TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `series_glossary_build` (`seriesKey` TEXT NOT NULL, " +
                "`chapters` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`seriesKey`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `series_line` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`seriesKey` TEXT NOT NULL, `chapterId` INTEGER NOT NULL, `source` TEXT NOT NULL, " +
                "`target` TEXT NOT NULL, `at` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_series_line_seriesKey` ON `series_line` (`seriesKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_series_line_chapterId` ON `series_line` (`chapterId`)")
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `token_usage` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`at` INTEGER NOT NULL, `engine` TEXT NOT NULL, `model` TEXT NOT NULL, " +
                "`inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `reasoningTokens` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_token_usage_at` ON `token_usage` (`at`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_token_usage_model` ON `token_usage` (`model`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `token_usage_hidden` (`model` TEXT NOT NULL, PRIMARY KEY(`model`))")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS `url_etag`")
        db.execSQL("DROP TABLE IF EXISTS `ocr_cache`")
        db.execSQL("CREATE TABLE IF NOT EXISTS `studio_manga` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `altTitle` TEXT NOT NULL, `author` TEXT NOT NULL, `artist` TEXT NOT NULL, `summary` TEXT NOT NULL, `genres` TEXT NOT NULL, `status` TEXT NOT NULL, `srcLang` TEXT NOT NULL, `tgtLang` TEXT NOT NULL, `exportTreeUri` TEXT, `createdAt` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `studio_chapter` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `mangaId` INTEGER NOT NULL, `number` REAL, `volume` INTEGER, `title` TEXT NOT NULL, `language` TEXT, `releaseDate` TEXT NOT NULL, `notes` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`mangaId`) REFERENCES `studio_manga`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_studio_chapter_mangaId` ON `studio_chapter` (`mangaId`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `studio_page` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `chapterId` INTEGER NOT NULL, `index` INTEGER NOT NULL, `file` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `stages` TEXT NOT NULL, `failed` TEXT, FOREIGN KEY(`chapterId`) REFERENCES `studio_chapter`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_studio_page_chapterId` ON `studio_page` (`chapterId`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `studio_bubble` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pageId` INTEGER NOT NULL, `order` INTEGER NOT NULL, `kind` TEXT NOT NULL, `polygon` TEXT NOT NULL, `sourceText` TEXT NOT NULL, `translatedText` TEXT NOT NULL, `style` TEXT NOT NULL, `region` TEXT, `sfx` TEXT, `ignored` INTEGER NOT NULL, FOREIGN KEY(`pageId`) REFERENCES `studio_page`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_studio_bubble_pageId` ON `studio_bubble` (`pageId`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `user_font` (`id` TEXT NOT NULL, `displayName` TEXT NOT NULL, `family` TEXT NOT NULL, `files` TEXT NOT NULL, `scripts` TEXT NOT NULL, `role` TEXT NOT NULL, `tags` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    }
}

/**
 * 5 → 6: a site may turn off hiding the boxes a page draws, on its own, without touching the request blocker. Null
 * means it follows the default, which is what every site saved before this column did.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `sites` ADD COLUMN `hideAdBoxes` INTEGER")
    }
}

/** 4 → 5: a glossary entry may carry a character's pronoun; a series keeps the user's notes for the AI engines. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `glossary` ADD COLUMN `pronoun` TEXT")
        db.execSQL("CREATE TABLE IF NOT EXISTS `series_notes` (`seriesKey` TEXT NOT NULL, `notes` TEXT NOT NULL, PRIMARY KEY(`seriesKey`))")
    }
}

/**
 * 6 -> 7: the sound-effect cache gains the time each row was written, so it can be held to an age as well as a count.
 *
 * Rows written before this have no time and get 0, which is older than any cut-off, so they go on the next write. That
 * is the intended reading - they are the oldest rows the cache has - and it is a cache: losing a row costs one more
 * translation, never anything the user wrote.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `sfx_cache` ADD COLUMN `at` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * 7 -> 8: a chapter's sound-effect keys are written down as they are cached, so deleting the chapter can take them.
 *
 * The cache's key is content, not a chapter, so the row cannot be found again from a chapter that is going: the text may
 * have been edited since the translation, and what the engine read need never have been saved. The table is the record
 * of what that chapter put there. No foreign key on purpose - a row left behind by a crash mid-delete costs one cache
 * entry, while a cascade here would mean a delete of the chapter could take the cache row of another chapter that holds
 * the same text.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `sfx_key_chapter` (`key` TEXT NOT NULL, `chapterId` INTEGER NOT NULL, PRIMARY KEY(`key`, `chapterId`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sfx_key_chapter_chapterId` ON `sfx_key_chapter` (`chapterId`)")
    }
}

/**
 * 8 -> 9: one glossary row per term, held by the table instead of by the code that writes it.
 *
 * The table had no key but its own id, so the REPLACE that saves a term had nothing to conflict with: a term written
 * with id 0 - which is how "remember this effect" writes one - was added again every time it was tapped, and the
 * translation a series was handed was whichever of the rows was read last. The unique index is what makes that write a
 * replacement. Rows already in the file are folded first, keeping the highest id of each pair: that is the row saved
 * last, so the user's newest rendering is the one that survives, and the alternative - refusing the file - is not
 * something this app does.
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "DELETE FROM `glossary` WHERE `id` NOT IN " +
                "(SELECT MAX(`id`) FROM `glossary` GROUP BY `seriesKey`, `source`)",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_glossary_seriesKey_source` ON `glossary` (`seriesKey`, `source`)")
    }
}

/** No v9 row says who wrote its translated text. Keep it intact and put the choice on its chapter. */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `studio_bubble` ADD COLUMN `translationOwner` TEXT NOT NULL DEFAULT 'AUTO'")
        db.execSQL("ALTER TABLE `studio_bubble` ADD COLUMN `sourceFromCrop` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `studio_chapter` ADD COLUMN `legacyTranslations` TEXT NOT NULL DEFAULT 'NONE'")
        db.execSQL("UPDATE `studio_bubble` SET `translationOwner` = 'LEGACY' WHERE `translatedText` <> ''")
        db.execSQL(
            "UPDATE `studio_chapter` SET `legacyTranslations` = 'ASK' WHERE `id` IN (" +
                "SELECT DISTINCT p.`chapterId` FROM `studio_page` p JOIN `studio_bubble` b ON p.`id` = b.`pageId` " +
                "WHERE b.`translationOwner` = 'LEGACY')",
        )
    }
}
