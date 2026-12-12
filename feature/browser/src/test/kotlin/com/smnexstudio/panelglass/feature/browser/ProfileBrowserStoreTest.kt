package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The store that gives the private window a profile of its own, held to the two lists it promises: what an open clears,
 * what a close clears, and the two surfaces it must never touch.
 *
 * The profile itself cannot exist in a JVM test (no WebView, no platform profile store), so the surfaces are recorded
 * lambdas; what is asserted here is the sequence and the reporting, which is where a wipe goes wrong. Whether the
 * platform honours a delete is a device question, and the checklist covers it.
 */
class ProfileBrowserStoreTest {

    /**
     * The surfaces as this store sees them, recording what ran and when.
     *
     * A delete records [WipeSurface.PROFILE] in the same list as the clears, so the order the open promises (the
     * leftover profile first, then the clears) is an assertion and not a comment.
     */
    private class Surfaces {
        val called = mutableListOf<WipeSurface>()

        /** The one clear that throws, to prove a failure is reported and the rest still run. */
        var throwsOn: WipeSurface? = null

        /** Set to make the delete refuse, which is what the platform does for a profile this process already loaded. */
        var deleteThrows: Throwable? = null

        private fun op(surface: WipeSurface): suspend () -> Unit = {
            called += surface
            if (surface == throwsOn) error("$surface refused to clear")
        }

        fun store(cookieFor: (String) -> String? = { "sid=2" }) = ProfileBrowserStore(
            // A JVM test has no WebView to point at a profile, and adopt is a one-line delegation to this lambda.
            attachProfile = { error("there is no WebView in a JVM test") },
            deleteProfile = {
                called += WipeSurface.PROFILE
                deleteThrows?.let { throw it }
            },
            cookies = op(WipeSurface.COOKIES),
            webStorage = op(WipeSurface.WEB_STORAGE),
            cache = op(WipeSurface.CACHE),
            history = op(WipeSurface.HISTORY),
            httpAuth = op(WipeSurface.HTTP_AUTH),
            patches = op(WipeSurface.PATCHES),
            cookieFor = cookieFor,
        )
    }

    /** What a close clears, in the order the window's own WebView allows: cookies first, the translated pages last. */
    private val closedSurfaces = listOf(
        WipeSurface.COOKIES,
        WipeSurface.WEB_STORAGE,
        WipeSurface.CACHE,
        WipeSurface.HISTORY,
        WipeSurface.HTTP_AUTH,
        WipeSurface.PATCHES,
    )

    /**
     * What an open clears, after the leftover profile has been deleted.
     *
     * The cache and the back/forward list are in that list because the open now runs with the window's own WebView in
     * hand: the delete above is refused once this process has loaded the profile, and those two are the surfaces that
     * would otherwise carry the last session into the next window.
     */
    private val openedSurfaces = listOf(
        WipeSurface.PROFILE,
        WipeSurface.COOKIES,
        WipeSurface.WEB_STORAGE,
        WipeSurface.CACHE,
        WipeSurface.HISTORY,
        WipeSurface.PATCHES,
    )

    @Test
    fun theWindowGetsAStoreOfItsOwn() {
        assertTrue(Surfaces().store().isolated)
    }

    @Test
    fun aCloseClearsEverySurfaceThisStoreOwns() = runBlocking<Unit> {
        val s = Surfaces()
        assertEquals(emptySet<WipeSurface>(), s.store().erase())
        assertEquals(closedSurfaces, s.called)
    }

    /**
     * The two surfaces a close must leave alone. The profile is deleted at the open, not here (the platform refuses a
     * delete once this process has loaded the profile, and reading the window's cookies loads it); form data is one
     * database for the whole app, so emptying it from the private window would wipe the user's own saved entries.
     *
     * HTTP auth is not in this list on purpose: it is app-wide too, but there is no per-profile call for it, and a login
     * a private page answered would otherwise be served to the user's own browsing. See
     * [ProfileBrowserStore]'s own note.
     */
    @Test
    fun aCloseNeverDeletesTheProfileAndNeverTouchesTheAppsFormData() = runBlocking<Unit> {
        val s = Surfaces()
        s.store().erase()
        assertFalse(WipeSurface.PROFILE in s.called)
        assertFalse(WipeSurface.FORM_DATA in s.called)
    }

    @Test
    fun anOpenDeletesTheLeftoverProfileBeforeItClearsAnything() = runBlocking<Unit> {
        val s = Surfaces()
        assertEquals(emptySet<WipeSurface>(), s.store().open())
        assertEquals(openedSurfaces, s.called)
    }

    /**
     * A refusal at the open is the normal case for a second window in the same app run, so it is not a surface that
     * failed: the clears behind it are what protect that session, and the caller must not keep its marker over it.
     */
    @Test
    fun anOpenThatCannotDeleteTheProfileStillClearsTheWindowAndSaysNothingFailed() = runBlocking<Unit> {
        val s = Surfaces()
        s.deleteThrows = IllegalStateException("profile private-window was loaded in this process")
        assertEquals(emptySet<WipeSurface>(), s.store().open())
        assertEquals(openedSurfaces, s.called)
    }

    /** A start after a kill is the open's work without a window: the orphan profile goes whole. */
    @Test
    fun aStartAfterAKillDeletesTheOrphanProfile() = runBlocking<Unit> {
        val s = Surfaces()
        assertEquals(emptySet<WipeSurface>(), s.store().recover())
        assertEquals(openedSurfaces, s.called)
    }

    /**
     * A surface that needs the window's own view, on a close that already let go of it, is neither cleared nor a
     * failure: it is reported as what it is. A surface that reported success for a no-op is how a wipe that never
     * happened looks exactly like one that did, and the marker must not be kept for a surface nothing can ever reach.
     */
    @Test
    fun aSurfaceWithNoWindowToReachItIsReportedAsNothingToClearAndNotAsAFailure() = runBlocking<Unit> {
        val store = ProfileBrowserStore(
            attachProfile = { error("there is no WebView in a JVM test") },
            deleteProfile = { },
            cookies = { },
            webStorage = { },
            cache = { throw NothingToClear() },
            history = { },
            httpAuth = { },
            patches = { },
            cookieFor = { null },
        )
        assertEquals("a surface that was never reached was reported as one that refused", emptySet<WipeSurface>(), store.erase())
        assertEquals(setOf(WipeSurface.CACHE), store.nothingToClear)
    }

    @Test
    fun aSurfaceThatThrowsIsReportedAndTheRestStillRun() = runBlocking<Unit> {
        val s = Surfaces()
        s.throwsOn = WipeSurface.CACHE
        assertEquals(setOf(WipeSurface.CACHE), s.store().erase())
        assertEquals(closedSurfaces, s.called)
    }

    @Test
    fun cookiesComeFromTheProfilesOwnJar() {
        assertEquals("sid=2", Surfaces().store().cookiesFor("https://example.com/chapter/1"))
        assertNull(Surfaces().store(cookieFor = { error("this window has no profile") }).cookiesFor("https://example.com"))
    }

    /**
     * The invariant the seam is held to: a surface cannot be added to the enum without a store that clears it. Both
     * stores are walked here, because no single one owns the whole list: form data and the cache are the shared store's,
     * the profile is the profile store's.
     */
    @Test
    fun everySurfaceTheEnumNamesIsClearedByOneOfTheTwoStores() = runBlocking<Unit> {
        val seen = mutableSetOf<WipeSurface>()
        SharedBrowserStore(
            cookies = { seen += WipeSurface.COOKIES },
            webStorage = { seen += WipeSurface.WEB_STORAGE },
            cache = { seen += WipeSurface.CACHE },
            history = { seen += WipeSurface.HISTORY },
            formData = { seen += WipeSurface.FORM_DATA },
            httpAuth = { seen += WipeSurface.HTTP_AUTH },
            patches = { seen += WipeSurface.PATCHES },
            cookieFor = { null },
        ).erase()
        val profile = Surfaces()
        profile.store().erase()
        profile.store().open()
        seen += profile.called
        assertEquals(WipeSurface.entries.toSet(), seen)
    }
}
