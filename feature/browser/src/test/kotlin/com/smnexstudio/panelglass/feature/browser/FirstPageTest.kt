package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.Site
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The reader's first page: what it is judged by is read and set before the page is asked for.
 *
 * This is the order that broke quietly. A load issued first is not a slower start, it is a wrong one: the client decides
 * what to hide as the page starts, so the first page ran on the defaults whatever the site's own answer was.
 */
class FirstPageTest {

    @Test fun thePageIsAskedForOnlyAfterItsSwitchesAreSet() = runTest {
        val order = ArrayList<String>()
        readThenLoad(
            read = { order += "read"; FirstPage(Settings(), null) },
            apply = { page -> order += "apply ${page.hideBoxes}" },
            load = { order += "load" },
        )
        assertEquals(listOf("read", "apply true", "load"), order)
    }

    @Test fun aSiteThatStoppedTheHidingIsTheAnswerThePageStartsWith() = runTest {
        var loaded: Boolean? = null
        readThenLoad(
            read = { FirstPage(Settings(hideAdBoxesDefault = true), site(hideAdBoxes = false)) },
            apply = { page -> loaded = page.hideBoxes },
            load = { },
        )
        assertFalse(loaded!!, "the site's own answer wins over the default")
    }

    @Test fun aSiteWithNoAnswerOfItsOwnFollowsTheDefault() {
        assertFalse(FirstPage(Settings(hideAdBoxesDefault = false), site(hideAdBoxes = null)).hideBoxes)
        assertTrue(FirstPage(Settings(hideAdBoxesDefault = true), site(hideAdBoxes = null)).hideBoxes)
    }

    @Test fun theAdBlockSwitchIsReadTheSameWay() {
        assertFalse(FirstPage(Settings(adBlockDefault = true), site(adBlockEnabled = false)).adBlock)
        assertTrue(FirstPage(Settings(adBlockDefault = false), site(adBlockEnabled = true)).adBlock)
        assertTrue(FirstPage(Settings(adBlockDefault = true), null).adBlock, "no site: the default stands")
    }

    @Test fun aSettingsReadThatFailsStillAsksForThePage() = runTest {
        var loaded = false
        val failure = runCatching {
            readThenLoad(
                read = { throw IllegalStateException("settings unreadable") },
                apply = { },
                load = { loaded = true },
            )
        }
        assertTrue(loaded, "a page nobody could judge is still better than no page")
        assertTrue(failure.exceptionOrNull() is IllegalStateException, "and the failure is not swallowed")
    }

    @Test fun theValueReadIsWhatTheCallerCarriesOnWith() = runTest {
        val page = FirstPage(Settings(), site(hideAdBoxes = true))
        val read = readThenLoad(read = { page }, apply = { }, load = { })
        assertEquals(page, read)
    }

    private fun site(hideAdBoxes: Boolean? = null, adBlockEnabled: Boolean = true) =
        Site(name = "Reader", url = "https://read.example/", adBlockEnabled = adBlockEnabled, hideAdBoxes = hideAdBoxes)
}
