package com.smnexstudio.panelglass.feature.studio.export

import com.smnexstudio.panelglass.core.model.Chapter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Names that are not plain ASCII, on their way to a file system: an Arabic title, spaces, and emoji, at the length cap
 * and past it. The cap is the one place a name is cut, and a cut between the two halves of one character is a name that
 * is not text any more - a provider can refuse to create the file, or store a replacement character, and the name the
 * save writes and the name a later run looks for stop being the same string.
 */
class NameSurvivalTest {

    /** Whether [s] holds half of a character on its own: what cutting a string with `take` between two halves does. */
    private fun hasLoneSurrogate(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isHighSurrogate() -> {
                    if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return true
                    i += 2
                }
                c.isLowSurrogate() -> return true
                else -> i++
            }
        }
        return false
    }

    @Test
    fun anArabicTitleKeepsEveryLetter() {
        val title = "الفصل ١٢ - البداية"
        assertEquals(title, ExportNames.sanitize(title, "Chapter"))
        assertFalse(hasLoneSurrogate(ExportNames.sanitize(title, "Chapter")))
    }

    @Test
    fun aTitleWithSpacesIsOneNameWithSingleSpaces() {
        assertEquals("Chapter 12 - The Beginning", ExportNames.sanitize("  Chapter   12   -   The Beginning  ", "Chapter"))
    }

    @Test
    fun anEmojiTitleIsNotCutInHalfAtTheCap() {
        // 79 plain characters, then an emoji: the 80th character the cap allows is the emoji's first half.
        val title = "a".repeat(ExportNames.MAX_NAME - 1) + "🎉"
        val name = ExportNames.sanitize(title, "Chapter")
        assertFalse(hasLoneSurrogate(name), "a name cut between the two halves of an emoji is not text")
        assertTrue(name.length <= ExportNames.MAX_NAME, "and it is still no longer than the cap")
    }

    @Test
    fun everyLengthOfEmojiTitleStaysWholeText() {
        val prefix = "a".repeat(ExportNames.MAX_NAME - 12)
        for (count in 0..24) {
            val name = ExportNames.sanitize(prefix + "🎉".repeat(count), "Chapter")
            assertFalse(hasLoneSurrogate(name), "a title of $count emoji after the prefix was cut in half: $name")
            assertTrue(name.length <= ExportNames.MAX_NAME, "and $count emoji did not push it past the cap")
        }
    }

    @Test
    fun aCleanExportSuffixDoesNotSplitAnEmojiEither() {
        val chapter = Chapter(mangaId = 1, number = 12f, title = "a".repeat(ExportNames.MAX_NAME - 2) + "🎉🎉")
        val name = ExportNames.chapterFolder(chapter, 1, clean = true)
        assertFalse(hasLoneSurrogate(name), "the clean suffix is cut from a name that ends in emoji")
        assertTrue(name.endsWith(ExportNames.CLEAN_SUFFIX), "and the suffix is still whole")
        assertTrue(name.length <= ExportNames.MAX_NAME)
    }

    @Test
    fun aTitleThatIsOnlyEmojiIsNotBlank() {
        assertEquals("🎉", ExportNames.sanitize("🎉", "Chapter"))
    }

    @Test
    fun cuttingLeavesAWholeCharacterBehind() {
        assertEquals("ab", ExportNames.cut("ab🎉", 3))
        assertEquals("ab🎉", ExportNames.cut("ab🎉", 4))
        assertEquals("ab🎉", ExportNames.cut("ab🎉", 99))
    }
}
