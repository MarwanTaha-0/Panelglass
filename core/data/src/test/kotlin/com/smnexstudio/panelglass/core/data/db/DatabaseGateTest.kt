package com.smnexstudio.panelglass.core.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The mapping the gate applies to a version, and which states keep the library shut. No file is touched here; the
 * reading of the version itself is [DatabaseWalTest]'s job.
 */
class DatabaseGateTest {

    @Test fun aFileThatIsNotThereYetIsAnEmptyLibrary() {
        assertEquals(DatabaseGate.State.OK, DatabaseGate.stateOfVersion(0))
    }

    @Test fun aVersionThatCannotBeReadIsNotAVerdict() {
        // Null is "could not be read this moment" (a journal a killed process left, a lock), and the app's own open is
        // what recovers that: it must not be turned into a refusal that would lock the library out for good.
        assertEquals(DatabaseGate.State.UNKNOWN, DatabaseGate.stateOfVersion(null))
        assertTrue(DatabaseGate.mayOpen(DatabaseGate.State.UNKNOWN))
        assertTrue(DatabaseGate.mayOpen(DatabaseGate.State.OK))
    }

    @Test fun aNewerFileIsRefusedAndAnOlderOneWithAPathIsOpened() {
        assertEquals(DatabaseGate.State.NEWER, DatabaseGate.stateOfVersion(DbSchema.VERSION + 1))
        assertFalse(DatabaseGate.mayOpen(DatabaseGate.State.NEWER))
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
        assertFalse(DatabaseGate.mayOpen(DatabaseGate.State.NO_PATH))
    }

    @Test fun aFailedOpenKeepsTheLibraryShut() {
        assertFalse(DatabaseGate.mayOpen(DatabaseGate.State.FAILED))
    }
}
