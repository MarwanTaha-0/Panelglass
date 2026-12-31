package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * A version-18 file that already holds seam units, opened by this build.
 *
 * A phone upgrading from the release before this one has units in its table. The step adds one column, and what it has to
 * be proved against is those rows: they are still there afterwards, with every value they had, and the column they did not
 * have answers the direction the pass takes for a boundary nothing judged - a balloon's, which is the floor of one letter
 * rather than four.
 *
 * The old schema is not hand-written here: it is the one version 18 exported, which is on the test classpath (`schemas/`,
 * wired in `build.gradle.kts`), so this test cannot drift from what that version really wrote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration18To19Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-18-19-test.db"

    @Before @After fun clean() {
        context.deleteDatabase(name)
    }

    /** The tables version 18 shipped, straight from its exported schema, with one chapter, two pages and one unit. */
    private fun writeFile18WithAUnit() {
        context.deleteDatabase(name)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        for (sql in exportedCreateStatements(18)) db.execSQL(sql)
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        db.execSQL(
            "INSERT INTO studio_manga (id, title, altTitle, author, artist, summary, genres, status, srcLang, tgtLang," +
                " createdAt) VALUES (1, 'M', '', '', '', '', '', 'ONGOING', 'JA', 'EN', 0)",
        )
        db.execSQL(
            "INSERT INTO studio_chapter (id, mangaId, number, volume, title, language, releaseDate, notes, sortOrder," +
                " createdAt, legacyTranslations) VALUES (1, 1, 1.0, NULL, '', NULL, '', '', 0, 0, '')",
        )
        for (id in 1..2) {
            db.execSQL(
                "INSERT INTO studio_page (id, chapterId, `index`, file, width, height, stages, failed, attempts)" +
                    " VALUES ($id, 1, ${id - 1}, 'p$id.png', 200, 300, 0, NULL, 0)",
            )
        }
        db.execSQL(
            "INSERT INTO studio_seam (unitId, hostPageId, belowPageId, boxLeft, boxTop, boxRight, boxBottom," +
                " bandWidth, bandRows, seamRow, abovePageHeight, failed, attempts, accepted, sourceText, at)" +
                " VALUES ('seam:1:10,10,60x40', 1, 2, 10, 10, 60, 40, 200, 40, 20, 300," +
                " 'seam: the unit has no line', 2, 0, 'ごめん', 7)",
        )
        db.version = 18
        db.close()
    }

    private fun open() = Room.databaseBuilder(context, PanelglassDb::class.java, name)
        .addMigrations(*PanelglassDb.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test fun aUnitWrittenBeforeTheColumnKeepsEveryValueAndAnswersTrue() = runBlocking<Unit> {
        writeFile18WithAUnit()
        val db = open()
        try {
            val row = db.seams().unit(1, "seam:1:10,10,60x40")
            assertNotNull("the unit survived the upgrade", row)
            assertEquals("its box is what it was", 60, row!!.boxRight)
            assertEquals("its band is what it was", 20, row.seamRow)
            assertEquals("its failure is what it was", "seam: the unit has no line", row.failed)
            assertEquals("its attempts are what they were", 2, row.attempts)
            assertEquals("its source line is what it was", "ごめん", row.sourceText)
            assertEquals("and its timestamp", 7L, row.at)
            assertTrue("and the column it did not have answers a balloon's, the safe direction", row.held)
        } finally {
            db.close()
        }
    }

    /** The file a migration leaves is the file this build would have created, identity hash and all. */
    @Test fun theMigratedFileMatchesTheExportedSchema() {
        val expected = exportedIdentityHash(DbSchema.VERSION)
        assertTrue("the build did not export a schema for version ${DbSchema.VERSION}", expected != null)
        writeFile18WithAUnit()
        val db = open()
        try {
            val hash = db.openHelper.readableDatabase
                .query("SELECT identity_hash FROM room_master_table")
                .use { c -> if (c.moveToFirst()) c.getString(0) else null }
            assertEquals("a version-18 file migrated to something else", expected, hash)
        } finally {
            db.close()
        }
    }

    /**
     * Every statement version [version] exported: the tables and the indices, with Room's `${TABLE_NAME}` filled in.
     *
     * Read from the JSON the build ships rather than typed here, so this test is about the migration and not about
     * whether the test's own copy of the schema is right.
     */
    private fun exportedCreateStatements(version: Int): List<String> {
        val path = "com.smnexstudio.panelglass.core.data.db.PanelglassDb/$version.json"
        val text = javaClass.classLoader?.getResourceAsStream(path)?.bufferedReader()?.use { it.readText() }
            ?: error("no exported schema for version $version")
        val names = Regex("\"tableName\"\\s*:\\s*\"([^\"]+)\"").findAll(text).toList()
        return Regex("\"createSql\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(text).map { m ->
            val table = names.lastOrNull { it.range.first < m.range.first }?.groupValues?.get(1).orEmpty()
            m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
                .replace("\${TABLE_NAME}", table)
        }.filter { it.startsWith("CREATE TABLE") || it.contains("INDEX") }.toList()
    }

    private fun exportedIdentityHash(version: Int): String? {
        val path = "com.smnexstudio.panelglass.core.data.db.PanelglassDb/$version.json"
        val text = javaClass.classLoader?.getResourceAsStream(path)?.bufferedReader()?.use { it.readText() } ?: return null
        return Regex("\"identityHash\":\\s*\"([0-9a-f]+)\"").find(text)?.groupValues?.get(1)
    }
}
