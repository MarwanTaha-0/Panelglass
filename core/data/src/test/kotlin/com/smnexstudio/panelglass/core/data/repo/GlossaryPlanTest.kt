package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.model.AutoGlossary
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What one glossary build writes over a series' glossary, against the real table.
 *
 * The plan's rules are tested without a database ([com.smnexstudio.panelglass.core.model.AutoGlossaryTest]); this is the
 * other half - that writing a plan really leaves his terms where they were, really takes the app's own last build out,
 * really clears the old proposals, and really writes the new rows, in one transaction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlossaryPlanTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: GlossaryRepository

    private val series = GlossaryEntry.studioKey(7)

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = GlossaryRepository(db)
    }

    @After fun tearDown() = db.close()

    private fun entry(source: String, target: String, auto: Boolean = false, suggestion: String? = null) =
        GlossaryEntry(seriesKey = series, source = source, target = target, auto = auto, suggestion = suggestion)

    /** A build over a series he has written terms in: his stay exactly as they are, and only the app's own are replaced. */
    @Test
    fun aBuildReplacesItsOwnTermsAndLeavesHis() = runBlocking {
        repo.upsert(entry("ミナ", "Meena"))
        repo.upsert(entry("王都", "the capital", auto = true))
        repo.upsert(entry("ギルド", "the old guild", auto = true))
        val plan = AutoGlossary.plan(
            series,
            repo.entries(series),
            listOf(AutoGlossary.Term("王都", "the royal capital", 6), AutoGlossary.Term("ギルド", "the guild", 4)),
        )

        repo.applyPlan(series, plan)

        val terms = repo.entries(series).associateBy { it.source }
        assertEquals("Meena", terms["ミナ"]?.target, "a term he wrote was changed by the build")
        assertEquals(false, terms["ミナ"]?.auto, "his term came back marked automatic")
        assertEquals("the royal capital", terms["王都"]?.target, "the app's own term did not follow the new rendering")
        assertEquals("the guild", terms["ギルド"]?.target)
        assertEquals(3, terms.size, "the build left a row behind: ${terms.keys}")
    }

    /**
     * The proposals on his rows are cleared before the new ones are offered, and a build that still holds the same
     * reading offers it again: clearing without re-offering is how a proposal disappeared on the second build.
     */
    @Test
    fun aBuildClearsTheProposalsItMadeBeforeAndOffersTheOneItStillHolds() = runBlocking {
        repo.upsert(entry("ミナ", "Meena", suggestion = "Mina"))
        val plan = AutoGlossary.plan(series, repo.entries(series), listOf(AutoGlossary.Term("ミナ", "Mina", 5)))
        assertEquals(1, plan.suggest.size, "the plan skipped a proposal the write was about to clear")

        repo.applyPlan(series, plan)
        assertEquals(listOf("Mina"), repo.entries(series).mapNotNull { it.suggestion })
        assertEquals("Meena", repo.entries(series).single().target, "the proposal replaced his rendering")

        // A build that now reads it his way takes the proposal away rather than leaving it standing.
        repo.applyPlan(series, AutoGlossary.plan(series, repo.entries(series), listOf(AutoGlossary.Term("ミナ", "Meena", 5))))
        assertNull(repo.entries(series).single().suggestion)
    }

    /** A build that finds nothing new still clears what the last one proposed: nothing is left offering a stale reading. */
    @Test
    fun anEmptyPlanStillClearsTheOldProposal() = runBlocking {
        repo.upsert(entry("ミナ", "Meena", suggestion = "Mina"))

        repo.applyPlan(series, AutoGlossary.Plan(emptyList(), emptyList()))

        val only = repo.entries(series).single()
        assertNull(only.suggestion, "the last build's proposal outlived a build that proposed nothing")
        assertEquals("Meena", only.target)
    }

    /** The same term with the same rendering, built twice, is one row and not two. */
    @Test
    fun theSameBuildTwiceWritesTheTermOnce() = runBlocking {
        val found = listOf(AutoGlossary.Term("王都", "the capital", 5))
        repeat(2) { repo.applyPlan(series, AutoGlossary.plan(series, repo.entries(series), found)) }

        val terms = repo.entries(series)
        assertEquals(1, terms.size, "the second build wrote the same term again: ${terms.map { it.source }}")
        assertTrue(terms.single().auto, "the term came back as one he wrote")
    }
}
