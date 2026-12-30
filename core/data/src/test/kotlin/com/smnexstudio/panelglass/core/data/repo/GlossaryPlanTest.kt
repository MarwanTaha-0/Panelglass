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

    /** Lines the series filed, each term said [AutoGlossary.MIN_COUNT] times on both sides: a build counts these itself. */
    private fun lines(vararg said: Pair<String, String>): List<Pair<String, String>> =
        said.flatMap { (source, target) -> List(AutoGlossary.MIN_COUNT) { "$source が来た" to "ثم $target" } }

    /** A build over a series he has written terms in: his stay exactly as they are, and only the app's own are replaced. */
    @Test
    fun aBuildReplacesItsOwnTermsAndLeavesHis() = runBlocking {
        repo.upsert(entry("ミナ", "Meena"))
        repo.upsert(entry("王都", "the capital", auto = true))
        repo.upsert(entry("ギルド", "the old guild", auto = true))
        val found = listOf(AutoGlossary.Term("王都", "the royal capital", 6), AutoGlossary.Term("ギルド", "the guild", 4))
        val said = lines("王都" to "the royal capital", "ギルド" to "the guild")

        // A row the app wrote follows another rendering only after [AutoGlossary.TARGET_CORROBORATION] builds have read
        // it, so this build is run that many times. His row is read by every one of them and must never move.
        // One chapter per build: the count is of chapters, so four builds over one chapter would be one.
        // One build records the baseline and counts nothing, so the four that count come after it.
        repeat(AutoGlossary.TARGET_CORROBORATION) { build ->
            repo.applyPlan(
                series,
                AutoGlossary.plan(
                    series, repo.entries(series), found, said, fresh = true,
                    chapterOf = List(said.size) { "ch" + (build + 1) },
                ),
            )
        }

        val before = repo.entries(series).associateBy { it.source }
        assertEquals("the app's own term followed one build's rendering", "the capital", before["王都"]?.target)
        assertEquals("the old guild", before["ギルド"]?.target)

        repo.applyPlan(
            series,
            AutoGlossary.plan(
                series, repo.entries(series), found, said, fresh = true, chapterOf = List(said.size) { "ch5" },
            ),
        )

        val terms = repo.entries(series).associateBy { it.source }
        assertEquals("a term he wrote was changed by the build", "Meena", terms["ミナ"]?.target)
        assertEquals("his term came back marked automatic", false, terms["ミナ"]?.auto)
        assertEquals("the app's own term did not follow the new rendering", "the royal capital", terms["王都"]?.target)
        assertEquals("the guild", terms["ギルド"]?.target)
        assertEquals("the build left a row behind: ${terms.keys}", 3, terms.size)
    }

    /**
     * The proposals on his rows are cleared before the new ones are offered, and a build that still holds the same
     * reading offers it again: clearing without re-offering is how a proposal disappeared on the second build.
     */
    @Test
    fun aBuildClearsTheProposalsItMadeBeforeAndOffersTheOneItStillHolds() = runBlocking {
        repo.upsert(entry("ミナ", "Meena", suggestion = "Mina"))
        val plan = AutoGlossary.plan(
            series, repo.entries(series), listOf(AutoGlossary.Term("ミナ", "Mina", 5)), lines("ミナ" to "Mina"),
        )
        assertEquals("the plan skipped a proposal the write was about to clear", 1, plan.suggest.size)

        repo.applyPlan(series, plan)
        assertEquals(listOf("Mina"), repo.entries(series).mapNotNull { it.suggestion })
        assertEquals("the proposal replaced his rendering", "Meena", repo.entries(series).single().target)

        // A build that now reads it his way takes the proposal away rather than leaving it standing.
        repo.applyPlan(
            series,
            AutoGlossary.plan(series, repo.entries(series), listOf(AutoGlossary.Term("ミナ", "Meena", 5)), lines("ミナ" to "Meena")),
        )
        assertNull(repo.entries(series).single().suggestion)
    }

    /** The press the sheet offers: the proposal becomes his rendering, the proposal goes, and the row stays his. */
    @Test
    fun takingASuggestionMakesTheRenderingHisAndDropsTheProposal() = runBlocking {
        repo.upsert(entry("ミナ", "Meena", suggestion = "Mina"))
        val his = repo.entries(series).single()

        repo.takeSuggestion(series, his, "Mina")

        val after = repo.entries(series).single()
        assertEquals("Mina", after.target)
        assertNull("the proposal outlived the press that took it", after.suggestion)
        assertEquals("the row came back as the app's own", false, after.auto)
        // And the next build leaves it alone, which is what keeping it his is for.
        val plan = AutoGlossary.plan(
            series, repo.entries(series), listOf(AutoGlossary.Term("ミナ", "Meena", 5)), lines("ミナ" to "Meena"),
        )
        assertTrue("the build proposed over the rendering he took", plan.add.isEmpty())
        assertEquals(1, plan.suggest.size)
    }

    /** A build that finds nothing new still clears what the last one proposed: nothing is left offering a stale reading. */
    @Test
    fun anEmptyPlanStillClearsTheOldProposal() = runBlocking {
        repo.upsert(entry("ミナ", "Meena", suggestion = "Mina"))

        repo.applyPlan(series, AutoGlossary.Plan(emptyList(), emptyList()))

        val only = repo.entries(series).single()
        assertNull("the last build's proposal outlived a build that proposed nothing", only.suggestion)
        assertEquals("Meena", only.target)
    }

    /**
     * A term the build no longer finds is kept and marked, and it is out of the prompt until a build finds it again: one
     * reply missing a term - malformed, or read over a window that moved - is not the series dropping it.
     */
    @Test
    fun aTermTheBuildNoLongerFindsIsMarkedAndLeavesThePrompt() = runBlocking {
        repo.applyPlan(
            series,
            AutoGlossary.plan(
                series, emptyList(),
                listOf(AutoGlossary.Term("王都", "the capital", 5), AutoGlossary.Term("ギルド", "the guild", 4)),
                lines("王都" to "the capital", "ギルド" to "the guild"),
            ),
        )
        repo.upsert(entry("ミナ", "Meena"))
        assertEquals(3, repo.entries(series).size)

        repo.applyPlan(
            series,
            AutoGlossary.plan(series, repo.entries(series), listOf(AutoGlossary.Term("王都", "the capital", 5)), lines("王都" to "the capital")),
        )

        val terms = repo.entries(series)
        assertEquals("a term was deleted", setOf("ミナ", "王都", "ギルド"), terms.map { it.source }.toSet())
        assertTrue("his term was marked with the app's own", terms.single { it.source == "ミナ" }.uncertain == false)
        // Out of what the engines are told, until a build finds it again.
        assertEquals(setOf("ミナ", "王都"), repo.forSeries(series).keys)
    }

    /** The same term with the same rendering, built twice, is one row and not two. */
    @Test
    fun theSameBuildTwiceWritesTheTermOnce() = runBlocking {
        val found = listOf(AutoGlossary.Term("王都", "the capital", 5))
        val lines = lines("王都" to "the capital")
        repeat(2) { repo.applyPlan(series, AutoGlossary.plan(series, repo.entries(series), found, lines)) }

        val terms = repo.entries(series)
        assertEquals("the second build wrote the same term again: ${terms.map { it.source }}", 1, terms.size)
        assertTrue("the term came back as one he wrote", terms.single().auto)
    }
}
