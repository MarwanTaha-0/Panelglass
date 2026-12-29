package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import java.io.File

/**
 * Whether this build may open the library at all, decided from the file before Room touches it.
 *
 * Nothing in the app rebuilds a database on its own. The destructive fallback used to be the answer to a file this
 * build could not read, and it emptied the library: every series, chapter, page and its lettering, on the first launch
 * after a version mistake. The migrations are proven by the schemas committed beside the entities and by the tests
 * that replay each one, which is every path this build knows: a file from a newer build, or from a version with no
 * migration, is a real possibility rather than a theoretical one. When it is known that this build cannot read the file, the app says so and stops: no
 * import, no export, no delete, and the file is left exactly as it was for the build that can read it.
 *
 * The version is asked of SQLite ([DatabaseFile.userVersionOf]) and not read out of page one, because this database
 * runs in WAL mode: the version a migration just wrote can sit in the `-wal` file while the header still shows the old
 * number, and a decision taken on the header would then be about a version the app is not on.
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

        /**
         * The version could not be read at this moment: a journal a killed process left behind, a lock, a file the
         * platform refused to open read-only.
         *
         * Not a reason to hold still. The case this happens in is one the app's own writable open recovers, and with no
         * destructive fallback a file that is really unreadable fails that open and lands on [FAILED]. Blocking here
         * instead would lock a recoverable library out of the app for good, since the recovery is the open itself.
         */
        UNKNOWN,

        /** The path looked right and the open still failed, so a migration this build carries did not run. */
        FAILED,
    }

    fun fileIn(context: Context): File = context.getDatabasePath(NAME)

    fun stateOf(file: File): State = stateOfVersion(DatabaseFile.userVersionOf(file))

    fun stateOfVersion(version: Int?): State = when {
        version == null -> State.UNKNOWN
        version == 0 -> State.OK
        version > DbSchema.VERSION -> State.NEWER
        hasPathFrom(version) -> State.OK
        else -> State.NO_PATH
    }

    /** Whether the library may be opened at all: only the states that are known to be wrong keep it shut. */
    fun mayOpen(state: State): Boolean = state == State.OK || state == State.UNKNOWN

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
