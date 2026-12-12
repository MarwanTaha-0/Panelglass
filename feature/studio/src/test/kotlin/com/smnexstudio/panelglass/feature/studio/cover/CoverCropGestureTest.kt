package com.smnexstudio.panelglass.feature.studio.cover

import android.graphics.Bitmap
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverCropGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aSecondCoverDragStartsFromTheCropLeftByTheFirst() {
        val bitmap = Bitmap.createBitmap(800, 300, Bitmap.Config.ARGB_8888)
        var x by mutableFloatStateOf(0f)
        compose.setContent {
            CropPreview(bitmap, x, 0f, { next, _ -> x = next }, Modifier.size(200.dp, 300.dp).testTag("crop"))
        }
        fun drag() = compose.onNodeWithTag("crop").performTouchInput { swipe(Offset(150f, 150f), Offset(80f, 150f)) }
        drag()
        val first = compose.runOnIdle { x }
        assertTrue("fixture: first swipe moved the horizontal crop without hitting its end", first in 0.05f..0.45f)
        drag()
        val second = compose.runOnIdle { x }
        assertTrue("the second equal swipe must add to the first instead of restarting from the centre", second > first + 0.05f)
    }
}
