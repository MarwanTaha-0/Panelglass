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

    private fun problem(id: Long, series: String = "Solo Leveling", chapter: String = "Ch $id") =
        BatchProblem(chapterId = id, chapter = chapter, series = series, kind = ProblemKind.CHAPTER_FAILED, at = id)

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

    /** A row added while another is on the list is put in front of it, and what it says replaces itself. */
    @Test fun anAddedProblemGoesOnTopAndReplacesWhatItRepeats() = runBlocking {
        repo.addProblem(problem(1))
        repo.addProblem(problem(2))
        assertEquals(listOf(2L, 1L), repo.studioProblems().map { it.chapterId })

        val again = problem(2).copy(pages = 3)
        repo.addProblem(again) { it.chapterId == 2L }
        assertEquals(listOf(again, problem(1)), repo.studioProblems())
    }

    /** The list is answered from the top, so only the newest rows are kept. */
    @Test fun onlyTheNewestProblemsAreKept() = runBlocking {
        (1L..60L).forEach { repo.addProblem(problem(it)) }
        val kept = repo.studioProblems()
        assertEquals(50, kept.size)
        assertEquals(60L, kept.first().chapterId)
        assertEquals(11L, kept.last().chapterId)
    }

    /** Taking one row off leaves every other row alone, including the ones about the same series. */
    @Test fun droppingAProblemLeavesTheOthers() = runBlocking {
        repo.addProblems(listOf(problem(1), problem(2), problem(3))) { false }
        assertEquals(listOf(1L, 2L, 3L), repo.studioProblems().map { it.chapterId })
        repo.dropProblem { it.chapterId == 2L }
        assertEquals(listOf(1L, 3L), repo.studioProblems().map { it.chapterId })
        repo.dropProblem { it.chapterId == 99L }
        assertEquals(listOf(1L, 3L), repo.studioProblems().map { it.chapterId })
        repo.dropProblem { true }
        assertTrue(repo.studioProblems().isEmpty())
    }
}
