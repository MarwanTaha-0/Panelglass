package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The automatic glossary's rules, without a server: what a reply may add, what it may never overwrite, and what it must
 * not write twice.
 */
class AutoGlossaryTest {
    private val series = GlossaryEntry.studioKey(7)

    private fun entry(id: Long, source: String, target: String, auto: Boolean = false, suggestion: String? = null) =
        GlossaryEntry(id = id, seriesKey = series, source = source, target = target, auto = auto, suggestion = suggestion)

    /** A term said twice is not a term: the screen says three, and the reading holds it to that. */
    @Test
    fun aTermSaidLessThanThreeTimesIsNotTaken() {
        val reply = """
            [
              {"source": "ミナ", "target": "Mina", "count": 9},
              {"source": "先輩", "target": "Senpai", "count": 2},
              {"source": "王都", "target": "the capital", "count": 3}
            ]
        """.trimIndent()

        val found = AutoGlossary.parse(reply)

        assertEquals(listOf("ミナ", "王都"), found.map { it.source }, "the term said twice was taken")
        assertEquals(listOf(9, 3), found.map { it.count }, "the strongest terms come first")
    }

    /** A reply is read leniently - a fence, a sentence before it - but an entry missing a field is not invented. */
    @Test
    fun aReplyIsReadLenientlyAndAnIncompleteEntryIsDropped() {
        val reply = """
            Here is the glossary you asked for:
            ```json
            [{"source": "ミナ", "target": "Mina", "count": 4},
             {"source": "王都", "target": "the capital"},
             {"source": "", "target": "nothing", "count": 7},
             {"source": "ギルド", "target": "the guild", "count": 3}]
            ```
        """.trimIndent()

        assertEquals(listOf("ミナ", "ギルド"), AutoGlossary.parse(reply).map { it.source })
        assertTrue(AutoGlossary.parse("no array here at all").isEmpty(), "a reply with no array found terms in it")
    }

    /** The same term twice in one reply is one row, with the reading the series used more often. */
    @Test
    fun aTermRepeatedInTheReplyIsKeptOnce() {
        val reply = """[{"source":"ミナ","target":"Mina","count":5},{"source":"ミナ","target":"Meena","count":8}]"""

        val found = AutoGlossary.parse(reply)

        assertEquals(1, found.size)
        assertEquals("Meena", found.single().target)
    }

    /** The gender the reply read from the original line is the entry's pronoun: male is HE. */
    @Test
    fun aNameTheModelReadsAsMaleIsStoredAsHe() {
        val reply = """[{"source":"ミナ","target":"Mina","count":5,"gender":"male"}]"""

        val plan = AutoGlossary.plan(series, emptyList(), AutoGlossary.parse(reply))

        assertEquals(Pronoun.HE, plan.add.single().pronoun, "a male name was stored without its pronoun")
    }

    /** An original that says nothing, with feminine agreement in the translation: the reply says female, and that is SHE. */
    @Test
    fun aNameOnlyTheTranslationGendersIsStoredAsShe() {
        val reply = """[{"source":"ミナ","target":"مينة","count":4,"gender":"female"}]"""

        val plan = AutoGlossary.plan(series, emptyList(), AutoGlossary.parse(reply))

        assertEquals(Pronoun.SHE, plan.add.single().pronoun, "a female name was stored without its pronoun")
    }

    /** No evidence either way: the term is kept, and no pronoun is invented for it. */
    @Test
    fun aTermWithNoEvidenceKeepsNoPronoun() {
        val reply = """[{"source":"王都","target":"the capital","count":6,"gender":"unknown"},
                        {"source":"ミナ","target":"Mina","count":3}]"""

        val plan = AutoGlossary.plan(series, emptyList(), AutoGlossary.parse(reply))

        assertTrue(plan.add.all { it.pronoun == null }, "a pronoun was invented: ${plan.add.map { it.pronoun }}")
    }

    /** A pronoun he set by hand is his: a rebuild keeps it, whatever the reply says about that name. */
    @Test
    fun aPronounHeSetByHandSurvivesARebuild() {
        val his = listOf(GlossaryEntry(id = 12, seriesKey = series, source = "ミナ", target = "Mina", pronoun = Pronoun.SHE))
        val reply = """[{"source":"ミナ","target":"Meena","count":9,"gender":"male"}]"""

        val plan = AutoGlossary.plan(series, his, AutoGlossary.parse(reply))

        assertTrue(plan.add.isEmpty(), "his term was written again as an automatic one")
        assertEquals(listOf(12L), plan.suggest.map { it.id }, "the other rendering was not offered on his row")
    }

    /** The instruction asks for the field and says where the answer comes from first, or the app has no gender to read. */
    @Test
    fun theInstructionAsksForAGenderAndSaysWhereToLookFirst() {
        val system = AutoGlossary.system(Lang.AR)

        assertTrue("\"gender\"" in system, "the reply shape does not carry a gender")
        assertTrue("original line first" in system, "the instruction does not say where the answer comes from first")
        assertTrue("unknown" in system, "the instruction does not name the answer for no evidence")
    }

    /** His own term is never written over: a different rendering becomes a proposal on his row. */
    @Test
    fun aTermHeWroteKeepsItsRenderingAndTheOtherIsOffered() {
        val his = listOf(entry(11, "ミナ", "Meena"))
        val found = listOf(AutoGlossary.Term("ミナ", "Mina", 6), AutoGlossary.Term("王都", "the capital", 4))

        val plan = AutoGlossary.plan(series, his, found)

        assertEquals(listOf("王都"), plan.add.map { it.source }, "his term was written again as an automatic one")
        assertTrue(plan.add.all { it.auto }, "an added term is not marked automatic")
        assertEquals(listOf(AutoGlossary.Suggestion(11, "Mina")), plan.suggest)
    }

    /** Nothing to propose when the renderings already agree, and nothing to add for a term he has. */
    @Test
    fun hisTermWithTheSameRenderingIsLeftAlone() {
        val plan = AutoGlossary.plan(series, listOf(entry(11, "ミナ", "Mina")), listOf(AutoGlossary.Term("ミナ", "Mina", 6)))

        assertTrue(plan.isEmpty, "a term he already has the same way was written or proposed again")
    }

    /** A build twice over the same chapters writes nothing new, and still says it holds the term it read again. */
    @Test
    fun theSameTermWithTheSameRenderingIsNotAddedTwice() {
        val already = listOf(entry(21, "王都", "the capital", auto = true))
        val found = listOf(AutoGlossary.Term("王都", "the capital", 5), AutoGlossary.Term("王都", "the capital", 5))

        val plan = AutoGlossary.plan(series, already, found)

        assertTrue(plan.add.isEmpty(), "the same automatic term was written again")
        // Kept, not written again: the write deletes the app's rows the build no longer finds, and this one it found.
        assertEquals(listOf("王都"), plan.keep)
    }

    /** A term the series stopped saying is not held by the next build, which is how the write learns to delete it. */
    @Test
    fun aTermTheBuildNoLongerFindsIsNotKept() {
        val already = listOf(entry(21, "王都", "the capital", auto = true), entry(22, "ギルド", "the guild", auto = true))

        val plan = AutoGlossary.plan(series, already, listOf(AutoGlossary.Term("王都", "the capital", 5)))

        assertEquals(listOf("王都"), plan.keep)
        assertTrue(plan.add.isEmpty())
    }

    /** The app's own row follows the series: a rendering that changed is written again, not left as it was. */
    @Test
    fun theAppsOwnTermFollowsANewRendering() {
        val already = listOf(entry(21, "王都", "the capital", auto = true))

        val plan = AutoGlossary.plan(series, already, listOf(AutoGlossary.Term("王都", "the royal capital", 5)))

        assertEquals(listOf("the royal capital"), plan.add.map { it.target })
    }

    /** Case and spacing are not a second term, and a term longer than a glossary entry may hold is not written. */
    @Test
    fun aTermIsComparedByItsWordsAndKeptInsideTheEntrysLength() {
        val plan = AutoGlossary.plan(
            series,
            listOf(entry(11, " Mina ", "Mina")),
            listOf(
                AutoGlossary.Term("mina", "Meena", 4),
                AutoGlossary.Term("x".repeat(GlossaryEntry.MAX_CHARS + 1), "too long", 5),
            ),
        )

        assertTrue(plan.add.isEmpty(), "a term longer than an entry may hold was written")
        assertEquals(1, plan.suggest.size, "the same name in another case was not read as his term")
    }

    /** The instruction says what the reply has to be, so a model that follows it needs no repair. */
    @Test
    fun thePromptAsksForTheShapeTheParserReads() {
        val system = AutoGlossary.system(Lang.AR)

        assertTrue(system.contains("JSON array"), system)
        assertTrue(system.contains("\"source\""), system)
        assertTrue(system.contains("at least ${AutoGlossary.MIN_COUNT} times"), system)
        assertTrue(system.contains(Lang.AR.displayName), system)
    }
}
