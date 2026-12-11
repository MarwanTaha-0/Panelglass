package com.smnexstudio.panelglass.feature.studio.translate

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.feature.studio.R
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Starting the run service: a refusal is tried once more and, if it holds, the user is told. A batch used to go on with
 * no notification and no wake lock when Android turned the service away, so the system could stop it mid-chapter and
 * nobody was told. Robolectric (JUnit 4 via vintage).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioRunStarterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The app asks for this before it starts a run (ChapterScreen); a refused start has to be able to say so. */
    @Before fun grantNotifications() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    /**
     * A context whose foreground-service start is refused [refusals] times, the way Android refuses one asked for by an
     * app in the background.
     */
    private class RefusingContext(base: Context, private val refusals: Int) : ContextWrapper(base) {
        var attempts = 0
        override fun startForegroundService(service: Intent?): ComponentName? {
            attempts++
            if (attempts <= refusals) throw IllegalStateException("startForegroundService() not allowed from the background")
            return super.startForegroundService(service)
        }
    }

    private fun posted() = shadowOf(context.getSystemService(NotificationManager::class.java))

    /** The refusal is not dropped on the floor: the run goes on, and the user is told what that costs him. */
    @Test fun aRefusedStartIsTriedOnceMoreAndThenTheUserIsTold() {
        val refusing = RefusingContext(context, refusals = Int.MAX_VALUE)
        StudioRunStarter(refusing).started(7)
        assertEquals("tried twice before giving up", 2, refusing.attempts)
        val notifications = posted().allNotifications
        assertEquals("the refusal is said out loud", 1, notifications.size)
        val notice: Notification = notifications.first()
        assertEquals(
            context.getString(R.string.studio_run_refused_title),
            notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString(),
        )
        assertEquals(
            context.getString(R.string.studio_run_refused_text),
            notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
    }

    /** A start that fails once and lands the second time is the case the second try exists for: no complaint. */
    @Test fun aStartThatLandsTheSecondTimeSaysNothing() {
        val refusing = RefusingContext(context, refusals = 1)
        StudioRunStarter(refusing).started(7)
        assertEquals(2, refusing.attempts)
        assertEquals("nothing to report", 0, posted().allNotifications.size)
    }

    @Test fun aStartThatWorksIsOneAttemptAndNoNotification() {
        val fine = RefusingContext(context, refusals = 0)
        StudioRunStarter(fine).started(7)
        assertEquals(1, fine.attempts)
        assertEquals(0, posted().allNotifications.size)
    }
}
