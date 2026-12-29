package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * The dump a private window must not leave behind.
 *
 * The dump exists so a prepare-ahead mismatch can be looked at instead of guessed, and what it writes is a screenshot,
 * the fetched bytes, a URL and the page's own text. In a private window that is exactly the record the window promises
 * not to leave, so the reader closes it for the length of the window - one flag, asked by every write path under one
 * lock - and closes it on the files an ordinary session already wrote, not only on the folder handle. Outside a private
 * window the dump writes as it always did.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CompareDumpPrivateTest {
    private lateinit var base: File

    @Before fun setUp() {
        base = Files.createTempDirectory("compare-dump").toFile()
    }

    @After fun tearDown() {
        // Closed first, so a test that left the flag on still clears the folder it opened before the next one starts.
        CompareDump.setEnabled(false)
        CompareDump.setEnabled(true)
        base.deleteRecursively()
    }

    private val folder: File get() = File(base, "compare")
    private val current: File get() = File(folder, "current")

    @Test fun aClosedDumpWritesNothing() {
        CompareDump.setEnabled(false)

        assertNull("a closed dump opened its folder", CompareDump.open(base))
        assertFalse("a closed dump made its folder", folder.exists())

        CompareDump.numbers("x")
        CompareDump.fetched("not an image".toByteArray(), "url=https://example.test/secret")
        assertFalse("a closed dump wrote its numbers", File(current, "numbers.txt").exists())
        assertFalse("a closed dump wrote what it fetched", File(current, "fetched.bin").exists())
        assertEquals("a closed dump kept the URL of what it fetched", "", CompareDump.lastMeta)
        assertEquals("a closed dump kept the text of what it fetched", "", CompareDump.lastSample)
    }

    @Test fun closingTheDumpClearsWhatAnOrdinarySessionLeft() {
        CompareDump.setEnabled(true)
        CompareDump.open(base)
        CompareDump.fetched("not an image".toByteArray(), "url=https://example.test/secret")
        assertTrue("the fixture wrote nothing to clear", CompareDump.lastMeta.contains("secret"))
        assertTrue("the fixture wrote no folder", File(current, "fetched.bin").exists())

        CompareDump.setEnabled(false)

        assertEquals("the URL of an ordinary session survived the window closing", "", CompareDump.lastMeta)
        assertEquals("the text of an ordinary session survived the window closing", "", CompareDump.lastSample)
        assertNull("the folder handle survived the window closing", CompareDump.target)
        assertFalse("the files an ordinary session wrote survived the window closing", folder.exists())
    }

    /**
     * The close removes the dump's folder and nothing beside it.
     *
     * The folder it removes is found after a plain close too, so it is remembered separately from the handle a write
     * goes through. What is remembered is the dump's own root: removing the parent of whichever handle was still set
     * would reach the app's files directory and take every other file the app keeps.
     */
    @Test fun theCloseRemovesTheDumpAndNothingBesideIt() {
        val sibling = File(base, "kept.txt").apply { writeText("not the dump") }
        CompareDump.setEnabled(true)
        CompareDump.open(base)
        CompareDump.fetched("not an image".toByteArray(), "url=https://example.test/secret")
        CompareDump.close()

        CompareDump.setEnabled(false)

        assertFalse("the dump survived a close that dropped its handle", folder.exists())
        assertTrue("a file beside the dump was removed with it", sibling.exists())
        assertEquals("a file beside the dump was emptied", "not the dump", sibling.readText())
        assertTrue("the folder holding the dump was removed", base.exists())
        // And the path is forgotten with it: a second close has nothing left to walk, so a test that follows cannot
        // have its folder removed by the one before it.
        CompareDump.setEnabled(true)
        val next = File(base, "next").apply { mkdirs() }
        val kept = File(next, "kept.txt").apply { writeText("next test") }
        CompareDump.setEnabled(false)
        assertTrue("a second close removed a folder this dump never opened", kept.exists())
        assertTrue("a second close removed the folder holding a new one", next.exists())
    }

    @Test fun anOpenDumpStillWrites() {
        CompareDump.setEnabled(true)

        assertTrue("an open dump did not open its folder", CompareDump.open(base) != null)
        CompareDump.numbers("numbers")
        assertTrue("an open dump wrote nothing", File(current, "numbers.txt").exists())
    }

    /**
     * A capture queued while the dump was open leaves nothing behind once the window closes.
     *
     * The encode runs on the writer thread, so a screenshot can be queued before the close and written after it. The
     * writer asks the flag again under the same lock the close takes, and the close removes what is already on disk.
     */
    @Test fun aCaptureQueuedBeforeTheCloseLeavesNothingBehind() {
        CompareDump.setEnabled(true)
        CompareDump.open(base)
        CompareDump.capture(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))

        CompareDump.setEnabled(false)
        // The writer thread is asynchronous: this is the moment it would have taken to write.
        Thread.sleep(200)

        assertFalse("a queued capture landed after the window closed", File(current, "capture.png").exists())
        assertFalse("the dump folder outlived the window", folder.exists())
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
        assertNull("a private window's dump opened", CompareDump.open(base))

        // Nothing ordinary attaches after it: it stays closed.
        assertNull("the dump opened without a window to open it", CompareDump.open(base))
        assertNull("the dump kept a folder with no window to write for", CompareDump.target)

        // An ordinary window attaches: the same line, with its own argument, opens it again.
        CompareDump.setEnabled(true)
        assertTrue("an ordinary window's dump stayed closed", CompareDump.open(base) != null)
    }
}
