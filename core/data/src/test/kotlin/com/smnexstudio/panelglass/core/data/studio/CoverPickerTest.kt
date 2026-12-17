package com.smnexstudio.panelglass.core.data.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The grid's rule about repeats: the same picture is one tile, and the sharper copy of it is the one that stays. */
class CoverPickerTest {

    private fun cover(id: String, url: String = "https://example.invalid/$id.jpg", service: CoverService = CoverService.ANILIST) =
        OnlineCover(listOf("Series $id"), 2020, service, id, url)

    /** A print whose set bits sit in slot [slot]'s 12-bit window: two different slots are 24 bits apart. */
    private fun picture(slot: Int, w: Int = 0, h: Int = 0) =
        CoverHash.Print(0xFFFL shl (12 * slot), aspect = 0.7f, mean = 100, width = w, height = h)

    @Test fun aCoverIsTakenOnce() {
        val picker = CoverPicker()
        assertEquals(CoverPicker.Verdict.TAKEN, picker.offer(cover("1"), picture(0)).verdict)
        assertEquals(1, picker.size)
    }

    @Test fun theSamePictureFromTwoCataloguesIsOneTile() {
        val picker = CoverPicker()
        assertEquals(CoverPicker.Verdict.TAKEN, picker.offer(cover("1"), picture(0)).verdict)
        // The same artwork served by another catalogue: a different entry, a different address, the same picture.
        assertEquals(
            "the same picture from a second catalogue was accepted as a second tile",
            CoverPicker.Verdict.REFUSED,
            picker.offer(cover("2", "https://other.invalid/2.jpg", CoverService.KITSU), picture(0)).verdict,
        )
        assertEquals(1, picker.size)
    }

    @Test fun theSameSeriesWithAnotherPictureIsASecondTile() {
        val picker = CoverPicker()
        assertEquals(CoverPicker.Verdict.TAKEN, picker.offer(cover("1"), picture(0)).verdict)
        assertEquals(
            "a different picture of the same series was refused",
            CoverPicker.Verdict.TAKEN,
            picker.offer(cover("2", service = CoverService.MANGADEX), picture(1)).verdict,
        )
        assertEquals(2, picker.size)
    }

    /**
     * His rule: when two covers are the same picture, keep the better-quality one rather than whichever arrived first. The
     * second copy takes the first one's place, so the grid holds one tile for the picture and it is the sharper one.
     */
    @Test fun theSharperCopyOfAPictureReplacesTheSmallerOne() {
        val picker = CoverPicker()
        assertEquals(0, picker.offer(cover("small"), picture(0, 230, 326), bytes = 41_000).index)
        val second = picker.offer(cover("sharp", service = CoverService.KITSU), picture(0, 460, 652), bytes = 90_000)
        assertEquals("the sharper copy of the same picture was thrown away", CoverPicker.Verdict.REPLACED, second.verdict)
        assertEquals("it did not land on the tile it repeats", 0, second.index)
        assertEquals("the grid grew a second tile for one picture", 1, picker.size)
    }

    @Test fun aSmallerCopyDoesNotTakeThePlaceOfASharperOne() {
        val picker = CoverPicker()
        picker.offer(cover("sharp"), picture(0, 460, 652), bytes = 90_000)
        assertEquals(
            CoverPicker.Verdict.REFUSED,
            picker.offer(cover("small", service = CoverService.KITSU), picture(0, 230, 326), bytes = 41_000).verdict,
        )
        assertEquals(1, picker.size)
    }

    @Test fun theSameAreaIsDecidedByTheBytesItArrivedAs() {
        val picker = CoverPicker()
        picker.offer(cover("a"), picture(0, 230, 326), bytes = 41_000)
        assertEquals(
            "with the same area, the copy that arrived as more bytes was not preferred",
            CoverPicker.Verdict.REPLACED,
            picker.offer(cover("b", service = CoverService.KITSU), picture(0, 230, 326), bytes = 88_000).verdict,
        )
    }

    @Test fun theSameAreaAndTheSameBytesKeepTheCopyThatIsAlreadyThere() {
        val picker = CoverPicker()
        assertEquals(0, picker.offer(cover("first"), picture(0, 230, 326), bytes = 41_000).index)
        assertEquals(
            "two copies equal on both counts moved the tile, when the first is meant to keep its place",
            CoverPicker.Verdict.REFUSED,
            picker.offer(cover("second", service = CoverService.KITSU), picture(0, 230, 326), bytes = 41_000).verdict,
        )
        assertEquals(1, picker.size)
    }

    @Test fun aSharperRepeatStillReplacesWhenTheGridIsFull() {
        val picker = CoverPicker()
        repeat(6) { i -> picker.offer(cover("$i"), picture(i, 230, 326), bytes = 41_000) }
        assertTrue("the grid did not report itself full at six", picker.full)
        val sharper = picker.offer(cover("sharper", service = CoverService.KITSU), picture(3, 920, 1304), bytes = 300_000)
        assertEquals("a full grid refused the sharper copy of one of its pictures", CoverPicker.Verdict.REPLACED, sharper.verdict)
        assertEquals(3, sharper.index)
        assertEquals("the grid grew past six", 6, picker.size)
    }

    @Test fun theSameEntryOrAddressCostsNoDownload() {
        val picker = CoverPicker()
        val first = cover("1")
        assertTrue(picker.offer(first, picture(0)).verdict != CoverPicker.Verdict.REFUSED)
        assertTrue("the same entry was not recognised before fetching", picker.alreadyKnown(first))
        assertTrue("the same address was not recognised before fetching", picker.alreadyKnown(cover("9", "https://example.invalid/1.jpg")))
        assertFalse("an unseen cover was called known", picker.alreadyKnown(cover("3")))
    }

    @Test fun aPictureThatCouldNotBeReadLeavesItsPlaceForTheNextOne() {
        val picker = CoverPicker()
        assertEquals(
            "a cover with no picture was accepted, which is a hole in the grid",
            CoverPicker.Verdict.REFUSED,
            picker.offer(cover("1"), null).verdict,
        )
        assertEquals("the next cover did not get the place", CoverPicker.Verdict.TAKEN, picker.offer(cover("2"), picture(0)).verdict)
        assertEquals(1, picker.size)
    }

    @Test fun theGridStopsAtSix() {
        val picker = CoverPicker()
        repeat(6) { i ->
            assertEquals(
                "cover $i was refused before the grid was full",
                CoverPicker.Verdict.TAKEN,
                picker.offer(cover("$i"), picture(i, 230, 326), bytes = 41_000).verdict,
            )
        }
        assertTrue("the grid did not report itself full at six", picker.full)
        assertEquals(
            "a seventh, different cover was accepted",
            CoverPicker.Verdict.REFUSED,
            picker.offer(cover("99"), picture(6, 230, 326), bytes = 41_000).verdict,
        )
        assertEquals(6, picker.size)
    }

    /**
     * Two catalogues number their own entries, so one number is not one cover. Shikimori 46231 and Kitsu anime 46231 are
     * different series (checked live), and the chain asks both: a grid that identified a cover by its number alone would
     * give the second one the first one's picture and hand the wrong cover back on a tap.
     */
    @Test fun oneEntryNumberInTwoCataloguesIsTwoCovers() {
        val picker = CoverPicker()
        val kitsu = cover("46231", "https://kitsu.invalid/46231.jpg", CoverService.KITSU)
        val shikimori = cover("46231", "https://shikimori.invalid/46231.jpg", CoverService.SHIKIMORI)
        assertTrue("the two covers share one key", kitsu.key != shikimori.key)
        assertFalse("the second catalogue's cover was treated as the first's entry", picker.alreadyKnown(kitsu) || picker.alreadyKnown(shikimori))
        assertEquals(CoverPicker.Verdict.TAKEN, picker.offer(kitsu, picture(0)).verdict)
        assertFalse("a cover from the other catalogue was known before it was offered", picker.alreadyKnown(shikimori))
        assertEquals(
            "the second catalogue's cover was refused as a repeat of the first",
            CoverPicker.Verdict.TAKEN,
            picker.offer(shikimori, picture(1)).verdict,
        )
        assertEquals(2, picker.size)
    }
}
