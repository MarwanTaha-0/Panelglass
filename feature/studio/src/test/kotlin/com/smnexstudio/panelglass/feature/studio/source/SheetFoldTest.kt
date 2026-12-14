package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.data.studio.OnlineCover
import com.smnexstudio.panelglass.core.data.studio.CoverService
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.feature.studio.cover.CoverOption
import com.smnexstudio.panelglass.feature.studio.cover.CoverScreen
import com.smnexstudio.panelglass.feature.studio.cover.WebState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sheet's fold, measured rather than looked at.
 *
 * A sheet whose content is taller than its cap scrolls, and the edge it scrolls at is its fold. When the fold lands
 * through a row of pictures the caption under it is cut in half, and the row that was meant to show a whole cover reads
 * as a broken screen. These two tests hold the row above the fold on the two sheets that showed it: the gate's cover
 * grid and the cover screen's strip of pictures.
 *
 * The measurement is the row's own bottom against the scroller's, taken from `positionInRoot` and `size`, which a
 * scroller's clip does not shorten. `boundsInRoot` is the one that lies here: it comes back clipped by the very edge
 * being measured, which is how an earlier attempt measured a zero deficit and a passing test on a broken screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class SheetFoldTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /**
     * Real pictures behind every cover this class draws: a made-up URI leaves the decode failing on a worker thread and
     * the failure outlives the test, which turned a later test red once already.
     */
    @org.junit.Before
    fun servePickedCovers() {
        Robolectric.setupContentProvider(FrameCovers::class.java, FrameCovers.AUTHORITY)
        val colors = listOf(0xFFB9C4D6, 0xFFD6C0B9, 0xFFC0D6C2, 0xFFC2BFD6, 0xFFD6D2B9, 0xFFB9CED6)
        colors.forEachIndexed { i, color ->
            FrameCovers.serve(compose.activity, "p${i + 1}.jpg", color.toInt())
            FrameCovers.serve(compose.activity, "cover-${i + 1}.jpg", color.toInt())
        }
    }

    @Test
    fun theGatesCoverCaptionsAreNotCutByTheSheetsFold() {
        // The gate's cover row is the catalogues' now: the page row is gone, so the captions that must not be cut are
        // the catalogue ones.
        val online = (1..6).map {
            OnlineCover(listOf("Catalogue $it"), null, CoverService.ANILIST, "id-$it", "https://cdn.example/$it.jpg")
        }
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Tokens.Bg)) {
                    GateSheetBody(
                        questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                        covers = emptyList(),
                        online = online,
                        // The search has answered, or the screen still says it is looking and draws no pictures at all.
                        onlineAsked = true,
                        chosenCover = CoverPick.FromCatalogue(online[2]),
                    )
                }
            }
        }
        assertCaptionSitsAboveTheFold("Catalogue 1")
    }

    @Test
    fun theCoverScreensFirstPicturesRowIsNotCutByItsFold() {
        val picture = Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888)
            .apply { eraseColor(0xFFB9C4D6.toInt()) }
        val pictures = (1..3).map { i -> CoverOption("picture:$i", "Picture $i") { picture } }
        val pages = (1..3).map { i -> CoverOption("page:$i", "Page $i") { picture } }
        // The catalogues too, because the row that was cut sat under two rows above it: a fixture short enough to fit
        // would pass on the broken screen, and a test that passes on the broken screen proves nothing.
        val web = (1..3).map { i -> CoverOption("web:$i", "Catalogue $i") { picture } }
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Tokens.Bg)) {
                    CoverScreen(
                        web = web,
                        webState = WebState.Ready,
                        pages = pages,
                        pictures = pictures,
                        current = null,
                        onPick = { _, _, _ -> },
                        onStopSearch = {},
                        onRetrySearch = {},
                        onDismiss = {},
                        footer = { Text("Start") },
                    )
                }
            }
        }
        assertCaptionSitsAboveTheFold("Picture 1")
    }

    /**
     * One caption, its bottom, and the edge the sheet scrolls at.
     *
     * A sheet has one scroller, so there is nothing to name: if this ever finds two, the measurement would be of the
     * wrong edge and the test says so instead of passing on it.
     */
    private fun assertCaptionSitsAboveTheFold(caption: String) {
        val scrollers = compose.onAllNodes(hasScrollAction(), useUnmergedTree = true)
        assertEquals("a sheet has one scroller, so the fold has one edge", 1, scrollers.fetchSemanticsNodes().size)
        val fold = scrollers[0].fetchSemanticsNode()
        val node = compose.onNodeWithText(caption, useUnmergedTree = true).fetchSemanticsNode()
        val captionBottom = node.positionInRoot.y + node.size.height
        val foldBottom = fold.positionInRoot.y + fold.size.height
        assertTrue(
            "\"$caption\" ends at ${captionBottom}px, past the fold at ${foldBottom}px",
            captionBottom <= foldBottom,
        )
    }
}
