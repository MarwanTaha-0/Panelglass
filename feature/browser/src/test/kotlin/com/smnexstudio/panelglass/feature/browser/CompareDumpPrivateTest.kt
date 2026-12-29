package com.smnexstudio.panelglass.feature.browser

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

/**
 * The dump a private window must not leave behind.
 *
 * The dump exists so a prepare-ahead mismatch can be looked at instead of guessed, and what it writes is a screenshot,
 * the fetched bytes, a URL and the page's own text. In a private window that is exactly the record the window promises
 * not to leave, so the reader closes it for the length of the window - one flag, asked by every write path, rather than
 * each call site deciding for itself. Outside a private window the dump writes as it always did.
 */
class CompareDumpPrivateTest {
    private val base: File = Files.createTempDirectory("compare-dump").toFile()

    @AfterEach fun tearDown() {
        CompareDump.setEnabled(true)
        base.deleteRecursively()
    }

    private val current: File get() = File(File(base, "compare"), "current")

    @Test fun aClosedDumpWritesNothing() {
        CompareDump.setEnabled(false)

        assertNull(CompareDump.open(base), "a closed dump opened its folder")
        assertFalse(File(base, "compare").exists(), "a closed dump made its folder")

        CompareDump.numbers("x")
        CompareDump.fetched("not an image".toByteArray(), "url=https://example.test/secret")
        assertFalse(File(current, "numbers.txt").exists(), "a closed dump wrote its numbers")
        assertFalse(File(current, "fetched.bin").exists(), "a closed dump wrote what it fetched")
        assertEquals("", CompareDump.lastMeta, "a closed dump kept the URL of what it fetched")
        assertEquals("", CompareDump.lastSample, "a closed dump kept the text of what it fetched")
    }

    @Test fun closingTheDumpClearsWhatAnOrdinarySessionLeft() {
        CompareDump.setEnabled(true)
        CompareDump.open(base)
        CompareDump.fetched("not an image".toByteArray(), "url=https://example.test/secret")
        assertTrue(CompareDump.lastMeta.contains("secret"), "the fixture wrote nothing to clear")

        CompareDump.setEnabled(false)

        assertEquals("", CompareDump.lastMeta, "the URL of an ordinary session survived the window closing")
        assertEquals("", CompareDump.lastSample, "the text of an ordinary session survived the window closing")
        assertNull(CompareDump.target, "the folder handle survived the window closing")
    }

    @Test fun anOpenDumpStillWrites() {
        CompareDump.setEnabled(true)

        assertTrue(CompareDump.open(base) != null, "an open dump did not open its folder")
        CompareDump.numbers("numbers")
        assertTrue(File(current, "numbers.txt").exists(), "an open dump wrote nothing")
    }

    /**
     * The three states the reader puts the dump in, in the order a window passes through them.
     *
     * [ReaderViewModel.attach] runs for every window and calls `setEnabled(!privateWindow)` with its own argument, so a
     * private window closes the dump, a window opened after it opens the dump again, and a dump nothing opened after a
     * private window stays closed.
     */
    @Test fun aPrivateWindowClosesTheDumpAndOnlyAnOrdinaryWindowOpensIt() {
        // A private window attaches.
        CompareDump.setEnabled(false)
        assertNull(CompareDump.open(base), "a private window's dump opened")

        // Nothing ordinary attaches after it: it stays closed.
        assertNull(CompareDump.open(base), "the dump opened without a window to open it")
        assertNull(CompareDump.target, "the dump kept a folder with no window to write for")

        // An ordinary window attaches: the same line, with its own argument, opens it again.
        CompareDump.setEnabled(true)
        assertTrue(CompareDump.open(base) != null, "an ordinary window's dump stayed closed")
    }
}
