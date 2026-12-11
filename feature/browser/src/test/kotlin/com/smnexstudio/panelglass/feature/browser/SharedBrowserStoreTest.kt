package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The store that shares the app's one jar, held to what it promises: every surface the enum names is erased, one that
 * throws is reported instead of swallowed, and a close still leaves as little behind as it can.
 *
 * The order is asserted too, but only as the order the app already shipped, so a surface can be moved deliberately; a
 * surface that is dropped cannot.
 */
class SharedBrowserStoreTest {

    /**
     * The six surfaces as the store sees them, recording what ran.
     *
     * [omit] is how a test plays the edit this file exists to catch: a store that quietly stops erasing one surface.
     */
    private class Surfaces(private val omit: WipeSurface? = null) {
        val called = mutableListOf<WipeSurface>()

        /** The one surface that throws, to prove a failure is reported and the rest still run. */
        var throwsOn: WipeSurface? = null

        private fun op(surface: WipeSurface): suspend () -> Unit = {
            if (surface != omit) called += surface
            if (surface == throwsOn) error("$surface refused to clear")
        }

        fun store(cookieFor: (String) -> String? = { "sid=1" }, patches: Boolean = true) = SharedBrowserStore(
            cookies = op(WipeSurface.COOKIES),
            webStorage = op(WipeSurface.WEB_STORAGE),
            cache = op(WipeSurface.CACHE),
            history = op(WipeSurface.HISTORY),
            formData = op(WipeSurface.FORM_DATA),
            httpAuth = op(WipeSurface.HTTP_AUTH),
            // Null is a store with no patch store to give, which is the one Settings builds.
            patches = if (patches) op(WipeSurface.PATCHES) else null,
            cookieFor = cookieFor,
        )
    }

    /** Everything but the profile, which a store that shares the jar has none of. */
    private val sharedSurfaces: Set<WipeSurface> = WipeSurface.entries.toSet() - WipeSurface.PROFILE

    @Test
    fun aCloseErasesEverySurfaceTheEnumNames() = runBlocking<Unit> {
        val s = Surfaces()
        assertEquals(emptySet<WipeSurface>(), s.store().erase())
        assertEquals(sharedSurfaces, s.called.toSet())
        // Once each, in the order the app shipped: cookies first, the translated pages last.
        assertEquals(WipeSurface.entries - WipeSurface.PROFILE, s.called)
    }

    /** One surface refusing is one surface reported, and the five behind it still clear. */
    @Test
    fun aSurfaceThatThrowsIsReportedAndTheRestStillRun() = runBlocking<Unit> {
        val s = Surfaces()
        s.throwsOn = WipeSurface.COOKIES
        assertEquals(setOf(WipeSurface.COOKIES), s.store().erase())
        assertEquals(sharedSurfaces, s.called.toSet())
    }

    /** More than one can fail at once, and each is named: the caller retries the whole wipe, so it needs the list. */
    @Test
    fun everySurfaceThatFailedIsNamed() = runBlocking<Unit> {
        val store = SharedBrowserStore(
            cookies = { error("the cookie store is unavailable") },
            webStorage = { },
            cache = { },
            history = { },
            formData = { },
            httpAuth = { },
            patches = { error("the patch store is unavailable") },
            cookieFor = { null },
        )
        assertEquals(setOf(WipeSurface.COOKIES, WipeSurface.PATCHES), store.erase())
    }

    /**
     * The check above only guards anything if it notices a surface going missing, so this plays that edit: a store that
     * stops erasing one surface is not equal to the enum, and the assertion above would be red.
     */
    @Test
    fun theCoverageCheckNoticesAForgottenSurface() = runBlocking<Unit> {
        val s = Surfaces(omit = WipeSurface.PATCHES)
        s.store().erase()
        assertNotEquals(sharedSurfaces, s.called.toSet())
    }

    /**
     * A store with no patch store, which is the one Settings › Storage builds: every surface the WebView keeps is
     * cleared, nothing refuses, and the app's translated pages are not touched. Those pages are the patch cache, counted
     * and cleared by their own row, and taking them in a browsing wipe would cost the reader an engine call per page.
     */
    @Test
    fun aStoreWithNoPatchStoreClearsTheRestAndLeavesTheTranslatedPagesAlone() = runBlocking<Unit> {
        val s = Surfaces()
        assertEquals(emptySet<WipeSurface>(), s.store(patches = false).erase())
        assertEquals(sharedSurfaces - WipeSurface.PATCHES, s.called.toSet())
    }

    @Test
    fun aStoreThatSharesTheJarSaysItIsNotIsolated() {
        assertFalse(Surfaces().store().isolated)
    }

    @Test
    fun cookiesComeFromTheJarAndAStoreThatCannotAnswerSendsNone() {
        assertEquals("sid=1", Surfaces().store().cookiesFor("https://example.com/chapter/1"))
        assertNull(Surfaces().store(cookieFor = { error("the cookie store is unavailable") }).cookiesFor("https://example.com"))
    }

    /**
     * The one thing that is new rather than moved: the jar outlives the window, so whatever the app wrote since the last
     * private close is still in it when the next window opens, and the window's first request would carry it.
     */
    @Test
    fun anOpenClearsTheCookiesBeforeTheWindowLoads() = runBlocking<Unit> {
        val s = Surfaces()
        assertEquals(emptySet<WipeSurface>(), s.store().open())
        assertEquals(listOf(WipeSurface.COOKIES), s.called)
    }

    /** Only the cookies: web storage and the cache are the close's, and clearing them at every open would empty the
     * app's own cache for ordinary browsing for no gain. */
    @Test
    fun anOpenClearsNothingElse() = runBlocking<Unit> {
        val s = Surfaces()
        s.store().open()
        assertEquals(setOf(WipeSurface.COOKIES), s.called.toSet())
    }

    @Test
    fun anOpenThatCannotClearTheCookiesSaysSo() = runBlocking<Unit> {
        val s = Surfaces()
        s.throwsOn = WipeSurface.COOKIES
        assertEquals(setOf(WipeSurface.COOKIES), s.store().open())
    }

    /** A start after a kill wipes the same six surfaces a close does: on this store they are the app's own. */
    @Test
    fun aStartAfterAKillErasesEverySurface() = runBlocking<Unit> {
        val s = Surfaces()
        assertEquals(emptySet<WipeSurface>(), s.store().recover())
        assertEquals(WipeSurface.entries - WipeSurface.PROFILE, s.called)
    }
}
