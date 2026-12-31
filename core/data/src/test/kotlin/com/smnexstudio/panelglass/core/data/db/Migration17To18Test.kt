package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * A version-17 file opened by this build: the seam units' table arrives, and nothing else moves.
 *
 * The step adds one table and touches no existing row, so what there is to prove is the table itself - that it is the
 * shape the build expects, that a unit takes a row, and that the two pages it joins are what keep it alive. The file it
 * leaves behind is also held to the schema the build exports, which is what a phone checks at its first launch.
 *
 * The old schema is not hand-written here: it is the one version 17 exported, which is on the test classpath
 * (`schemas/`, wired in `build.gradle.kts`), so this test cannot drift from what that version really wrote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration17To18Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-17-18-test.db"
    private val root = File(context.cacheDir, "migration-17-18").apply { deleteRecursively(); mkdirs() }

    @Before @After fun clean() {
        context.deleteDatabase(name)
        root.deleteRecursively()
    }

    /** The tables version 17 shipped, straight from its exported schema. */
    private fun writeFile17() {
        context.deleteDatabase(name)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        for (sql in exportedCreateStatements(17)) db.execSQL(sql)
        // Room's own bookkeeping table: the open reads the identity hash out of it, and a file this build did not create
        // has to carry it or the open fails before the migration is ever asked for.
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        db.version = 17
        db.close()
    }

    private fun open() = Room.databaseBuilder(context, PanelglassDb::class.java, name)
        .addMigrations(*PanelglassDb.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test fun aVersion17FileGainsTheSeamTable() = runBlocking<Unit> {
        writeFile17()
        val db = open()
        try {
            assertEquals("nothing is a unit yet", 0, db.seams().forChapter(1).size)
            val id = db.seams().insert(
                SeamRow(
                    unitId = "seam:1:0,0,10x10", hostPageId = 1, belowPageId = 2,
                    boxLeft = 0, boxTop = 0, boxRight = 10, boxBottom = 10,
                    bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 100,
                ),
            )
            val row = requireNotNull(db.seams().row(id))
            assertEquals("the unit names both pages of its join", 2L, row.belowPageId)
            assertEquals("a unit nobody has answered for is not unfinished", 0, db.seams().unfinished(1))
        } finally {
            db.close()
        }
    }

    /** The unit goes when either page of its join does: it is about two pages, not a thing of its own. */
    @Test fun aUnitLeavesWithEitherOfItsPages() = runBlocking<Unit> {
        writeFile17()
        val db = open()
        try {
            val repo = StudioRepository(db, StudioFiles(File(root, "studio")))
            val pages = (1..2).map { n ->
                val (rel, dir) = repo.files.newPageDir()
                File(dir, "original.png").writeText("page-$n")
                StudioPage(chapterId = 0, index = n - 1, file = "$rel/original.png", width = 100, height = 150)
            }
            val chapterId = repo.import(
                ImportTarget.NewManga(Manga(title = "M", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0, number = 1f)),
                pages,
            )
            val host = repo.pageList(chapterId)
            val id = db.seams().insert(
                SeamRow(
                    unitId = "seam:${host[0].id}:0,0,10x10", hostPageId = host[0].id, belowPageId = host[1].id,
                    boxLeft = 0, boxTop = 0, boxRight = 10, boxBottom = 10,
                    bandWidth = 100, bandRows = 20, seamRow = 10, abovePageHeight = 100,
                ),
            )
            assertNotNull(db.seams().row(id))
            assertEquals("the chapter's units are found through the host page", 1, db.seams().forChapter(chapterId).size)
            db.openHelper.writableDatabase.execSQL("DELETE FROM studio_page WHERE id = ${host[1].id}")
            assertNull("the page below took the unit with it", db.seams().row(id))
        } finally {
            db.close()
        }
    }

    /** The file a migration leaves is the file this build would have created, identity hash and all. */
    @Test fun theMigratedFileMatchesTheExportedSchema() = runBlocking<Unit> {
        val expected = exportedIdentityHash(DbSchema.VERSION)
        assertTrue("the build did not export a schema for version ${DbSchema.VERSION}", expected != null)
        writeFile17()
        val db = open()
        try {
            val hash = db.openHelper.readableDatabase
                .query("SELECT identity_hash FROM room_master_table")
                .use { c -> if (c.moveToFirst()) c.getString(0) else null }
            assertEquals("a version-17 file migrated to something else", expected, hash)
        } finally {
            db.close()
        }
    }

    /**
     * Every statement version [version] exported: the tables and the indices, with Room's `${TABLE_NAME}` filled in.
     *
     * An index's own statement carries no table name of its own, so each one takes the name of the entity it sits in -
     * the last `tableName` before it in the file.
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
