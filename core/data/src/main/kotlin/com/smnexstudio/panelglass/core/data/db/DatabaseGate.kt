package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import java.io.File

/**
 * Whether this build may open the library at all, decided from the file before Room touches it.
 *
 * Nothing in the app rebuilds a database on its own. The destructive fallback used to be the answer to a file this
 * build could not read, and it emptied the library: every series, chapter, page and its lettering, on the first launch
 * after a version mistake. `exportSchema = false` means Room has no schema on disk to compare against, and the
 * migrations are only proven by the tests that replay them, so a file this build cannot read is a real possibility
 * rather than a theoretical one. When it happens the app says so and stops: no open, no import, no export, no delete,
 * and the file is left exactly as it was for the build that can read it.
 */
object DatabaseGate {

    /** The database's file name, named once so the builder and the check cannot drift. */
    const val NAME = "panelglass.db"

    enum class State {
        /** Absent, empty, or a version this build has a path from: the app opens it. */
        OK,

        /** Written by a newer build. This one cannot read it, and must not write to it or delete anything. */
        NEWER,

        /** A version this build has no migration from (anything before 3), so opening it would mean losing it. */
        NO_PATH,

        /** Present, and not a database this app recognises. */
        UNREADABLE,

        /** The path looked right and the open still failed, so a migration this build carries did not run. */
        FAILED,
    }

    fun fileIn(context: Context): File = context.getDatabasePath(NAME)

    fun stateOf(file: File): State = stateOfVersion(DatabaseFile.versionOf(file))

    fun stateOfVersion(version: Int?): State = when {
        version == null -> State.UNREADABLE
        version == 0 -> State.OK
        version > DbSchema.VERSION -> State.NEWER
        hasPathFrom(version) -> State.OK
        else -> State.NO_PATH
    }

    /**
     * Whether [PanelglassDb.MIGRATIONS] carries a file from [version] to the schema this build writes.
     *
     * The same walk `MigrationPathTest` makes over the list, done here against the file that is actually on the phone:
     * a version with no step forward is a version that can only be opened by rebuilding it empty, which this app no
     * longer does.
     */
    fun hasPathFrom(version: Int): Boolean {
        val next = PanelglassDb.MIGRATIONS.associate { it.startVersion to it.endVersion }
        var at = version
        while (at < DbSchema.VERSION) {
            at = next[at] ?: return false
        }
        return at == DbSchema.VERSION
    }
}
