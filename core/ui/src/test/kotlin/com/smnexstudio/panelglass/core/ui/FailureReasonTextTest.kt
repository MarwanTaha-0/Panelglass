package com.smnexstudio.panelglass.core.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.PAGE_REQUEST_CAP
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What a failed call says on screen, for the reasons the engine layer gives in English.
 *
 * A reason this file does not know goes to the log and the screen says only that the engine is unavailable, which names
 * nothing the user can act on. A page that spent its request ceiling is the page's own failure and the batch carries on
 * to the next page, so its row has to say what happened to it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FailureReasonTextTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun text(f: EngineFailure) = f.message(context, packNames = { it.joinToString(", ") })

    @Test fun aPageThatSpentItsRequestCeilingSaysSoRatherThanJustUnavailable() {
        val bare = context.getString(R.string.error_unavailable, EngineId.CUSTOM.uiName(context))
        val said = text(EngineFailure.Unavailable(EngineId.CUSTOM, PAGE_REQUEST_CAP))
        assertNotEquals("the row says why, not only that the engine is unavailable", bare, said)
        assertTrue("and the reason is the page's own ceiling:\n$said", said.contains(context.getString(R.string.reason_page_request_cap)))
    }
}
