package com.smnexstudio.panelglass.core.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.repo.TokenRange
import com.smnexstudio.panelglass.core.data.repo.TokenUsageRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the tokens window reads: per-model totals highest first, and a period total that hiding never changes.
 *
 * The hiding rule is the part of his spec most likely to break silently - a hidden model that also drops out of the
 * total would make the window lie about what he spent - so it is asserted here and not only on screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TokenUsageRepositoryTest {
    private lateinit var db: PanelglassDb
    private lateinit var repo: TokenUsageRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PanelglassDb::class.java)
            .allowMainThreadQueries().build()
        repo = TokenUsageRepository(db.tokenUsage())
    }

    @After fun tearDown() = db.close()

    private fun row(model: String, input: Int, output: Int, at: Long) = TokenUsageRow(
        at = at, engine = "CUSTOM", model = model, inputTokens = input, outputTokens = output, reasoningTokens = 0,
    )

    @Test
    fun theModelsAreListedHighestConsumptionFirst() = runBlocking {
        val now = 1_000_000_000L
        db.tokenUsage().record(row("google/gemma-3-12b-it", 100, 50, now - 1_000))
        db.tokenUsage().record(row("nvidia/some-big-model", 900, 400, now - 2_000))
        val view = repo.view(TokenRange.H1, now)
        assertEquals(listOf("nvidia/some-big-model", "google/gemma-3-12b-it"), view.lines.map { it.model })
        assertEquals(1450L, view.total)
    }

    @Test
    fun hidingAModelLeavesItOutOfTheListAndInTheTotal() = runBlocking {
        val now = 1_000_000_000L
        db.tokenUsage().record(row("nvidia/some-big-model", 900, 400, now - 2_000))
        db.tokenUsage().record(row("google/gemma-3-12b-it", 100, 50, now - 1_000))
        val before = repo.view(TokenRange.H1, now)
        assertEquals(1450L, before.total)

        repo.hide("nvidia/some-big-model")
        val after = repo.view(TokenRange.H1, now)

        assertEquals("the hidden model is still listed", listOf("google/gemma-3-12b-it"), after.lines.map { it.model })
        assertEquals("hiding a model changed the period's total", before.total, after.total)
        assertTrue("the hidden model is not named anywhere", after.hidden.contains("nvidia/some-big-model"))

        repo.unhide("nvidia/some-big-model")
        val back = repo.view(TokenRange.H1, now)
        assertEquals("showing it again did not bring it back", 2, back.lines.size)
        assertEquals(before.total, back.total)
    }

    @Test
    fun aPeriodOnlyCountsWhatFallsInsideIt() = runBlocking {
        val now = 1_000_000_000L
        db.tokenUsage().record(row("m", 10, 10, now - 30_000))          // 30 s ago
        db.tokenUsage().record(row("m", 1_000, 1_000, now - 7_200_000)) // two hours ago
        assertEquals(20L, repo.view(TokenRange.M10, now).total)
        assertEquals(2020L, repo.view(TokenRange.H24, now).total)
    }
}
