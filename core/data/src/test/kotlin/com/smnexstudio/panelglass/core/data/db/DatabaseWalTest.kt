package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.di.DataModule
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The version the gate decides on is the one SQLite reports, not the one page one happens to hold.
 *
 * This app's database runs in WAL mode (Room's default on every API it supports), and in WAL a committed change sits in
 * the `-wal` file until a checkpoint folds it back. So the four bytes in page one can lag behind the version a migration
 * just wrote, and a gate that read them would be deciding about a version the app is not on. These tests keep a second
 * connection open, which is what stops SQLite from checkpointing on the last close, so the file's header is exactly as
 * stale as a kill between the migration and the checkpoint would leave it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseWalTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = DatabaseGate.NAME
    private val file: File get() = context.getDatabasePath(name)

    @Before @After fun clean() {
        context.deleteDatabase(name)
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
    }

    /** A database of this build's own, written by Room, with one glossary row in it. */
    private fun roomFile(): PanelglassDb {
        val db = Room.databaseBuilder(context, PanelglassDb::class.java, name).allowMainThreadQueries().build()
        db.openHelper.writableDatabase.execSQL("INSERT INTO glossary (seriesKey, source, target) VALUES ('wal', 'a', 'b')")
        return db
    }

    /** The version in page one, as a header-reading gate would have taken it. */
    private fun headerVersion(): Int? {
        val bytes = ByteArray(64)
        file.inputStream().use { it.read(bytes) }
        if (String(bytes, 0, 16, Charsets.ISO_8859_1) != "SQLite format 3\u0000") return null
        var v = 0
        for (i in 0 until 4) v = (v shl 8) or (bytes[60 + i].toInt() and 0xFF)
        return v
    }

    @Test fun theVersionIsTheOneSqliteReports() {
        val room = roomFile()
        try {
            assertEquals(DbSchema.VERSION, DatabaseFile.userVersionOf(file))
            assertEquals(DatabaseGate.State.OK, DatabaseGate.stateOf(file))
        } finally {
            room.close()
        }
    }

    /**
     * A version written on one connection while another stays open: the header may still show the old number, and the
     * gate must not.
     */
    @Test fun aVersionThatOnlyTheLogKnowsIsStillSeen() {
        val room = roomFile()
        val other = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            other.version = DbSchema.VERSION + 1
            assertEquals(
                "the gate read page one instead of asking SQLite: header said ${headerVersion()}",
                DatabaseGate.State.NEWER,
                DatabaseGate.stateOf(file),
            )
        } finally {
            other.close()
            room.close()
        }
    }

    @Test fun aSupportedFileWithChangesInTheLogOpensNormally() = runBlocking {
        val room = roomFile()
        val other = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            other.execSQL("INSERT INTO glossary (seriesKey, source, target) VALUES ('wal2', 'c', 'd')")
            assertEquals("a file this build can read was refused", DatabaseGate.State.OK, DatabaseGate.stateOf(file))
            val opened = DataModule.db(context)
            try {
                // The real file, not the empty in-memory one the gate falls back to.
                assertEquals("d", opened.glossary().forSeries("wal2").single().target)
            } finally {
                opened.close()
            }
        } finally {
            other.close()
            room.close()
        }
    }

    /**
     * A version this build has no path from, with a page directory on disk beside it: the app is held still, and not one
     * file of the user's is touched. The sweep is the call that used to turn this into deleted art.
     */
    @Test fun anUnsupportedVersionIsBlockedAndNoPageDirectoryIsDeleted() = runBlocking {
        val room = roomFile()
        val other = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            other.version = 2
            assertEquals(DatabaseGate.State.NO_PATH, DatabaseGate.stateOf(file))

            val files = StudioFiles(File(context.filesDir, "wal-gate-studio").apply { deleteRecursively() })
            val (rel, dir) = files.newPageDir()
            val page = File(dir, "original.png").apply { writeText("art") }
            files.settle(listOf(rel))

            val db = DataModule.db(context)
            try {
                val health = DatabaseHealth(context, db)
                health.probe()
                assertEquals("the probe did not keep the library shut", DatabaseGate.State.NO_PATH, health.state.value)
                val repo = StudioRepository(db, files, health = health)
                assertEquals("a page directory was swept while the library was shut", 0, repo.sweepOrphanFiles())
                assertTrue("the page's art was deleted", page.isFile)
            } finally {
                db.close()
                files.root.deleteRecursively()
            }
            // And the database file itself is where it was, on the version it was on.
            assertTrue("the database file was deleted", file.isFile)
            assertEquals(2, DatabaseFile.userVersionOf(file))
            assertNotEquals(DbSchema.VERSION, headerVersion())
        } finally {
            other.close()
            room.close()
        }
    }
}
