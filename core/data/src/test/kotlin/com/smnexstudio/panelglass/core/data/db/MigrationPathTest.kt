package com.smnexstudio.panelglass.core.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two halves of the rule `DataModule.db` states: every version from 3 up has a path to the next one, and the
 * destructive fallback covers only the versions nothing can migrate.
 *
 * It is a plain test on purpose - no database, no Android - because the thing it guards is the list itself. A schema
 * bump that forgets its migration used to be invisible: `fallbackToDestructiveMigration(true)` rebuilt the file empty
 * and the app carried on with an empty library. With the fallback narrowed, that same bump fails the open, and this
 * test is what tells the builder before a user finds out.
 */
class MigrationPathTest {

    @Test fun everyVersionFromThreeHasAPathToTheNext() {
        val next = PanelglassDb.MIGRATIONS.associate { it.startVersion to it.endVersion }
        var version = 3
        while (version < DbSchema.VERSION) {
            val to = next[version]
                ?: throw AssertionError(
                    "no migration from $version: an install on that version can no longer open the database, and the " +
                        "destructive fallback no longer covers it",
                )
            assertTrue("a migration from $version must move forward, not to $to", to > version)
            version = to
        }
        assertEquals("the migrations must reach the schema version", DbSchema.VERSION, version)
    }

    @Test fun theDestructiveFallbackIsOnlyForTheVersionsNothingCanMigrate() {
        assertTrue(
            "a migration from 1 or 2 exists, so naming those versions in the fallback hides it",
            PanelglassDb.MIGRATIONS.none { it.startVersion < 3 },
        )
    }
}
