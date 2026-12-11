package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.di.DataModule
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The database exactly as the app opens it ([DataModule.db]) when the file on the phone has no migration path: a
 * version from before 3 (no Migration was written for it) or a newer one (an older APK installed over a newer build).
 *
 * Neither is rebuilt any more. The fallback that used to empty the file and carry on is gone, so the app starts on an
 * empty in-memory schema, says why on its own screen, and leaves the file exactly as it was for the build that can read
 * it. That last part is what this holds: the version and the rows of the old file are still there afterwards. Versions
 * 3 and up migrate ([Migration3To4Test] through [Migration7To8Test]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnmigratedVersionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = DatabaseGate.NAME

    @Before @After fun clean() { context.deleteDatabase(name) }

    private fun writeOldFile(version: Int) {
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        db.execSQL("CREATE TABLE legacy_thing (id INTEGER PRIMARY KEY, value TEXT)")
        db.execSQL("INSERT INTO legacy_thing (value) VALUES ('invented')")
        db.version = version
        db.close()
    }

    private fun tables(db: PanelglassDb): Set<String> =
        db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }

    /** The file is still the one that was written: same version, same rows, nothing rebuilt over it. */
    private fun assertFileUntouched(version: Int) {
        val file = context.getDatabasePath(name)
        assertEquals("the file's version was changed", version, DatabaseFile.userVersionOf(file))
        val raw = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            raw.rawQuery("SELECT value FROM legacy_thing", null).use { c ->
                assertTrue("the old file's rows are gone", c.moveToFirst())
                assertEquals("invented", c.getString(0))
            }
        } finally {
            raw.close()
        }
    }

    private fun checkRefused(version: Int, expected: DatabaseGate.State) = runBlocking {
        writeOldFile(version)
        assertEquals(expected, DatabaseGate.stateOf(context.getDatabasePath(name)))
        val db = DataModule.db(context)
        try {
            // The app still starts, on an empty schema of its own, and can be written to without touching the file.
            val t = tables(db)
            assertFalse("the old file was opened and rebuilt", "legacy_thing" in t)
            assertTrue(t.containsAll(listOf("sites", "glossary", "series_notes", "history")))
            db.glossary().upsert(GlossaryEntry(seriesKey = "s", source = "a", target = "b"))
            assertEquals(1, db.glossary().forSeries("s").size)
        } finally {
            db.close()
        }
        assertFileUntouched(version)
    }

    @Test fun aVersionWithNoMigrationIsRefusedAndLeftWhole() = checkRefused(2, DatabaseGate.State.NO_PATH)

    @Test fun aNewerFileFromALaterBuildIsRefusedAndLeftWhole() =
        checkRefused(DbSchema.VERSION + 1, DatabaseGate.State.NEWER)
}
