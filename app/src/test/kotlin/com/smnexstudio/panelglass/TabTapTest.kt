package com.smnexstudio.panelglass

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The bar's tap, answered from the stack: the same tab tapped twice does nothing rather than swallowing the tap, a tab
 * whose screen is open under the top is gone back to, and anything else is opened.
 */
class TabTapTest {

    @Test
    fun theTabOnTopIsAlreadyThere() {
        assertEquals(TabTap.AlreadyThere, tabTap(listOf("sites", "history"), "history"))
    }

    /** A screen under the tab counts as the tab: tapping Studio with a chapter open does not open a second Studio. */
    @Test
    fun aScreenUnderTheTabIsThatTab() {
        assertEquals(TabTap.AlreadyThere, tabTap(listOf("sites", "studio/manga/12"), "studio"))
    }

    @Test
    fun aTabUnderTheTopIsGoneBackTo() {
        assertEquals(TabTap.BackTo("sites"), tabTap(listOf("sites", "history"), "sites"))
        assertEquals(TabTap.BackTo("studio/manga/12"), tabTap(listOf("sites", "studio/manga/12", "settings"), "studio"))
    }

    @Test
    fun aTabThatIsNotOpenIsOpened() {
        assertEquals(TabTap.Open, tabTap(listOf("sites"), "history"))
        assertEquals(TabTap.Open, tabTap(emptyList(), "sites"))
    }

    /** The private window's route belongs to no tab, so tapping Sites under it goes back to Sites. */
    @Test
    fun thePrivateWindowIsNotATab() {
        assertEquals(TabTap.BackTo("sites"), tabTap(listOf("sites", "reader?private=true"), "sites"))
    }
}
