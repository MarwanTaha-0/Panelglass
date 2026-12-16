package com.smnexstudio.panelglass.core.data.studio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Which covers reach the grid: the same picture twice is refused, the same series twice is not, and the grid stops at six.
 *
 * The prints here are written by hand - one 12-bit run of set bits per slot, so any two slots are 24 bits apart - because
 * what this class decides is the rule, not the arithmetic of the hash, which CoverHashTest owns.
 */
class CoverPickerTest {

    private fun cover(id: String, url: String = "https://example.invalid/$id.jpg", service: CoverService = CoverService.ANILIST) =
        OnlineCover(listOf("Series $id"), 2020, service, id, url)

    /** A print whose set bits sit in slot [slot]'s 12-bit window: two different slots are 24 bits apart. */
    private fun picture(slot: Int) = CoverHash.Print(0xFFFL shl (12 * slot), aspect = 0.7f, mean = 100)

    @Test fun aCoverIsTakenOnce() {
        val picker = CoverPicker()
        assertTrue(picker.offer(cover("1"), picture(0)), "the first cover was refused")
        assertEquals(1, picker.size)
    }

    @Test fun theSamePictureFromTwoCataloguesIsOneTile() {
        val picker = CoverPicker()
        assertTrue(picker.offer(cover("1"), picture(0)), "the first cover was refused")
        // The same artwork served by another catalogue: a different entry, a different address, the same picture.
        assertFalse(
            picker.offer(cover("2", "https://other.invalid/2.jpg", CoverService.KITSU), picture(0)),
            "the same picture from a second catalogue was accepted as a second tile",
        )
        assertEquals(1, picker.size)
    }

    @Test fun theSameSeriesWithAnotherPictureIsASecondTile() {
        val picker = CoverPicker()
        assertTrue(picker.offer(cover("1"), picture(0)))
        assertTrue(picker.offer(cover("2", service = CoverService.MANGADEX), picture(1)), "a different picture of the same series was refused")
        assertEquals(2, picker.size)
    }

    @Test fun theSameEntryOrAddressCostsNoDownload() {
        val picker = CoverPicker()
        val first = cover("1")
        assertTrue(picker.offer(first, picture(0)))
        assertTrue(picker.alreadyKnown(first), "the same entry was not recognised before fetching")
        assertTrue(picker.alreadyKnown(cover("9", "https://example.invalid/1.jpg")), "the same address was not recognised before fetching")
        assertFalse(picker.alreadyKnown(cover("3")), "an unseen cover was called known")
    }

    @Test fun aPictureThatCouldNotBeReadLeavesItsPlaceForTheNextOne() {
        val picker = CoverPicker()
        assertFalse(picker.offer(cover("1"), null), "a cover with no picture was accepted, which is a hole in the grid")
        assertTrue(picker.offer(cover("2"), picture(0)), "the next cover did not get the place")
        assertEquals(1, picker.size)
    }

    @Test fun theGridStopsAtSix() {
        val picker = CoverPicker()
        repeat(6) { i -> assertTrue(picker.offer(cover("$i"), picture(i)), "cover $i was refused before the grid was full") }
        assertTrue(picker.full, "the grid did not report itself full at six")
        assertFalse(picker.offer(cover("99"), picture(0)), "a seventh cover was accepted")
        assertEquals(6, picker.size)
    }
}
