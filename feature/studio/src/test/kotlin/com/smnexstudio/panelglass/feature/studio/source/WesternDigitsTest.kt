package com.smnexstudio.panelglass.feature.studio.source

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * Numbers stay Western in Arabic, on the card where Marwan saw them mixed.
 *
 * His card read "تمت مراجعة ٦٩/٠" beside a badge reading "الصفحة 1": the sentence came from a resource, so it was
 * formatted with the language's own digits, and the badge was a literal. Both are Western now, and this pins the two
 * halves of it - that the plain resource still shows the defect in Arabic, so the fix is not credited to something
 * else, and that the numbered form does not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rEG-w411dp-h914dp-xxhdpi")
class WesternDigitsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theReviewedSentenceIsWesternDigitsInArabic() {
        val plain = compose.activity.getString(UiR.string.studio_reviewed, 69, 0)
        assertTrue("the plain resource no longer shows the defect: $plain", plain.any { it in '\u0660'..'\u0669' })

        val western = String.format(Locale.US, compose.activity.getString(UiR.string.studio_reviewed), 69, 0)
        compose.setContent { Text(numberedString(UiR.string.studio_reviewed, 69, 0)) }
        compose.onNodeWithText(western).assertExists()
        compose.onNodeWithText("٦٩").assertDoesNotExist()
        compose.onNodeWithText("٠").assertDoesNotExist()
    }

    @Test
    fun aCountedPageIsWesternDigitsInArabicToo() {
        val western = String.format(
            Locale.US,
            compose.activity.resources.getQuantityString(UiR.plurals.studio_pages, 12),
            12,
        )
        compose.setContent { Text(numberedPlural(UiR.plurals.studio_pages, 12, 12)) }
        compose.onNodeWithText(western).assertExists()
        compose.onNodeWithText("١٢").assertDoesNotExist()
    }
}
