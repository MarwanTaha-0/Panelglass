package com.smnexstudio.panelglass.core.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule `DataModule.db` states: every version from 3 up has a path to the next one, and nothing below that is
 * migrated, so [DatabaseGate] refuses those files instead of anything being rebuilt.
 *
 * It is a plain test on purpose - no database, no Android - because the thing it guards is the list itself. A schema
 * bump that forgets its migration used to be invisible: the destructive fallback rebuilt the file empty and the app
 * carried on with an empty library. There is no fallback any more, so the same bump now leaves the file unreadable by
 * this build, and this test is what tells the builder before a user finds out.
 */
class MigrationPathTest {

    @Test fun everyVersionFromThreeHasAPathToTheNext() {
        val next = PanelglassDb.MIGRATIONS.associate { it.startVersion to it.endVersion }
        var version = 3
        while (version < DbSchema.VERSION) {
            val to = next[version]
                ?: throw AssertionError(
                    "no migration from $version: an install on that version can no longer open the database, and nothing " +
                        "rebuilds it any more",
                )
            assertTrue("a migration from $version must move forward, not to $to", to > version)
            version = to
        }
        assertEquals("the migrations must reach the schema version", DbSchema.VERSION, version)
    }

    /**
     * Nothing migrates a version-1 or version-2 file, so those are exactly the versions [DatabaseGate] refuses. A
     * migration for them added later belongs in this list, and the gate picks it up without being told.
     */
    @Test fun nothingMigratesTheVersionsBeforeThree() {
        assertTrue(
            "a migration from 1 or 2 exists, so the gate's refusal no longer covers them",
            PanelglassDb.MIGRATIONS.none { it.startVersion < 3 },
        )
    }
}
