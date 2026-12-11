package com.smnexstudio.panelglass.core.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The two questions the gate answers before Room touches anything: what version the file says it is, and whether this
 * build has a path from it. No database is opened here, which is the point of the check.
 */
class DatabaseGateTest {

    private fun header(version: Int, magic: String = "SQLite format 3\u0000"): ByteArray {
        val bytes = ByteArray(100)
        magic.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, 0)
        bytes[60] = ((version ushr 24) and 0xFF).toByte()
        bytes[61] = ((version ushr 16) and 0xFF).toByte()
        bytes[62] = ((version ushr 8) and 0xFF).toByte()
        bytes[63] = (version and 0xFF).toByte()
        return bytes
    }

    private fun file(bytes: ByteArray?): File =
        Files.createTempFile("gate", ".db").toFile().also { f ->
            if (bytes == null) f.delete() else f.writeBytes(bytes)
        }

    @Test fun aFileThatIsNotThereYetIsAnEmptyLibrary() {
        assertEquals(0, DatabaseFile.versionOf(file(null)))
        assertEquals(DatabaseGate.State.OK, DatabaseGate.stateOfVersion(0))
    }

    @Test fun theVersionIsReadFromTheHeader() {
        assertEquals(8, DatabaseFile.versionOf(file(header(8))))
        assertEquals(0x0102_0304, DatabaseFile.versionOf(file(header(0x0102_0304))))
    }

    @Test fun aFileThatIsNotADatabaseIsUnreadable() {
        assertNull(DatabaseFile.versionOf(file(header(8, magic = "not a database!!"))))
        assertNull(DatabaseFile.versionOf(file(ByteArray(10))))
        assertEquals(DatabaseGate.State.UNREADABLE, DatabaseGate.stateOfVersion(null))
    }

    @Test fun aNewerFileIsRefusedAndAnOlderOneWithAPathIsOpened() {
        assertEquals(DatabaseGate.State.NEWER, DatabaseGate.stateOfVersion(DbSchema.VERSION + 1))
        assertEquals(DatabaseGate.State.OK, DatabaseGate.stateOfVersion(DbSchema.VERSION))
        for (v in 3 until DbSchema.VERSION) {
            assertTrue("no path from $v", DatabaseGate.hasPathFrom(v))
            assertEquals(DatabaseGate.State.OK, DatabaseGate.stateOfVersion(v))
        }
    }

    @Test fun theVersionsBeforeTheFirstMigrationAreRefused() {
        assertFalse(DatabaseGate.hasPathFrom(2))
        assertEquals(DatabaseGate.State.NO_PATH, DatabaseGate.stateOfVersion(1))
        assertEquals(DatabaseGate.State.NO_PATH, DatabaseGate.stateOfVersion(2))
    }
}
