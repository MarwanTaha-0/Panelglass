package com.smnexstudio.panelglass.feature.browser

import android.app.Application
import android.webkit.WebViewDatabase
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The wipe a close owes, on the surfaces that are only reachable with a Context.
 *
 * Cookies, web storage, the HTTP cache and form data are covered where the window's own WebView is; HTTP auth
 * credentials are not reachable from there at all, and a private page behind a login would keep them for the whole app.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PrivateWipePendingTest {
    private val main = UnconfinedTestDispatcher()
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun closingAParkedSessionForgetsHttpAuthCredentials() {
        val db = WebViewDatabase.getInstance(context)
        db.setHttpAuthUsernamePassword("read.example", "Manga", "marwan", "secret")
        PrivateWipePending.closeParked(context) { }
        assertNull(
            "a private page's login stayed in the WebView's own database",
            db.getHttpAuthUsernamePassword("read.example", "Manga"),
        )
    }

    /**
     * The in-app close, on the store that actually runs it.
     *
     * Closing the window on screen goes through the window's own store (`PrivateBrowserStore.erase`), so that is the path
     * that has to forget a login a private page answered. HTTP auth lives in one app-wide database with no per-window
     * call, which is why the store clears it there rather than leaving it to the close.
     *
     * `Dispatchers.Main` is replaced with an unconfined test dispatcher because the store reaches the cache on the main
     * thread, and Robolectric's paused looper would otherwise wait for a thread the test is blocking.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun theStoreTheCloseRunsForgetsHttpAuthCredentials() = runBlocking<Unit> {
        Dispatchers.setMain(main)
        try {
            val db = WebViewDatabase.getInstance(context)
            db.setHttpAuthUsernamePassword("read.example", "Manga", "marwan", "secret")
            val patches = PatchCache(File(context.cacheDir, "private-patches"))
            val store = SharedBrowserStore.real(context, patches, currentWebView = { null })
            val left = store.erase()
            assertFalse("the store reported a surface it did not clear: $left", WipeSurface.HTTP_AUTH in left)
            assertNull(
                "a private page's login survived the close the app runs",
                db.getHttpAuthUsernamePassword("read.example", "Manga"),
            )
        } finally {
            // A continuation already queued on the test dispatcher has to run before Main is swapped back: otherwise it
            // dispatches into a dispatcher that is being replaced and fails with "Dispatchers.Main is used concurrently with
            // setting it", which is how run 651 failed two tests in the export view-model class. Repeated, with a pause
            // between, because a query still running on its own thread hands its result to Main after the first drain.
            // A mitigation with a stated limit, not a proof.
            repeat(3) {
                main.scheduler.runCurrent()
                main.scheduler.advanceUntilIdle()
                Thread.sleep(20)
            }
            Dispatchers.resetMain()
        }
    }

    /**
     * A profile window's close deletes the profile and stops there, but the login still goes.
     *
     * There is no per-profile HTTP auth store to delete with it, so the app-wide database is the only place the answer
     * can be taken from, and leaving it would hand a private page's login to the user's own browsing.
     */
    @Test
    fun closingAProfileWindowStillForgetsHttpAuthCredentials() {
        var httpAuth = false
        PrivateWipePending.closeParked(
            context,
            isolated = true,
            deleteProfile = { true },
            wipeHttpAuth = { httpAuth = true },
            wipeShared = { error("an isolated close must never run the app-wide wipe") },
        ) { }
        assertTrue("the login a private page answered outlived a profile window", httpAuth)
    }

    /**
     * The window had a profile of its own, so the close deletes that profile and stops there.
     *
     * Every app-wide surface is skipped on this path: `removeAllCookies`, `deleteAllData`, `clearFormData` and the HTTP
     * auth database are one store for the whole app, so running them from a private close throws away the cookies,
     * site storage and saved forms of the user's own browsing. That is the opposite of what the profile exists for.
     */
    @Test
    fun closingAProfileWindowDeletesItsProfileAndLeavesTheAppsOwnDataAlone() {
        var deleted = false
        var wipedAppWide = false
        var patchesCleared = false
        PrivateWipePending.closeParked(
            context,
            isolated = true,
            deleteProfile = {
                deleted = true
                true
            },
            wipeShared = { wipedAppWide = true },
        ) { patchesCleared = true }
        assertTrue("the closed window's own profile was not deleted", deleted)
        assertTrue("the closed window's patch store was not emptied", patchesCleared)
        assertFalse(
            "closing a private window wiped the app-wide stores the user's own browsing lives in",
            wipedAppWide,
        )
        assertFalse("the marker outlived a close that finished", PrivateWipePending.isPending(context))
    }

    /**
     * A profile delete the platform refused is not a finished close.
     *
     * The refusal is the normal outcome once this process has loaded the profile, and it means the profile still holds
     * what the last session put there. Clearing the marker over it would tell the next start that nothing is owed, and
     * the next private window would open on the previous session's cookies.
     */
    @Test
    fun aRefusedProfileDeleteLeavesTheMarkerForTheNextStart() {
        PrivateWipePending.closeParked(
            context,
            isolated = true,
            deleteProfile = { false },
            wipeShared = { error("an isolated close must never run the app-wide wipe") },
        ) { }
        assertTrue(
            "the marker was cleared although the window's profile was still on disk",
            PrivateWipePending.isPending(context),
        )
    }

    @Test
    fun theMarkerIsGoneOnceTheWipeFinished() {
        PrivateWipePending.closeParked(context) { }
        assertFalse(PrivateWipePending.isPending(context))
    }

    /**
     * The marker carries the kind of store the window opened with, and the start uses it.
     *
     * This is the run that used to lose a session: the window shared the app's jar, the app was killed with it open, and
     * by the next start Android System WebView had been updated and offered profiles. Asking the device then answered
     * "profile", the app-wide clears were skipped, and the dead window's cookies stayed in the jar the user browses with.
     */
    @Test
    fun aSessionOpenedOnTheSharedJarIsWipedAppWideEvenIfTheDeviceHasProfilesNow() {
        PrivateWipePending.mark(context, isolated = false)
        var wipedAppWide = false
        var deleted = false
        PrivateWipePending.settle(
            context,
            isolated = true,
            deleteProfile = { deleted = true; true },
            wipeShared = { wipedAppWide = true },
        ) { }
        assertTrue("the shared session's cookies were left in the app's own jar", wipedAppWide)
        assertFalse("a profile the dead window never had was deleted", deleted)
        assertFalse("the marker outlived the wipe it was written for", PrivateWipePending.isPending(context))
    }

    /**
     * The same rule in the other direction: a profile window's recovery never wipes the jar the user's browsing lives in,
     * whatever the device answers at this start.
     */
    @Test
    fun aSessionOpenedOnAProfileIsNotWipedAppWideAfterTheDeviceLosesProfiles() {
        PrivateWipePending.mark(context, isolated = true)
        var deleted = false
        PrivateWipePending.settle(
            context,
            isolated = false,
            deleteProfile = { deleted = true; true },
            wipeShared = { error("a profile session's recovery must not wipe the app's own jar") },
        ) { }
        assertTrue("the orphan profile was not deleted", deleted)
        assertFalse(PrivateWipePending.isPending(context))
    }

    /**
     * A marker left by a build that did not record the kind still says a wipe is owed, so the caller's answer stands
     * rather than the marker being ignored.
     */
    @Test
    fun aMarkerFromBeforeTheKindWasRecordedFallsBackToTheDevicesAnswer() {
        File(context.filesDir, PrivateWipePending.MARKER).writeText("")
        var wipedAppWide = false
        PrivateWipePending.settle(context, isolated = false, wipeShared = { wipedAppWide = true }) { }
        assertTrue("an unreadable marker skipped the wipe it stands for", wipedAppWide)
        assertFalse(PrivateWipePending.isPending(context))
    }

    /**
     * A close re-marks before it wipes and only knows what the device says now, so the kind a session already recorded
     * has to survive that second mark: overwriting it is how the wrong store gets wiped.
     */
    @Test
    fun aSecondMarkDoesNotOverwriteTheKindTheSessionRecorded() {
        PrivateWipePending.mark(context, isolated = true)
        PrivateWipePending.mark(context, isolated = false)
        assertTrue(
            "the close rewrote the kind the session opened with",
            PrivateWipePending.kind(context) == true,
        )
    }
}
