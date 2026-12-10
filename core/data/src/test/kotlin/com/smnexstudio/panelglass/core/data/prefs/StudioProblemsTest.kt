package com.smnexstudio.panelglass.core.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.ProblemKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The chapters a batch could not finish outlive the batch that raised them: they are read back after a restart, and
 * they are gone only when the user has dealt with them.
 */
class StudioProblemsTest {
    private val store: DataStore<Preferences> = MemoryDataStore()
    private val repo = SettingsRepository(store)

    @Test fun aFreshInstallHasNoProblems() = runBlocking {
        assertEquals(emptyList<BatchProblem>(), repo.studioProblems())
        assertEquals(emptyList<BatchProblem>(), repo.studioProblemsFlow.first())
    }

    @Test fun aProblemIsKeptUntilItIsDealtWith() = runBlocking {
        val problem = BatchProblem(chapterId = 7, chapter = "Ch 007", series = "Solo Leveling", kind = ProblemKind.PAGES_FAILED, pages = 1, at = 1L)
        repo.setStudioProblems(listOf(problem))
        assertEquals(listOf(problem), repo.studioProblems())
        assertEquals(listOf(problem), repo.studioProblemsFlow.first())
        repo.setStudioProblems(emptyList())
        assertTrue(repo.studioProblems().isEmpty())
    }
}
