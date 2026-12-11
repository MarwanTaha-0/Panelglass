package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The library's state as the screens see it: null while the check is still running, and the reason the app is holding
 * still once it is not [DatabaseGate.State.OK].
 *
 * Two questions are answered here and nowhere else. [DatabaseGate] reads the file's version, which settles the two
 * cases the file itself knows about (a newer build wrote it, or one with no migration from it). Then the database is
 * opened once, on a worker, because a migration can fail for a reason no header can predict: the open is the only way
 * to find out, and finding out here means a screen can say it instead of the first screen that reads a row crashing.
 *
 * Nothing is written while the answer is not OK: [com.smnexstudio.panelglass.core.data.di.DataModule.db] builds an
 * in-memory database in that case, so every query the app makes is answered by an empty one that dies with the process.
 */
@Singleton
class DatabaseHealth @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: PanelglassDb,
) {
    private val _state = MutableStateFlow<DatabaseGate.State?>(null)

    /** Null until [probe] has finished; [DatabaseGate.State.OK] when the library can be used. */
    val state: StateFlow<DatabaseGate.State?> = _state.asStateFlow()

    /** The file's own answer, without opening anything: what a caller that must not wait can read. */
    val fileState: DatabaseGate.State get() = DatabaseGate.stateOf(DatabaseGate.fileIn(context))

    /** Opens the library once and records what happened. Safe to call again: the answer is only taken the first time. */
    suspend fun probe() = withContext(Dispatchers.IO) {
        if (_state.value != null) return@withContext
        val known = fileState
        _state.value = if (known != DatabaseGate.State.OK) {
            known
        } else {
            runCatching {
                // The first query is what runs the migrations; a version this build's SQL cannot carry throws here.
                db.openHelper.writableDatabase.query("SELECT count(*) FROM sqlite_master").use { it.moveToFirst() }
                DatabaseGate.State.OK
            }.getOrElse { DatabaseGate.State.FAILED }
        }
    }
}
