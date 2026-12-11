package com.smnexstudio.panelglass.core.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.model.HistoryEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The history is written by the app itself, so nothing outside asks it to stop growing: it has to keep its own bound.
 * Two thousand visits, and none older than a month, applied on the way in rather than by a sweep somebody has to run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryLimitTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var history: HistoryRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        // The read's month is measured against this test's own clock, so a visit written at `now` is as old as the
        // timestamps say rather than as old as the wall clock makes it.
        history = HistoryRepository(db).apply { now = { this@HistoryLimitTest.now } }
    }

    @After fun tearDown() = db.close()

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_700_000_000_000L

    @Test fun aVisitOlderThanAMonthGoesWhenTheNextOneIsRecorded() = runBlocking<Unit> {
        db.history().put(HistoryEntry("https://old", "Old", "old", now - 31 * day))
        assertEquals(1, db.history().count())

        db.history().put(HistoryEntry("https://new", "New", "new", now))

        assertEquals(listOf("https://new"), history.recent.first().map { it.url })
    }

    /** The bound is a month, not a week: a visit from a fortnight ago is still the user's history. */
    @Test fun aFortnightOldVisitIsKept() = runBlocking<Unit> {
        db.history().put(HistoryEntry("https://recent", "Recent", "recent", now - 29 * day))
        db.history().put(HistoryEntry("https://new", "New", "new", now))
        assertEquals(2, db.history().count())
    }

    /**
     * A phone left alone for more than a month still holds the visits from before it: the write that would have swept
     * them never ran. The read must not serve them, and the number Settings shows must not count them.
     */
    @Test fun aVisitThatExpiredWhileThePhoneWasIdleIsNotServed() = runBlocking<Unit> {
        db.history().insert(HistoryEntry("https://stale", "Stale", "stale", now - 31 * day))

        assertTrue("nothing inside the month", history.recent.first().isEmpty())
        assertEquals("the count follows the same month", 0, history.count())
        assertEquals("the row is still on disk until a write sweeps it", 1, db.history().count())
    }

    @Test fun onlyTheTwoThousandMostRecentVisitsAreKept() = runBlocking<Unit> {
        assertEquals("the limit is the decision, not the constant", 2000, HISTORY_LIMIT)
        repeat(2005) { i -> db.history().insert(HistoryEntry("https://s$i", "S$i", "s$i", now - i)) }

        db.history().trim()

        assertEquals(2000, db.history().count())
        val kept = history.recent.first().map { it.url }
        assertTrue("the newest stays", kept.contains("https://s0"))
        assertFalse("the five oldest went", kept.contains("https://s2004"))
    }

}
