package com.smnexstudio.panelglass.core.data.db

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * The schema version the database file on this phone is on, asked of SQLite rather than read out of the file's bytes.
 *
 * The four bytes in page one are the obvious place to look, and they are the wrong place: this app's database runs in
 * WAL mode (Room's default on every API this app supports), and in WAL a committed change lives in the `-wal` file
 * until a checkpoint folds it back into the database. The version a migration just wrote can therefore be in the log
 * while page one still says the old number, so a header read can be a whole version out of date in either direction.
 * `PRAGMA user_version` goes through the same recovery and log-replay path every other read uses, so it answers with
 * the version the app would actually see.
 *
 * The open is read-only, so nothing here writes, migrates or checkpoints anything. A file that cannot be read at this
 * moment answers null, and [DatabaseGate] treats that as "not a reason to hold still" rather than as damage: the one
 * case it happens in is a journal a killed process left behind, and the app's own writable open is what recovers it.
 */
object DatabaseFile {

    /**
     * The version the file is on, 0 for a file that is not there yet or is empty, and null when it could not be read.
     */
    fun userVersionOf(file: File): Int? {
        if (!file.isFile) return 0
        if (file.length() == 0L) return 0
        return runCatching {
            val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
            try {
                db.rawQuery("PRAGMA user_version", null).use { c -> if (c.moveToFirst()) c.getInt(0) else null }
            } finally {
                db.close()
            }
        }.getOrNull()
    }
}
