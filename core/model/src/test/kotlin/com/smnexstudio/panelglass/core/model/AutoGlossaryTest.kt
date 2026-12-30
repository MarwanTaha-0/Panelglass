package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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

    /**
     * Lines the series filed: each term said [count] times on each side, plus [others] lines that say none of them.
     *
     * A build counts these itself now, so every plan here is given the lines its reply is supposed to be about.
     */
    private fun lines(
        vararg said: Pair<String, String>,
        count: Int = AutoGlossary.MIN_COUNT,
        others: Int = 0,
    ): List<Pair<String, String>> =
        said.flatMap { (source, target) -> List(count) { "$source が来た" to "ثم $target" } } +
            List(others) { "静かな部屋" to "غرفة هادئة" }

    /**
     * "Crow" and "The Crow" are one term, and the row keeps the form the series writes more often.
     *
     * The article is how the line said it, not part of what the series calls the thing. Two rows said it twice in every
     * prompt, and the one the model was told about twice was the same word.
     */
    @Test
    fun aTermWrittenWithItsArticleIsOneTermAndKeepsTheFormTheSeriesUses() {
        // Five lines say "The Crow", one says "Crow" on its own: the article is how this series writes it.
        val pairs = List(5) { "The Crow が来た" to "ثم الغراب" } + listOf("Crow が来た" to "ثم الغراب")
        val found = listOf(AutoGlossary.Term("The Crow", "الغراب", 5), AutoGlossary.Term("Crow", "الغراب", 1))

        val plan = AutoGlossary.plan(series, emptyList(), found, pairs, tgt = Lang.AR)

        assertEquals(1, plan.add.size, "the two spellings made two rows: ${plan.add.map { it.source }}")
        assertEquals("The Crow", plan.add.single().source, "the row lost the form the series writes")
        assertEquals("الغراب", plan.add.single().target)
    }

    /** The same term without its article in most lines keeps the bare form. */
    @Test
    fun aTermTheSeriesWritesWithoutItsArticleKeepsTheBareForm() {
        val pairs = listOf("The Crow が来た" to "ثم الغراب") + List(5) { "Crow が来た" to "ثم الغراب" }
        val found = listOf(AutoGlossary.Term("The Crow", "الغراب", 1), AutoGlossary.Term("Crow", "الغراب", 5))

        val plan = AutoGlossary.plan(series, emptyList(), found, pairs, tgt = Lang.AR)

        assertEquals(listOf("Crow"), plan.add.map { it.source })
    }

    /** Two sources the translations both rendered the same way are one term, and the lines decide which one stays. */
    @Test
    fun twoSourcesWithOneRenderingAreOneTerm() {
        val pairs = List(4) { "SUHP が来た" to "ثم سو" } + List(3) { "SUH が来た" to "ثم سو" }
        val found = listOf(AutoGlossary.Term("SUH", "سو", 3), AutoGlossary.Term("SUHP", "سو", 4))

        val plan = AutoGlossary.plan(series, emptyList(), found, pairs, tgt = Lang.AR)

        assertEquals(1, plan.add.size, "two rows were written for one rendering: ${plan.add.map { it.source }}")
        assertEquals("SUHP", plan.add.single().source, "the row did not go to the source the lines back more")
    }

    /** A rendering that is the original string again is not a translation, and a row is not written for it. */
    @Test
    fun aRenderingTheSameAsTheOriginalIsNotATerm() {
        val pairs = List(3) { "3B2S が来た" to "ثم 3B2S" }
        val found = listOf(AutoGlossary.Term("3B2S", "3B2S", 3))

        val plan = AutoGlossary.plan(series, emptyList(), found, pairs, tgt = Lang.AR)

        assertTrue(plan.add.isEmpty(), "a term whose rendering is its own source was written: ${plan.add.map { it.source }}")
    }

    /** A rendering outside the series' own script is not a translation of it. */
    @Test
    fun aRenderingInAnotherScriptIsNotATerm() {
        val pairs = List(3) { "JOOHEON が来た" to "ثم JOOHEON" }
        val found = listOf(AutoGlossary.Term("JOOHEON", "JOOHEON", 3), AutoGlossary.Term("ミナ", "Mina", 3))
        val lines = pairs + List(3) { "ミナ が来た" to "ثم Mina" }

        val plan = AutoGlossary.plan(series, emptyList(), found, lines, tgt = Lang.AR)

        assertTrue(plan.add.isEmpty(), "a Latin rendering was filed in an Arabic series: ${plan.add.map { it.target }}")
    }

    /**
     * A term said three times on both sides inside one chapter is the series' word, and it is a row.
     *
     * It used to wait for a second chapter, which kept the first build of a series from writing anything at all: the
     * call was spent on a reply that could only be empty. Marwan's call is that one chapter is enough.
     */
    @Test
    fun aTermSaidInOneChapterIsARow() {
        val pairs = List(3) { "ミナ が来た" to "ثم مينة" }
        val found = listOf(AutoGlossary.Term("ミナ", "مينة", 3))

        val oneChapter = AutoGlossary.plan(series, emptyList(), found, pairs, chapterOf = List(3) { "10" }, tgt = Lang.AR)

        assertEquals(listOf("ミナ"), oneChapter.add.map { it.source }, "a word said three times in one chapter was dropped")
    }

    /** And a caller that gives no chapters turns the chapter rule off rather than dropping everything. */
    @Test
    fun withoutChaptersTheChapterRuleIsOff() {
        val pairs = List(3) { "ミナ が来た" to "ثم مينة" }
        val found = listOf(AutoGlossary.Term("ミナ", "مينة", 3))

        val plan = AutoGlossary.plan(series, emptyList(), found, pairs, tgt = Lang.AR)

        assertEquals(1, plan.add.size)
    }

    /** The article in front of a word does not make it a name: "The" plus a word is judged as the word. */
    @Test
    fun anArticleDoesNotCarryAPhrasePastTheGuards() {
        // "the" alone is a function word and is refused; "The Crow" is judged as "Crow", which the rules keep.
        val pairs = List(3) { "The Crow が来た" to "ثم الغراب" } + List(3) { "the が来た" to "ثم ال" }
        val found = listOf(AutoGlossary.Term("The Crow", "الغراب", 3), AutoGlossary.Term("the", "ال", 3))

        val plan = AutoGlossary.plan(series, emptyList(), found, pairs, tgt = Lang.AR)

        assertEquals(listOf("The Crow"), plan.add.map { it.source }, "the guards judged the article instead of the word")
    }

    /** A caller that does not know the target language turns that check off rather than refusing everything. */
    @Test
    fun withoutATargetLanguageTheScriptCheckIsOff() {
        val pairs = List(3) { "ミナ が来た" to "ثم Mina" }
        val found = listOf(AutoGlossary.Term("ミナ", "Mina", 3))

        val plan = AutoGlossary.plan(series, emptyList(), found, pairs)

        assertEquals(1, plan.add.size)
    }

    /** A term said twice is not a term: the screen says three, and the lines are what holds it to that. */
    @Test
    fun aTermSaidLessThanThreeTimesIsNotTaken() {
        val reply = """
            [
              {"source": "ミナ", "target": "Mina", "count": 9},
              {"source": "先輩", "target": "Senpai", "count": 2},
              {"source": "王都", "target": "the capital", "count": 3}
            ]
        """.trimIndent()

        // The reply is read whole: its own count is not evidence, so nothing is dropped here on it.
        val found = AutoGlossary.parse(reply)
        assertEquals(listOf("ミナ", "王都", "先輩"), found.map { it.source })

        // And the build counts the lines: the term said twice in them is not a term.
        val plan = AutoGlossary.plan(
            series, emptyList(), found,
            lines("ミナ" to "Mina", "王都" to "the capital") + List(2) { "先輩 が来た" to "ثم Senpai" },
        )
        assertEquals(listOf("ミナ", "王都"), plan.add.map { it.source }, "a term the lines said twice was taken")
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

    /** A function word the published list names is never stored, whatever the engine sends. */
    @Test
    fun aFunctionWordTheListNamesIsNeverStored() {
        val found = listOf(AutoGlossary.Term("is", "يكون", 40), AutoGlossary.Term("he", "هو", 30))

        val plan = AutoGlossary.plan(series, emptyList(), found, lines("is" to "يكون", "he" to "هو", count = 40))

        assertTrue(plan.add.isEmpty(), "a function word was stored: ${plan.add.map { it.source }}")
    }

    /** The rule needs no list: a word the series says in a large share of its lines is a word it uses everywhere. */
    @Test
    fun aWordInALargeShareOfTheLinesIsRefusedWithoutAnyList() {
        val found = listOf(AutoGlossary.Term("Zephyrion", "زيفيريون", 90))

        val plan = AutoGlossary.plan(
            series, emptyList(), found, lines("Zephyrion" to "زيفيريون", count = 90, others = 110), linesRead = 200,
        )

        assertTrue(plan.add.isEmpty(), "a word in 45% of the lines was stored")
    }

    /** A name said often is still a name: the rule is about the share, not about the count. */
    @Test
    fun aNameSaidOftenIsStillKept() {
        val found = listOf(AutoGlossary.Term("Zephyrion", "زيفيريون", 12))

        val plan = AutoGlossary.plan(
            series, emptyList(), found, lines("Zephyrion" to "زيفيريون", count = 12, others = 188), linesRead = 200,
        )

        assertEquals(listOf("Zephyrion"), plan.add.map { it.source }, "a real name was refused for being said often")
    }

    /** Two letters is "is" or "في", not a name. */
    @Test
    fun aTwoCharacterWordIsRefused() {
        val found = listOf(AutoGlossary.Term("hk", "هك", 9))

        val plan = AutoGlossary.plan(series, emptyList(), found, lines("hk" to "هك", count = 9))

        assertTrue(plan.add.isEmpty(), "a two-letter word was stored")
    }

    /** A name of two kana or two han is an ordinary name, and the length rule does not reach it. */
    @Test
    fun aTwoCharacterJapaneseNameIsKept() {
        val found = listOf(AutoGlossary.Term("ミナ", "Mina", 9))

        val plan = AutoGlossary.plan(series, emptyList(), found, lines("ミナ" to "Mina", count = 9))

        assertEquals(listOf("ミナ"), plan.add.map { it.source }, "a two-character Japanese name was refused")
    }

    /** An entry he wrote is his: the guards run over what the engine found and never reach his rows. */
    @Test
    fun theGuardsNeverTouchAnEntryHeWrote() {
        val his = listOf(GlossaryEntry(id = 31, seriesKey = series, source = "is", target = "هو"))
        val found = listOf(AutoGlossary.Term("is", "يكون", 40))

        val plan = AutoGlossary.plan(series, his, found, lines("is" to "يكون", count = 40), linesRead = 100)

        assertTrue(plan.add.isEmpty(), "his entry was written over")
        assertTrue(plan.suggest.isEmpty(), "his entry was touched by a guard")
    }

    /** The gender the second request answered from the original lines is the entry's pronoun: male is HE. */
    @Test
    fun aNameTheModelReadsAsMaleIsStoredAsHe() {
        val reply = """[{"source":"ミナ","target":"Mina","count":5,"gender":"male"}]"""

        val plan = AutoGlossary.plan(
            series, emptyList(), AutoGlossary.parse(reply), lines("ミナ" to "Mina"),
            genders = mapOf("ミナ" to Pronoun.HE),
        )

        assertEquals(Pronoun.HE, plan.add.single().pronoun, "a male name was stored without its pronoun")
    }

    /**
     * An original that says nothing stays null, and a gender a reply volunteers beside a translation is not read at all.
     *
     * The translation is the app's own work: reading a gender out of it would be reading the app's mistake back as
     * evidence, which is why the glossary reply no longer asks for one and this one is ignored.
     */
    @Test
    fun aNameTheOriginalSaysNothingAboutStaysWithoutAPronoun() {
        val reply = """[{"source":"ミナ","target":"مينة","count":4,"gender":"unknown"}]"""

        val plan = AutoGlossary.plan(series, emptyList(), AutoGlossary.parse(reply), lines("ミナ" to "مينة"))

        assertEquals(null, plan.add.single().pronoun, "a pronoun was read out of the translation")
    }

    /** A name that was null is asked again on every build: the first one that finds evidence sets it, and then it stays. */
    @Test
    fun aLaterBuildSetsAPronounTheFirstOneCouldNot() {
        val mine = listOf(GlossaryEntry(id = 21, seriesKey = series, source = "ミナ", target = "Mina", auto = true))
        val later = """[{"source":"ミナ","target":"Mina","count":7,"gender":"female"}]"""

        val plan = AutoGlossary.plan(
            series, mine, AutoGlossary.parse(later), lines("ミナ" to "Mina"), genders = mapOf("ミナ" to Pronoun.SHE),
        )

        assertEquals(Pronoun.SHE, plan.add.single().pronoun, "a later build did not fill the pronoun it found")

        // And once it is there, a build over the same text that disagrees leaves it alone: the same lines cannot be
        // read twice and mean something else.
        val set = listOf(GlossaryEntry(id = 21, seriesKey = series, source = "ミナ", target = "Mina", pronoun = Pronoun.SHE, auto = true))
        val again = """[{"source":"ミナ","target":"Mina","count":7,"gender":"male"}]"""

        val second = AutoGlossary.plan(
            series, set, AutoGlossary.parse(again), lines("ミナ" to "Mina"), genders = mapOf("ミナ" to Pronoun.HE),
        )

        assertTrue(second.add.isEmpty(), "a set pronoun was written over: ${second.add.map { it.pronoun }}")
        assertEquals(listOf("ミナ"), second.keep, "the row stopped standing")
    }

    /**
     * A chapter finished since the last build is new original text, and the one thing that may correct a gender the app
     * had settled on: a character read once off the opening chapters has since had more of the series say who she is.
     */
    @Test
    fun aChapterFinishedSinceTheLastBuildCorrectsAGender() {
        val settled = listOf(
            GlossaryEntry(id = 21, seriesKey = series, source = "ミナ", target = "Mina", pronoun = Pronoun.HE, auto = true),
        )
        val reply = AutoGlossary.parse("""[{"source":"ミナ","target":"Mina","count":7,"gender":"female"}]""")

        val genders = mapOf("ミナ" to Pronoun.SHE)
        val sameText = AutoGlossary.plan(series, settled, reply, lines("ミナ" to "Mina"), genders = genders)
        assertTrue(sameText.add.isEmpty(), "a rebuild over the same text re-decided a settled gender")

        // One contradicting build is not enough: it is written down and counted, and the row keeps what it had.
        val once = AutoGlossary.plan(series, settled, reply, lines("ミナ" to "Mina"), fresh = true, genders = genders)
        assertEquals(Pronoun.HE, once.add.single().pronoun, "one contradicting build overruled the stored gender")
        assertEquals(1, once.add.single().pronounDissent, "the contradiction was not counted")

        // The second build that says the same thing is the one that changes it.
        val twice = AutoGlossary.plan(series, once.add, reply, lines("ミナ" to "Mina"), fresh = true, genders = genders)
        assertEquals(Pronoun.SHE, twice.add.single().pronoun, "two builds agreeing did not correct the gender")
        assertEquals(21L, twice.add.single().id, "the correction was written as a new row instead of the row it corrects")
        assertEquals(0, twice.add.single().pronounDissent, "the count was not cleared after the correction")
    }

    /** No evidence either way: the term is kept, and no pronoun is invented for it. */
    @Test
    fun aTermWithNoEvidenceKeepsNoPronoun() {
        val reply = """[{"source":"王都","target":"the capital","count":6,"gender":"unknown"},
                        {"source":"ミナ","target":"Mina","count":3}]"""

        val plan = AutoGlossary.plan(
            series, emptyList(), AutoGlossary.parse(reply), lines("王都" to "the capital", "ミナ" to "Mina"),
        )

        assertTrue(plan.add.all { it.pronoun == null }, "a pronoun was invented: ${plan.add.map { it.pronoun }}")
    }

    /** A pronoun he set by hand is his: a rebuild keeps it, whatever the reply says about that name. */
    @Test
    fun aPronounHeSetByHandSurvivesARebuild() {
        val his = listOf(GlossaryEntry(id = 12, seriesKey = series, source = "ミナ", target = "Mina", pronoun = Pronoun.SHE))
        val reply = """[{"source":"ミナ","target":"Meena","count":9,"gender":"male"}]"""

        val plan = AutoGlossary.plan(
            series, his, AutoGlossary.parse(reply), lines("ミナ" to "Meena"), genders = mapOf("ミナ" to Pronoun.HE),
        )

        assertTrue(plan.add.isEmpty(), "his term was written again as an automatic one")
        assertEquals(listOf(12L), plan.suggest.map { it.id }, "the other rendering was not offered on his row")
    }

    /**
     * The gender is asked for on its own request, over the original lines only: the glossary request no longer asks for
     * it, so a model can never read a gender with the app's own translation of the line in front of it.
     */
    @Test
    fun theGenderIsAskedForOnARequestThatCarriesNoTranslation() {
        val glossary = AutoGlossary.system(Lang.AR)
        assertFalse("\"gender\"" in glossary, "the glossary request still asks for a gender")

        val gender = AutoGlossary.genderSystem()
        assertTrue("\"gender\"" in gender, "the gender reply shape does not carry a gender")
        assertTrue("original lines" in gender, "the instruction does not say the original is the only evidence")
        assertTrue("unknown" in gender, "the instruction does not name the answer for no evidence")

        // The payload is the original lines and the names, and nothing of the translation.
        val payload = AutoGlossary.genderPayload(listOf("ミナ"), listOf("ミナは来た", "ミナは行った"))
        assertTrue(payload.contains("ミナは来た"), payload)
        assertTrue("- ミナ\n" in payload, payload)
        assertFalse("=>" in payload, "the gender request carries a translation: $payload")

        val genders = AutoGlossary.parseGenders("""[{"source":"ミナ","gender":"female"},{"source":"王都","gender":"unknown"}]""")
        assertEquals(mapOf("ミナ" to Pronoun.SHE), genders, "the gender reply was not read")
    }

    /** The model's count is not evidence: a term the reply says forty times and the lines say twice is not a term. */
    @Test
    fun aCountTheReplyClaimsIsNotBelieved() {
        val found = listOf(AutoGlossary.Term("ミナ", "Mina", 40))

        val plan = AutoGlossary.plan(series, emptyList(), found, lines("ミナ" to "Mina", count = 2))

        assertTrue(plan.add.isEmpty(), "the reply's own count was believed: ${plan.add.map { it.source }}")
    }

    /** His own term is never written over: a different rendering becomes a proposal on his row. */
    @Test
    fun aTermHeWroteKeepsItsRenderingAndTheOtherIsOffered() {
        val his = listOf(entry(11, "ミナ", "Meena"))
        val found = listOf(AutoGlossary.Term("ミナ", "Mina", 6), AutoGlossary.Term("王都", "the capital", 4))

        val plan = AutoGlossary.plan(series, his, found, lines("ミナ" to "Mina", "王都" to "the capital"))

        assertEquals(listOf("王都"), plan.add.map { it.source }, "his term was written again as an automatic one")
        assertTrue(plan.add.all { it.auto }, "an added term is not marked automatic")
        assertEquals(listOf(AutoGlossary.Suggestion(11, "Mina")), plan.suggest)
    }

    /** Nothing to propose when the renderings already agree, and nothing to add for a term he has. */
    @Test
    fun hisTermWithTheSameRenderingIsLeftAlone() {
        val plan = AutoGlossary.plan(
            series, listOf(entry(11, "ミナ", "Mina")), listOf(AutoGlossary.Term("ミナ", "Mina", 6)), lines("ミナ" to "Mina"),
        )

        assertTrue(plan.isEmpty, "a term he already has the same way was written or proposed again")
    }

    /** A build twice over the same chapters writes nothing new, and still says it holds the term it read again. */
    @Test
    fun theSameTermWithTheSameRenderingIsNotAddedTwice() {
        val already = listOf(entry(21, "王都", "the capital", auto = true))
        val found = listOf(AutoGlossary.Term("王都", "the capital", 5), AutoGlossary.Term("王都", "the capital", 5))

        val plan = AutoGlossary.plan(series, already, found, lines("王都" to "the capital"))

        assertTrue(plan.add.isEmpty(), "the same automatic term was written again")
        // Kept, not written again: the write deletes the app's rows the build no longer finds, and this one it found.
        assertEquals(listOf("王都"), plan.keep)
    }

    /** A term the build no longer finds is marked, not deleted: it keeps its row, its pronoun and its count. */
    @Test
    fun aTermTheBuildNoLongerFindsIsMarkedRatherThanDeleted() {
        val already = listOf(entry(21, "王都", "the capital", auto = true), entry(22, "ギルド", "the guild", auto = true))

        val plan = AutoGlossary.plan(
            series, already, listOf(AutoGlossary.Term("王都", "the capital", 5)), lines("王都" to "the capital"),
        )

        assertEquals(listOf("王都"), plan.keep)
        assertTrue(plan.add.isEmpty())
        assertEquals(listOf(22L), plan.uncertain, "the term the build did not find was not marked")
    }

    /** A term found again comes back into the prompt: the mark it carried is cleared. */
    @Test
    fun aTermFoundAgainIsNoLongerUncertain() {
        val marked = listOf(GlossaryEntry(id = 21, seriesKey = series, source = "王都", target = "the capital", auto = true, uncertain = true))

        val plan = AutoGlossary.plan(
            series, marked, listOf(AutoGlossary.Term("王都", "the capital", 5)), lines("王都" to "the capital"),
        )

        assertFalse(plan.add.single().uncertain, "a term the build found stayed out of the prompt")
    }

    /**
     * The app's own row follows the series: a rendering that keeps coming back is written, not left as it was.
     *
     * Not on the first build that reads it - one chapter's phrasing is not the series' word - so the row keeps what it
     * has until [AutoGlossary.TARGET_CORROBORATION] builds have read the other rendering.
     */
    @Test
    fun theAppsOwnTermFollowsANewRendering() {
        var rows = listOf(entry(21, "王都", "the capital", auto = true))
        val found = listOf(AutoGlossary.Term("王都", "the royal capital", 5))
        val said = lines("王都" to "the royal capital")

        // The first build on the row is the baseline: it records the chapter it read and counts nothing.
        rows = AutoGlossary.plan(
            series, rows, found, said, fresh = true, chapterOf = List(said.size) { "c0" },
        ).add
        assertEquals(listOf("the capital"), rows.map { it.target }, "the baseline build replaced the rendering")

        repeat(AutoGlossary.TARGET_CORROBORATION - 1) { build ->
            val plan = AutoGlossary.plan(
                series, rows, found, said, fresh = true, chapterOf = List(said.size) { "c" + (build + 1) },
            )
            rows = plan.add
            assertEquals(
                listOf("the capital"),
                rows.map { it.target },
                "the row followed a rendering before the builds stood behind it",
            )
        }

        val plan = AutoGlossary.plan(
            series, rows, found, said, fresh = true, chapterOf = List(said.size) { "c4" },
        )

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
            lines("mina" to "Meena"),
        )

        assertTrue(plan.add.isEmpty(), "a term longer than an entry may hold was written")
        assertEquals(1, plan.suggest.size, "the same name in another case was not read as his term")
    }

    /**
     * A rendering that changed does not hand the row a gender one build answered.
     *
     * The pronoun rules are about the character, not about the spelling of the name: a build that says the row is now
     * "Meena" and that she is a woman is one build, and one build does not overrule two. It is written as a dissent
     * instead, and the pronoun moves only when a second build over a chapter nobody read before agrees. The rendering it
     * read waits for [AutoGlossary.TARGET_CORROBORATION] builds, so the row keeps "Mina" while the pronoun moves.
     */
    @Test
    fun aNewRenderingDoesNotHandTheRowAGenderFromOneBuild() {
        val already = listOf(
            GlossaryEntry(
                id = 21, seriesKey = series, source = "ミナ", target = "Mina", pronoun = Pronoun.HE, auto = true,
                seenChapters = listOf("6"),
            ),
        )

        // A chapter finished since the last build: the only kind of build that may count a dissent at all.
        val plan = AutoGlossary.plan(
            series, already, listOf(AutoGlossary.Term("ミナ", "Meena", 5)), lines("ミナ" to "Meena"),
            fresh = true, genders = mapOf("ミナ" to Pronoun.SHE), chapterOf = List(3) { "7" },
        )

        val row = plan.add.single()
        assertEquals("Mina", row.target, "one build's rendering replaced the row's")
        assertEquals(1, row.targetDissent, "the rendering the build read was not counted")
        assertEquals(Pronoun.HE, row.pronoun, "one build handed the row its gender")
        assertEquals(1, row.pronounDissent, "the dissent was not counted")
        assertEquals(Pronoun.SHE, row.pronounDissentValue)

        // The second build, over a chapter the first did not read, agrees: the pronoun moves and the count is cleared.
        val second = AutoGlossary.plan(
            series, listOf(row.copy(id = 21)), listOf(AutoGlossary.Term("ミナ", "Meena", 5)), lines("ミナ" to "Meena"),
            fresh = true, genders = mapOf("ミナ" to Pronoun.SHE), chapterOf = List(3) { "8" },
        )

        val moved = second.add.single()
        assertEquals(Pronoun.SHE, moved.pronoun, "two builds agreeing did not move the pronoun")
        assertEquals(0, moved.pronounDissent, "a count was left chasing the pronoun it never agreed to")
        // The rendering is the other count: two builds of four, so the row still carries its own.
        assertEquals("Mina", moved.target, "two builds' rendering replaced the row's")
        assertEquals(2, moved.targetDissent)
    }

    /** An empty or malformed reply marks nothing: it is not a series that stopped saying every name it ever said. */
    @Test
    fun anEmptyReplyMarksNoTermUncertain() {
        val already = listOf(entry(21, "王都", "the capital", auto = true), entry(22, "ギルド", "the guild", auto = true))

        val plan = AutoGlossary.plan(series, already, emptyList(), lines())

        assertTrue(plan.uncertain.isEmpty(), "an empty reply marked the rows: ${plan.uncertain}")
        assertTrue(plan.add.isEmpty())
    }

    /** A term the reply named is not marked uncertain for not being written: the ceiling is not the series' word. */
    @Test
    fun aTermTheCeilingLeftOutIsNotMarkedUncertain() {
        val many = (1..AutoGlossary.MAX_TERMS).map { AutoGlossary.Term("王都$it", "capital$it", 5) }
        val named = many + AutoGlossary.Term("ギルド", "the guild", 4)
        val pairs = many.flatMap { t -> List(AutoGlossary.MIN_COUNT) { t.source to t.target } } +
            List(AutoGlossary.MIN_COUNT) { "ギルド" to "the guild" }

        val plan = AutoGlossary.plan(series, listOf(entry(21, "ギルド", "the guild", auto = true)), named, pairs)

        assertEquals(AutoGlossary.MAX_TERMS, plan.add.size, "the ceiling did not stop the build")
        assertTrue(
            plan.uncertain.isEmpty(),
            "a term the reply named was marked uncertain for not being written: ${plan.uncertain}",
        )
    }

    /** One build may not empty the prompt: what it marks is bounded, and the builds after it mark the rest. */
    @Test
    fun oneBuildMarksAtMostHalfOfTheRows() {
        val already = (1..6).map { entry(it.toLong(), "王都$it", "capital$it", auto = true) }

        val plan = AutoGlossary.plan(
            series, already, listOf(AutoGlossary.Term("王都1", "capital1", 5)), lines("王都1" to "capital1"),
        )

        assertEquals(listOf(2L, 3L, 4L), plan.uncertain, "a build marked more than half of the rows")
    }

    /** A term said three times in one line was counted as one line and dropped: it is three times said. */
    @Test
    fun aTermSaidThreeTimesInOneLineIsCounted() {
        val pairs = listOf("ミナ ミナ ミナ" to "Mina Mina Mina")

        assertEquals(3, AutoGlossary.countIn("ミナ", "Mina", pairs), "occurrences in one line were counted once")
        val plan = AutoGlossary.plan(series, emptyList(), listOf(AutoGlossary.Term("ミナ", "Mina", 1)), pairs)
        assertEquals(1, plan.add.size, "a term the line says three times was not taken")
    }

    /**
     * The opening lines stay in the request when it has to give something up.
     *
     * They are the chapter that introduced the cast, and they are the oldest, so a request that dropped the oldest
     * first dropped exactly the lines the pin was for: the newest lines then answered about a cast they never met.
     */
    @Test
    fun theOpeningLinesStayInTheRequestThatHasToGiveSomethingUp() {
        val opening = (1..AutoGlossary.MAX_OPENING_LINES).map {
            "opening-%03d ".format(it) + "가".repeat(80) to "افتتاح-$it " + "ا".repeat(80)
        }
        val newest = (1..400).map { "newest-%03d ".format(it) + "가".repeat(80) to "أحدث-$it " + "ا".repeat(80) }

        val payload = AutoGlossary.payload(opening + newest)

        assertTrue(payload.contains("opening-001"), "the opening chapter was dropped from the request")
        assertTrue(payload.contains("newest-400"), "the newest line was dropped from the request")
        assertFalse(payload.contains("newest-001"), "a middle line was kept while the request overflowed")
    }

    /** The gender request reads the lines in the order the series wrote them, opening first. */
    @Test
    fun theGenderRequestReadsTheLinesInTheOrderTheSeriesWroteThem() {
        val sources = (1..20).map { "line-%02d".format(it) }

        val payload = AutoGlossary.genderPayload(listOf("ミナ"), sources)

        assertTrue(
            payload.indexOf("line-01") < payload.indexOf("line-20"),
            "the lines reached the model newest first",
        )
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

    /**
     * A build needs one translated chapter, and the automatic run asks before it spends a call.
     *
     * The number is the glossary's own, not the builder's: the two used to disagree, and a build after the first chapter
     * was spent on a reply the plan could only answer with nothing.
     */
    @Test fun oneChapterIsEnoughForABuild() {
        assertEquals(1, AutoGlossary.MIN_CHAPTERS)
        assertFalse(AutoGlossary.enoughChapters(0))
        assertTrue(AutoGlossary.enoughChapters(1), "one chapter can produce a row")
        assertTrue(AutoGlossary.enoughChapters(9))
    }


    /**
     * A row's translation is not replaced by the first build that reads another one: it takes four.
     *
     * Marwan's call. The app wrote the rendering the row has, and one build reading a different one is a chapter's
     * phrasing rather than the series changing its word - so the row keeps what it has, counts the other one, and
     * changes on the fourth build that reads it.
     */
    @Test fun aNewRenderingTakesFourBuildsBeforeItReplacesTheStoredOne() {
        var row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("0"),
        )
        val pairs = List(3) { "ミナ が来た" to "ثم مينه" }
        val found = listOf(AutoGlossary.Term("ミナ", "مينه", 3))

        // Three builds read the other rendering: the row keeps the one the app wrote, and counts towards the change.
        for (build in 1..3) {
            val written = AutoGlossary.plan(
                series, listOf(row), found, pairs, tgt = Lang.AR, fresh = true, chapterOf = List(pairs.size) { build.toString() },
            ).add.single()
            assertEquals("مينة", written.target, "the row was replaced on build " + build)
            assertEquals(build, written.targetDissent)
            row = written
        }
        // The fourth: it is the series' word now, and the count starts again.
        val changed = AutoGlossary.plan(
            series, listOf(row), found, pairs, tgt = Lang.AR, fresh = true, chapterOf = List(pairs.size) { "4" },
        ).add.single()

        assertEquals("مينه", changed.target, "four builds that read it did not replace the stored rendering")
        assertEquals(0, changed.targetDissent)
        assertNull(changed.targetDissentValue)
    }

    /**
     * A rebuild with no chapter behind it leaves the count where it was, rather than clearing it.
     *
     * Three builds with a chapter behind them, then one with none, then the fourth: the rebuild read the same lines the
     * last one did, so it is no evidence either way - it neither counts towards the replacement nor wipes what the three
     * real builds had counted.
     */
    @Test fun aRebuildBetweenRealBuildsDoesNotClearTheCount() {
        var row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("x"),
        )
        val pairs = List(3) { "ミナ が来た" to "ثم مينه" }
        val found = listOf(AutoGlossary.Term("ミナ", "مينه", 3))

        repeat(3) { build ->
            row = AutoGlossary.plan(
                series, listOf(row), found, pairs, tgt = Lang.AR, fresh = true, chapterOf = List(pairs.size) { build.toString() },
            ).add.single()
            assertEquals("مينة", row.target)
        }
        assertEquals(3, row.targetDissent)

        val rebuild = AutoGlossary.plan(series, listOf(row), found, pairs, tgt = Lang.AR)
        assertTrue(rebuild.add.isEmpty(), "a rebuild with no chapter wrote the row")
        assertEquals(listOf("ミナ"), rebuild.keep)

        val changed = AutoGlossary.plan(
            series, listOf(row), found, pairs, tgt = Lang.AR, fresh = true, chapterOf = List(pairs.size) { "3" },
        ).add.single()

        assertEquals("مينه", changed.target, "the fourth build with a chapter behind it did not replace the rendering")
    }

    /**
     * A rebuild with no chapter behind it counts nothing, however many times it runs.
     *
     * A build over the same chapters reads the same lines and answers the same way, so four manual rebuilds are one
     * reading repeated. Only a chapter finished since the last build is evidence, and the count it fills is what may
     * replace the row.
     */
    @Test fun aRebuildWithoutANewChapterDoesNotCountTowardsTheRendering() {
        var row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("x"),
        )
        val pairs = List(3) { "ミナ が来た" to "ثم مينه" }
        val found = listOf(AutoGlossary.Term("ミナ", "مينه", 3))

        repeat(AutoGlossary.TARGET_CORROBORATION * 2) {
            val plan = AutoGlossary.plan(series, listOf(row), found, pairs, tgt = Lang.AR)
            assertTrue(plan.add.isEmpty(), "a build with no new chapter wrote a rendering: " + plan.add.map { it.target })
            assertEquals(listOf("ミナ"), plan.keep)
        }

        // A chapter finished: the count starts there, and four of those builds are what it takes.
        repeat(AutoGlossary.TARGET_CORROBORATION - 1) { build ->
            row = AutoGlossary.plan(
                series, listOf(row), found, pairs, tgt = Lang.AR, fresh = true, chapterOf = List(pairs.size) { build.toString() },
            ).add.single()
            assertEquals("مينة", row.target, "the row followed the rendering before four builds read it")
        }
        val changed = AutoGlossary.plan(
            series, listOf(row), found, pairs, tgt = Lang.AR, fresh = true, chapterOf = List(pairs.size) { "3" },
        ).add.single()

        assertEquals("مينه", changed.target, "four builds with a chapter behind them did not replace the stored rendering")
    }

    /** The lines of one build: the term in [termChapters], and one line of another term for each of [otherChapters]. */
    private fun buildLines(termChapters: List<Long>, otherChapters: List<Long> = emptyList()): List<Pair<String, String>> =
        termChapters.map { "ミナ が来た" to "ثم مينه" } + otherChapters.map { "ギルド が来た" to "ثم الغرفة" }

    private fun buildChapters(termChapters: List<Long>, otherChapters: List<Long> = emptyList()): List<String> =
        (termChapters + otherChapters).map { it.toString() }

    private val mina = listOf(AutoGlossary.Term("ミナ", "مينه", 3))

    /**
     * A build that reads the term in chapters the row was already counted in moves nothing.
     *
     * The pairs a build reads are the newest lines of the series, so a chapter stays in that window while it is the
     * newest thing there: four builds over it are one chapter's phrasing read four times, and four chapters that
     * finished without saying the term have said nothing about it.
     */
    @Test fun fourChaptersWithoutTheTermMoveNothing() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 2, targetDissentValue = "مينه", seenChapters = listOf("1", "2"),
        )
        val pairs = buildLines(termChapters = listOf(1L, 1L, 2L), otherChapters = listOf(3L, 4L, 5L, 6L))
        val chapterOf = buildChapters(termChapters = listOf(1L, 1L, 2L), otherChapters = listOf(3L, 4L, 5L, 6L))

        repeat(AutoGlossary.TARGET_CORROBORATION) {
            val plan = AutoGlossary.plan(series, listOf(row), mina, pairs, fresh = true, chapterOf = chapterOf)
            assertTrue(plan.add.isEmpty(), "chapters already counted moved the count: " + plan.add.map { it.targetDissent })
        }
    }

    /**
     * The gap Muse found: the two old chapters still in the window say the term, four chapters finished since do not.
     *
     * The series' own answer has not changed - the same old lines are read again - so the count stands where it was: it
     * is neither raised by the new chapters nor cleared by them.
     */
    @Test fun newChaptersThatDoNotSayTheTermLeaveTheCountStanding() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 2, targetDissentValue = "مينه", seenChapters = listOf("1", "2"),
        )
        val pairs = buildLines(termChapters = listOf(1L, 1L, 2L), otherChapters = listOf(3L, 4L, 5L, 6L))
        val chapterOf = buildChapters(termChapters = listOf(1L, 1L, 2L), otherChapters = listOf(3L, 4L, 5L, 6L))

        val plan = AutoGlossary.plan(series, listOf(row), mina, pairs, fresh = true, chapterOf = chapterOf)

        assertTrue(plan.add.isEmpty(), "the count moved on a build that read nothing new about the term")
    }

    /** Four chapters that really say it: one count each, and the fourth replaces the stored rendering. */
    @Test fun fourChaptersSayingItReplaceTheStoredRendering() {
        var row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("1"),
        )

        for (chapter in 2L..4L) {
            val plan = AutoGlossary.plan(
                series, listOf(row), mina, buildLines(listOf(chapter, chapter, chapter)),
                fresh = true, chapterOf = buildChapters(listOf(chapter, chapter, chapter)),
            )
            row = plan.add.single()
            assertEquals((chapter - 1).toInt(), row.targetDissent, "the count after chapter " + chapter)
            assertEquals("مينة", row.target)
        }

        val last = AutoGlossary.plan(
            series, listOf(row), mina, buildLines(listOf(5L, 5L, 5L)),
            fresh = true, chapterOf = buildChapters(listOf(5L, 5L, 5L)),
        ).add.single()

        assertEquals("مينه", last.target, "four chapters saying it did not replace the stored rendering")
        assertEquals(0, last.targetDissent)
    }

    /**
     * A chapter that counted towards one rendering is not spent for the next one.
     *
     * The list belongs to the rendering being counted, not to the row. Held on the row, a second rendering read in the
     * chapters the first one counted in would find nothing unseen and stand still for ever.
     */
    @Test fun chaptersCountedTowardsOneRenderingAreNotSpentForTheNext() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 2, targetDissentValue = "مينه", seenChapters = listOf("12", "13"),
        )
        val other = listOf(AutoGlossary.Term("ミナ", "ميناء", 3))
        val pairs = List(3) { "ミナ が来た" to "ثم ميناء" }
        val chapterOf = listOf("12", "12", "13")

        val changed = AutoGlossary.plan(series, listOf(row), other, pairs, fresh = true, chapterOf = chapterOf).add.single()

        assertEquals(2, changed.targetDissent, "the two chapters of the new rendering did not start its own count")
        assertEquals("ميناء", changed.targetDissentValue)
        assertEquals(listOf("12", "13"), changed.seenChapters, "the new rendering did not record the chapters it was read in")
    }

    /**
     * Two renderings, two chapters each, never add up to four: a chapter gives itself to the rendering it says most, so
     * each count is its own - and the stored rendering coming back takes the count away with it.
     */
    @Test fun twoRenderingsTwoChaptersEachNeverAddUpToFour() {
        var row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("13"),
        )

        fun build(rendering: String, chapters: List<String>) = AutoGlossary.plan(
            series, listOf(row), listOf(AutoGlossary.Term("ミナ", rendering, 3)),
            List(chapters.size) { "ミナ が来た" to "ثم " + rendering }, fresh = true, chapterOf = chapters,
        )

        // Four chapters in one build, two saying each rendering, and the build answers the first one: only its own two
        // chapters back it, so the other two are not evidence for it.
        row = AutoGlossary.plan(
            series, listOf(row), listOf(AutoGlossary.Term("ミナ", "مينه", 3)),
            listOf(
                "ミナ が来た" to "ثم مينه",
                "ミナ が来た" to "ثم مينه",
                "ミナ が来た" to "ثم مينه",
                "ミナ が来た" to "ثم ميناء",
                "ミナ が来た" to "ثم ميناء",
            ),
            fresh = true, chapterOf = listOf("14", "14", "15", "16", "17"),
        ).add.single()
        assertEquals(2, row.targetDissent, "two renderings' chapters added up to four")
        assertEquals(listOf("14", "15"), row.seenChapters)

        // The other rendering in its own chapters: it starts its own count, and the first one's chapters are not spent
        // on it.
        row = build("ميناء", listOf("16", "16", "17")).add.single()
        assertEquals(2, row.targetDissent, "the second rendering counted the first one's chapters")
        assertEquals(listOf("16", "17"), row.seenChapters)

        // The stored rendering comes back: nothing is counting, and the chapters go with the candidate.
        row = build("مينة", listOf("18", "18", "19")).add.single()
        assertEquals(0, row.targetDissent)
        assertTrue(row.seenChapters.isEmpty(), "the chapters outlived the rendering they were counted for")
        assertEquals("مينة", row.target)
    }

    /** The same chapter read by four builds is one chapter, so it counts once. */
    @Test fun theSameChapterCountsOnceHoweverManyBuildsReadIt() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("4"),
        )
        val pairs = buildLines(listOf(5L, 5L, 5L))
        val chapterOf = buildChapters(listOf(5L, 5L, 5L))

        val first = AutoGlossary.plan(series, listOf(row), mina, pairs, fresh = true, chapterOf = chapterOf).add.single()
        assertEquals(1, first.targetDissent)
        assertEquals(listOf("5"), first.seenChapters)

        repeat(3) {
            val again = AutoGlossary.plan(series, listOf(first), mina, pairs, fresh = true, chapterOf = chapterOf)
            assertTrue(again.add.isEmpty(), "a chapter already counted was counted again")
        }
    }

    /** Re-translating a chapter does not count a second time, and a new one still does. */
    @Test fun aChapterCountedOnceIsNotCountedAgainWhenItIsTranslatedAgain() {
        var row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("1"),
        )

        row = AutoGlossary.plan(
            series, listOf(row), mina, buildLines(listOf(5L, 5L, 5L)), fresh = true, chapterOf = buildChapters(listOf(5L, 5L, 5L)),
        ).add.single()
        assertEquals(1, row.targetDissent)

        row = AutoGlossary.plan(
            series, listOf(row), mina, buildLines(listOf(5L, 5L, 6L)), fresh = true, chapterOf = buildChapters(listOf(5L, 5L, 6L)),
        ).add.single()
        assertEquals(2, row.targetDissent, "a new chapter did not count")

        val again = AutoGlossary.plan(
            series, listOf(row), mina, buildLines(listOf(6L, 6L, 6L)), fresh = true, chapterOf = buildChapters(listOf(6L, 6L, 6L)),
        )
        assertTrue(again.add.isEmpty(), "a chapter already counted was counted again")
    }

    /**
     * A row written before the chapters were recorded starts empty, and its first build records rather than counts.
     *
     * The upgrade is not a reading: counting the first build after it would make a new install's first look at an old
     * row evidence the series never gave.
     */
    @Test fun aRowFromBeforeTheUpgradeRecordsItsChaptersWithoutCountingThem() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            seenChapters = listOf(AutoGlossary.NEVER_RECORDED),
        )
        val pairs = buildLines(listOf(3L, 4L, 4L))
        val chapterOf = buildChapters(listOf(3L, 4L, 4L))

        val recorded = AutoGlossary.plan(series, listOf(row), mina, pairs, fresh = true, chapterOf = chapterOf).add.single()

        assertEquals("مينة", recorded.target, "the first build after the upgrade replaced the row")
        assertEquals(0, recorded.targetDissent)
        assertEquals(listOf("3", "4"), recorded.seenChapters)
    }

    /**
     * A row he deleted by hand comes back as a new row, with nothing of the one before it.
     *
     * There is no tombstone: the delete leaves nothing behind, so the build that reads the term again writes it as a row
     * it has just made - no count, no chapters, the rendering it read - and the build after that records its chapters as
     * the baseline. Nothing of the old row's count can replace a rendering.
     */
    @Test fun aDeletedRowComesBackAsANewRowWithNoOldCount() {
        val pairs = buildLines(listOf(5L, 5L, 5L))

        // He deleted the row, so the build sees no row at all and writes one.
        val back = AutoGlossary.plan(
            series, emptyList(), mina, pairs, fresh = true, chapterOf = buildChapters(listOf(5L, 5L, 5L)),
        ).add.single()

        assertEquals("مينه", back.target)
        assertEquals(0, back.targetDissent, "the row came back with a count behind it")
        assertNull(back.targetDissentValue)
        assertTrue(back.seenChapters.isEmpty(), "the row came back carrying the chapters of the one he deleted")

        // The build after it reads another rendering: that is the baseline, and it counts nothing.
        val other = listOf(AutoGlossary.Term("ミナ", "ميناء", 3))
        val baseline = AutoGlossary.plan(
            series, listOf(back), other, List(3) { "ミナ が来た" to "ثم ميناء" }, fresh = true,
            chapterOf = List(3) { "6" },
        ).add.single()

        assertEquals("مينه", baseline.target, "the first build on the returned row replaced its rendering")
        assertEquals(0, baseline.targetDissent, "the first build on the returned row counted")
        assertEquals(listOf("6"), baseline.seenChapters)
    }

    /** A build that reads the stored rendering again forgets what was counting towards another one. */
    @Test fun theStoredRenderingAgainForgetsTheCountTowardsAnother() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 2, targetDissentValue = "مينه",
        )
        val pairs = List(3) { "ミナ が来た" to "ثم مينة" }
        val found = listOf(AutoGlossary.Term("ミナ", "مينة", 3))

        val written = AutoGlossary.plan(series, listOf(row), found, pairs, tgt = Lang.AR).add.single()

        assertEquals("مينة", written.target)
        assertEquals(0, written.targetDissent, "a build that read the stored rendering kept counting towards another")
        assertNull(written.targetDissentValue)
    }

    /**
     * A chapter with two renderings in it backs the one it says most.
     *
     * Two renderings in one chapter are one chapter's evidence, not two: read as two, a chapter that mentions a name in
     * two spellings hands the count two chapters' worth of evidence.
     */
    @Test fun aChapterWithTwoRenderingsBacksTheOneItSaysMost() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("4"),
        )
        // One chapter: مينه three times and ميناء once, so مينه takes the chapter.
        val pairs = listOf(
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم ميناء",
        )

        val written = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true, chapterOf = List(pairs.size) { "5" },
        ).add.single()

        assertEquals(1, written.targetDissent, "one chapter was counted twice")
        assertEquals(listOf("5"), written.seenChapters)
    }

    /**
     * An old chapter that still says the stored rendering does not wipe a count the new rendering built.
     *
     * The window holds the newest lines of the series, so a chapter from before the change sits in it for a long time
     * after the series has moved on. One such chapter beside four that say the new rendering is not the series standing
     * behind the old word, and reading it that way kept the row from ever following.
     */
    @Test fun anOldChapterSayingTheStoredRenderingDoesNotWipeTheCount() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 3, targetDissentValue = "مينه", seenChapters = listOf("1", "2", "3"),
        )
        val pairs = listOf(
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينة",
        )

        val written = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true, chapterOf = listOf("4", "5", "6", "7", "8"),
        ).add.single()

        assertEquals("مينه", written.target, "one old chapter in the window kept the stored rendering")
        assertEquals(0, written.targetDissent)
    }

    /**
     * A chapter that carries both renderings gives each its own words, not the term's.
     *
     * The chapter's verdict is which rendering it says more often. Counting the term's occurrences once per rendering
     * made it a count of lines, and a line that said the term four times and the stored rendering once beat two lines
     * that said the other one.
     */
    @Test fun aChapterThatCarriesBothRenderingsCountsEachOnesOwnWords() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("4"),
        )
        val pairs = listOf(
            "ミナ ミナ ミナ ミナ が来た" to "ثم مينة",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
        )

        val written = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true, chapterOf = List(4) { "5" },
        ).add.single()

        assertEquals("مينه", written.targetDissentValue, "the chapter backed the rendering it said less often")
        assertEquals(1, written.targetDissent)
    }

    /** The chapter's own answer does not depend on the order the chapters are read in. */
    @Test fun theChaptersBackedDoNotDependOnTheOrderTheyAreReadIn() {
        val five = listOf("ミナ が来た" to "ثم مينه", "ミナ が来た" to "ثم مينه", "ミナ が来た" to "ثم مينه")
        val six = listOf("ミナ が来た" to "ثم ميناء", "ミナ が来た" to "ثم ميناء")
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("4"),
        )

        fun run(pairs: List<Pair<String, String>>, chapters: List<String>) = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true, chapterOf = chapters,
        ).add.single()

        val forward = run(five + six, listOf("5", "5", "5", "6", "6"))
        val backward = run(six + five, listOf("6", "6", "5", "5", "5"))

        assertEquals(forward.targetDissent, backward.targetDissent)
        assertEquals(forward.seenChapters, backward.seenChapters)
        // Only chapter five backs مينه; six backs ميناء, which is not the count's rendering.
        assertEquals(listOf("5"), forward.seenChapters)
    }

    /**
     * A build that still reads the stored rendering clears the count, even when its own answer is another rendering.
     *
     * The window holds the newest lines, so a series in the middle of a change hands a build both: a chapter that still
     * says what the row has is the series saying the old word has not gone.
     */
    @Test fun aBuildThatStillReadsTheStoredRenderingClearsTheCount() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 2, targetDissentValue = "مينه", seenChapters = listOf("5", "6"),
        )
        // Two chapters still say the stored rendering against one that says the other: most of the chapters that took
        // a side, which is what the rule asks for.
        val pairs = listOf(
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينة",
            "ミナ が来た" to "ثم مينة",
        )

        val written = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true, chapterOf = listOf("5", "5", "5", "6", "7"),
        ).add.single()

        assertEquals(0, written.targetDissent, "a build that still read the stored rendering kept the count")
        assertNull(written.targetDissentValue)
        assertTrue(written.seenChapters.isEmpty(), "the chapters outlived the count they were recorded for")
        assertEquals("مينة", written.target)
    }

    /** Four chapters in one build are four: the count is of chapters, not of builds. */
    @Test fun fourChaptersInOneBuildReplaceTheRenderingAtOnce() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("1"),
        )
        val pairs = listOf(2L, 3L, 4L, 5L).map { "ミナ が来た" to "ثم مينه" }

        val written = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true, chapterOf = listOf("2", "3", "4", "5"),
        ).add.single()

        assertEquals("مينه", written.target, "four chapters in one build did not replace the rendering")
        assertEquals(0, written.targetDissent)
    }

    /**
     * Chapters that never mention the term are not evidence about it, so they do not thin the stored rendering's share.
     *
     * The window holds the newest lines of the series, and a chapter that does not say the term at all says nothing about
     * which rendering the series uses. Counted in the denominator they made a stored rendering that most of the term's
     * own chapters still say look like a minority.
     */
    @Test fun chaptersThatDoNotSayTheTermDoNotThinTheMajority() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 1, targetDissentValue = "مينه", seenChapters = listOf("4"),
        )
        val pairs = listOf(
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينة",
            "ミナ が来た" to "ثم مينة",
        ) + List(4) { "ギルド が来た" to "ثم الغرفة" }

        val written = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true,
            chapterOf = listOf("5", "5", "5", "6", "7", "8", "9", "10", "11"),
        ).add.single()

        assertEquals(0, written.targetDissent, "the chapters that never said the term hid the stored rendering's share")
        assertEquals("مينة", written.target)
    }

    /**
     * The chapters an older candidate was counted in take a side too, so they belong in the majority's denominator.
     *
     * A row can hold a candidate the build is not asking about this time. Its chapters are still chapters that said a
     * rendering of this term, and leaving them out made a stored rendering that two of eight chapters say look like the
     * majority of three.
     */
    @Test fun theChaptersOfAnOlderCandidateArePartOfTheMajorityToo() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 1, targetDissentValue = "ميناء", seenChapters = listOf("4", "5", "6", "7", "8"),
        )
        val pairs = listOf(
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينة",
            "ミナ が来た" to "ثم مينة",
        ) + List(5) { "ミナ が来た" to "ثم ميناء" }

        val written = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true,
            chapterOf = listOf("3", "3", "3", "1", "2", "4", "5", "6", "7", "8"),
        ).add.single()

        assertEquals(1, written.targetDissent, "the older candidate's chapters were left out of the denominator")
        assertEquals(listOf("3"), written.seenChapters)
        assertEquals("مينة", written.target)
    }

    /**
     * A rendering repeated for its own reasons does not outvote the lines that carry it once.
     *
     * One line says the term once and the candidate rendering four times: four occurrences of a common word are not four
     * readings of the term, and the line still counts once against the chapter's other line.
     */
    @Test fun aRenderingRepeatedInALineDoesNotOutvoteTheLines() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true, seenChapters = listOf("4"),
        )
        val pairs = listOf(
            "ミナ が来た" to "ثم مينة",
            "ミナ が来た" to "ثم مينه مينه مينه مينه",
            "ミナ が来た" to "ثم مينه",
            "ミナ が来た" to "ثم مينه",
        )

        val written = AutoGlossary.plan(
            series, listOf(row), mina, pairs, fresh = true, chapterOf = listOf("5", "5", "6", "6"),
        ).add.single()

        assertEquals(listOf("6"), written.seenChapters, "a rendering repeated four times took the chapter it tied in")
        assertEquals(1, written.targetDissent)
    }

    /**
     * A list that could not be read counts nothing, and the build records what it can see instead of leaving the row
     * frozen with the damaged one.
     *
     * Counted as empty it would count the series again; left in place it never becomes readable, and no build after it
     * could ever move the row.
     */
    @Test fun anUnreadableChapterListCountsNothing() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 2, targetDissentValue = "مينه", seenChapters = listOf(AutoGlossary.UNKNOWN),
        )

        val written = AutoGlossary.plan(
            series, listOf(row), mina, buildLines(listOf(5L, 5L, 5L)), fresh = true,
            chapterOf = buildChapters(listOf(5L, 5L, 5L)),
        ).add.single()

        assertEquals(0, written.targetDissent, "a damaged chapter list was counted")
        assertEquals(listOf("5"), written.seenChapters, "the damaged list was left in place and the row is frozen")
        assertEquals("مينة", written.target)
    }

    /** No chapter for a line is no evidence at all: the row neither counts nor changes. */
    @Test fun aBuildWithNoChapterInformationCountsNothing() {
        val row = GlossaryEntry(id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true)

        val plan = AutoGlossary.plan(series, listOf(row), mina, buildLines(listOf(5L, 5L, 5L)), fresh = true)

        assertTrue(plan.add.isEmpty(), "a build with no chapter information counted")
        assertEquals(listOf("ミナ"), plan.keep)
    }

    /** An edit of his is his: the candidate and the chapters counted for it go with it. */
    @Test fun hisOwnEditClearsTheCandidateAndTheChapters() {
        val row = GlossaryEntry(
            id = 21, seriesKey = series, source = "ミナ", target = "مينة", auto = true,
            targetDissent = 3, targetDissentValue = "مينه", seenChapters = listOf("5", "6", "7"), suggestion = "ميناء",
        )

        val his = row.asHisOwn("ميناء")

        assertEquals("ميناء", his.target)
        assertFalse(his.auto)
        assertNull(his.suggestion)
        assertEquals(0, his.targetDissent)
        assertNull(his.targetDissentValue)
        assertTrue(his.seenChapters.isEmpty(), "a chapter stayed counted against a candidate that is gone")
    }
}
