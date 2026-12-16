package com.smnexstudio.panelglass.feature.studio.source

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.text.font.FontWeight
import com.smnexstudio.panelglass.feature.studio.ConfirmDialogBody
import com.smnexstudio.panelglass.feature.studio.LocalizedFrame
import com.smnexstudio.panelglass.core.ui.NavTab
import com.smnexstudio.panelglass.core.ui.PillNavBar
import com.smnexstudio.panelglass.core.ui.headingFont
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.onRoot
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.data.studio.CoverService
import com.smnexstudio.panelglass.core.data.studio.WebPicture
import com.smnexstudio.panelglass.core.data.studio.OnlineCover
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.PageFailure
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.SaveFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.ReadState
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.ocr.raster.Raster
import com.smnexstudio.panelglass.core.ocr.raster.RasterPixelSource
import com.smnexstudio.panelglass.core.render.PatchEncoder
import com.smnexstudio.panelglass.core.render.RegionRenderer
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.core.render.TextEraser
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.themeBackground
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws the pre-flight gate's questions and writes them as PNGs under `build/screenshots`, so the sheet can be looked at
 * without a phone: the pictures are what the review of a screen rests on, and this box cannot build the module to take
 * them itself. A capture that the graphics stack refuses prints why and leaves no file; the workflow that uploads these
 * fails when there is nothing to upload, which is where that should be noticed, not here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class GateScreenshotTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /**
     * Real pictures behind every picked cover this class draws.
     *
     * The cover grid decodes what a URI serves. A made-up URI leaves the decode failing on a worker thread, so the
     * pictures are empty and the failure outlives the test - it turned a later test red. These are served instead.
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

    private val questions = listOf(
        BatchPreflight.Question.ChapterExists(7f, "Ch 007 - The Gate"),
        BatchPreflight.Question.NumberUsedTwice(12f, listOf("Ch 012", "Ch 012 - Extra")),
        BatchPreflight.Question.ChapterWithoutNumber("Bonus Story"),
        BatchPreflight.Question.CoverNotOurs("Solo Leveling"),
    )

    @Test
    fun theGatesQuestionsAreDrawn() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                // Wrap content, so the picture shows the height the sheet itself would take rather than a body
                // stretched down a whole screen.
                Box(Modifier.fillMaxWidth().background(Color(0xFFF2F1EC))) {
                    GateSheetBody(questions = questions, answers = answersFor(questions))
                }
            }
        }
        capture("gate-questions")
    }

    @Test
    fun aSingleQuestionIsDrawn() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(questions = listOf(BatchPreflight.Question.ChapterTooLong("Ch 003 - Long One", 512)))
                }
            }
        }
        capture("gate-one-question")
    }

    @Test
    fun theCoverChoiceIsDrawnWithItsSixPictures() {
        val covers = (1..6).map { CoverCandidate(Uri.parse("content://mihon/cover-$it.jpg"), "Chapter $it") }
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(
                        questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                        covers = covers,
                        chosenCover = CoverPick.FromFolder(covers[2].uri),
                    )
                }
            }
        }
        capture("gate-cover")
    }

    /**
     * The same grid in Arabic: the captions under the tiles are the thing the fold cuts, and where a caption sits is the
     * one part of this that a different language can move.
     */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theCoverGridIsDrawnInArabicToo() {
        val covers = (1..6).map { CoverCandidate(Uri.parse("content://mihon/cover-$it.jpg"), "Chapter $it") }
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(
                        questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                        covers = covers,
                        chosenCover = CoverPick.FromFolder(covers[2].uri),
                    )
                }
            }
        }
        capture("gate-cover-ar")
    }

    /** The same question with nothing ringed, which is the state the sheet opens in and a different button. */
    /** The screen when no catalogue answered: the subtitle stays true, and the line under it says what happened. */
    @Test
    fun theCoverScreenSaysWhenTheSearchFoundNothing() {
        val folder = (1..6).map {
            CoverCandidate(Uri.parse("content://mihon/p$it.jpg"), "Chapter $it", page = 1, chapter = "00$it")
        }
        captureAboveTheBar("cover-empty-search") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                online = emptyList(),
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
                chosenCover = null,
            )
        }
    }

    /**
     * The scroll stops on a row edge, and the shadow that says there is more sits in the gap under the last whole row,
     * where it cannot dim a picture.
     *
     * The sheet is opened 190px down, which is inside the first row: a swipe cannot be used here because the test
     * harness does not move this sheet's scroll, and a capture that shows an untouched screen proves nothing.
     */
    @Test
    fun theCoverScreenSettlesOnARowEdgeAndTheShadowFallsInTheGap() {
        val folder = (1..6).map {
            CoverCandidate(Uri.parse("content://mihon/p$it.jpg"), "Chapter $it", page = 1, chapter = "00$it")
        }
        val catalogue = (1..3).map {
            OnlineCover(listOf("Catalogue $it"), 2020, CoverService.ANILIST, "$it", "https://s4.anilist.co/$it.jpg")
        }
        val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }
        captureAboveTheBar("cover-snap-light") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                initialScroll = 190,
                covers = folder,
                online = catalogue,
                onlineThumbs = catalogue.associate { it.catalogueId to thumb },
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
                chosenCover = CoverPick.FromCatalogue(catalogue[0]),
            )
        }
    }

    /**
     * The same stop on the dark card. A cut that only reads on a white sheet is not a cut: the card at night is the
     * ground most of these sheets are read on, and the edge has to be visible there without being a line.
     */
    @Test
    fun theShadowEdgeReadsOnTheDarkCardToo() {
        val folder = (1..6).map {
            CoverCandidate(Uri.parse("content://mihon/p$it.jpg"), "Chapter $it", page = 1, chapter = "00$it")
        }
        val catalogue = (1..3).map {
            OnlineCover(listOf("Catalogue $it"), 2020, CoverService.ANILIST, "$it", "https://s4.anilist.co/$it.jpg")
        }
        val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }
        captureAboveTheBar("cover-snap-dark", theme = AppTheme.DEFAULT_DARK) {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                initialScroll = 190,
                covers = folder,
                online = catalogue,
                onlineThumbs = catalogue.associate { it.catalogueId to thumb },
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
                chosenCover = CoverPick.FromCatalogue(catalogue[0]),
            )
        }
    }

    /**
     * At the start there is nothing above to signal.
     *
     * The mirror of the end case: a sheet opened at its first row must have a clean top edge, or the reader is told there
     * is something above a row that is fully in view.
     */
    @Test
    fun theStartOfTheListHasNoEdgeAboveIt() {
        val folder = (1..6).map {
            CoverCandidate(Uri.parse("content://mihon/p$it.jpg"), "Chapter $it", page = 1, chapter = "00$it")
        }
        val catalogue = (1..3).map {
            OnlineCover(listOf("Catalogue $it"), 2020, CoverService.ANILIST, "$it", "https://s4.anilist.co/$it.jpg")
        }
        val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }
        captureAboveTheBar("cover-snap-start") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                online = catalogue,
                onlineThumbs = catalogue.associate { it.catalogueId to thumb },
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
                chosenCover = CoverPick.FromCatalogue(catalogue[0]),
            )
        }
    }

    /**
     * The end of the list asks for nothing more.
     *
     * A shadow that says "there is more" when the reader is already at the last row is a lie, and the one place a sheet
     * must look finished is at its end. The capture is opened past the maximum so the sheet lands there, and the same
     * picture is the proof that no edge is drawn.
     */
    @Test
    fun theEndOfTheListAsksForNothingMore() {
        val folder = (1..6).map {
            CoverCandidate(Uri.parse("content://mihon/p$it.jpg"), "Chapter $it", page = 1, chapter = "00$it")
        }
        val catalogue = (1..3).map {
            OnlineCover(listOf("Catalogue $it"), 2020, CoverService.ANILIST, "$it", "https://s4.anilist.co/$it.jpg")
        }
        val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }
        captureAboveTheBar("cover-snap-end") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                initialScroll = 5000,
                covers = folder,
                online = catalogue,
                onlineThumbs = catalogue.associate { it.catalogueId to thumb },
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
                chosenCover = CoverPick.FromCatalogue(catalogue[0]),
            )
        }
    }

    /**
     * An offline phone is not an empty catalogue. The two states are drawn with different sentences, and this pins the
     * one that matters: a request that never got an answer must not read as "nothing found under that name".
     */
    @Test
    fun aTransportFailureIsNotDrawnAsAnEmptySearch() {
        val folder = (1..3).map {
            CoverCandidate(Uri.parse("content://mihon/p$it.jpg"), "Chapter $it", page = 1, chapter = "00$it")
        }
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(
                        questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                        covers = folder,
                        online = emptyList(),
                        onlineAsked = true,
                        onlineReached = false,
                        onlineQuery = "Solo Leveling",
                    )
                }
            }
        }
        // The sentence is the cover screen's now: the gate's cover step is that screen, and it says a dead catalogue in
        // its own words rather than borrowing the old grid's line about the folder's pages.
        val unreachable = compose.activity.getString(UiR.string.studio_cover_web_failed)
        val empty = compose.activity.getString(UiR.string.studio_cover_none_found, "Solo Leveling")
        compose.onNodeWithText(unreachable).assertExists()
        compose.onNodeWithText(empty).assertDoesNotExist()
    }

    /**
     * The cover grid as the screen shows it: six pictures, all from the catalogues, in two rows of three, and no page
     * row at all.
     *
     * Six and not three, because six is what he asked for and what the chain fills. A fixture of three photographed a
     * screen that would have passed with the old cut to three still in it, so the picture proved nothing about the six.
     */
    @Test
    fun theCoverGridShowsSixCataloguePicturesAndNoPageRow() {
        val folder = (1..3).map {
            CoverCandidate(Uri.parse("content://mihon/cover-$it.jpg"), "Chapter $it", page = 1, chapter = "00$it")
        }
        val catalogue = listOf(
            OnlineCover(listOf("Solo Leveling", "Na Honjaman Level Up"), 2018, CoverService.ANILIST, "1", "https://s4.anilist.co/1.jpg"),
            OnlineCover(listOf("Only I Level Up"), 2014, CoverService.ANILIST, "2", "https://s4.anilist.co/2.jpg"),
            OnlineCover(listOf("Solo Leveling: Ragnarok"), 2023, CoverService.KITSU, "3", "https://media.kitsu.app/3.jpg"),
            OnlineCover(listOf("Solo Leveling: Ragnarok"), 2023, CoverService.MANGADEX, "4", "https://uploads.mangadex.org/4.jpg"),
            OnlineCover(listOf("Solo Leveling (Novel)"), 2016, CoverService.ANILIST, "5", "https://s4.anilist.co/5.jpg"),
            OnlineCover(listOf("Na Honjaman Level Up"), 2018, CoverService.KITSU, "6", "https://media.kitsu.app/6.jpg"),
        )
        val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }
        captureAboveTheBar("gate-cover-online") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                online = catalogue,
                onlineThumbs = catalogue.associate { it.catalogueId to thumb },
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
                chosenCover = CoverPick.FromCatalogue(catalogue[0]),
            )
        }
    }

    /**
     * The anime badge, on the tile it belongs to.
     *
     * He asked for an anime catalogue beside the manga ones because its picture is sometimes the one he wants, and the two
     * are different pictures of one series - so the tile has to say which it is. The second capture has that poster
     * chosen, which is the case a unit test cannot judge: the tick and the badge share the top of one small picture.
     */
    @Test
    fun anAnimePosterIsMarkedOnItsTile() {
        badgeCapture("gate-cover-anime-badge", chosen = false)
    }

    @Test
    fun theChosenAnimePosterShowsItsTickAndItsBadge() {
        badgeCapture("gate-cover-anime-badge-chosen", chosen = true)
    }

    /** The same, in the language and the direction he reads, where both corners swap sides. */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theChosenAnimePosterIsMarkedInArabic() {
        badgeCapture("gate-cover-anime-badge-ar", chosen = true)
    }

    private fun badgeCapture(name: String, chosen: Boolean) {
        val folder = (1..3).map {
            CoverCandidate(Uri.parse("content://mihon/cover-$it.jpg"), "Chapter $it", page = 1, chapter = "00$it")
        }
        val mixed = listOf(
            OnlineCover(listOf("Solo Leveling", "Na Honjaman Level Up"), 2018, CoverService.ANILIST, "1", "https://s4.anilist.co/1.jpg"),
            OnlineCover(listOf("Solo Leveling"), 2024, CoverService.ANILIST, "7", "https://s4.anilist.co/7.jpg", anime = true),
            OnlineCover(listOf("Only I Level Up"), 2014, CoverService.KITSU, "2", "https://media.kitsu.app/2.jpg"),
        )
        val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }
        captureAboveTheBar(name) {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                online = mixed,
                onlineThumbs = mixed.associate { it.catalogueId to thumb },
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
                chosenCover = if (chosen) CoverPick.FromCatalogue(mixed[1]) else null,
            )
        }
    }

    @Test
    fun theCoverQuestionWithNothingPickedIsDrawn() {
        val covers = (1..6).map { CoverCandidate(Uri.parse("content://mihon/cover-$it.jpg"), "Chapter $it") }
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(
                        questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                        covers = covers,
                        chosenCover = null,
                    )
                }
            }
        }
        capture("gate-cover-none")
    }

    /** Where the batch writes when the series already has a folder: the one that is there, or a new one beside it. */
    /**
     * The sheet the way the screen draws it: the app's own bar at the foot, the sheet sitting above it, and the sheet
     * only as tall as what it has to say.
     */
    private fun captureAboveTheBar(
        name: String,
        theme: AppTheme = AppTheme.DEFAULT,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val tabs = listOf(
            NavTab("sites", "Sites", Icons.AutoMirrored.Filled.ViewList),
            NavTab("history", "History", Icons.Filled.History),
            NavTab("studio", "Studio", Icons.Filled.AutoStories),
            NavTab("settings", "Settings", Icons.Filled.Settings),
        )
        compose.setContent {
            PanelglassTheme(theme) {
                Column(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    // The system's own status bar is not part of a Robolectric window, so it is drawn here: without it
                    // a capture reads as a full screen with no phone around it.
                    Row(
                        Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("9:41", fontSize = 11.sp, color = Tokens.Ink, fontWeight = FontWeight.W700)
                        Spacer(Modifier.weight(1f))
                        Text("\u25CF \u25CF \u25CF", fontSize = 8.sp, color = Tokens.InkSoft)
                    }
                    // The app behind the sheet: what the Studio list looks like, dimmed by the sheet's own scrim, so the
                    // capture answers "where does this sit" without a second picture.
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
                            Text(stringResource(UiR.string.nav_studio), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 22.sp, color = Tokens.Ink)
                            listOf("Solo Leveling", "The Beginning After The End").forEach { title ->
                                Text(
                                    title, fontFamily = headingFont(), fontWeight = FontWeight.W700, fontSize = 14.sp,
                                    color = Tokens.Ink, modifier = Modifier.padding(top = 14.dp),
                                )
                                Text("32 chapters", fontSize = 11.sp, color = Tokens.InkSoft)
                            }
                        }
                        StudioSheet(onDismiss = {}) { content() }
                    }
                    PillNavBar(tabs = tabs, selected = "studio", onSelect = {})
                }
            }
        }
        capture(name)
    }

    /** One question: the sheet is as tall as the question, and no taller. */
    @Test
    fun aShortSheetHugsItsContentAboveTheBar() {
        captureAboveTheBar("sheet-short") {
            GateSheetBody(questions = listOf(BatchPreflight.Question.ChapterTooLong("Ch 003 - Long One", 512)))
        }
    }

    /** More questions than three quarters of the space holds: the sheet stops at the cap and the list scrolls inside it. */
    @Test
    fun aLongSheetStopsAtTheCapAndScrollsAboveTheBar() {
        captureAboveTheBar("sheet-capped") {
            GateSheetBody(
                questions = (1..20).map {
                    BatchPreflight.Question.ChapterExists(it.toFloat(), "Ch 0$it - A Chapter With A Long Name")
                },
            )
        }
    }

    /**
     * The batch sheet's font rows: one per text type, each showing the font it will letter with, in that font's face.
     *
     * The catalogue is loaded first, because a name drawn from a missing catalogue would read "Font removed" and the
     * picture would be a lie about the screen.
     */
    @Test
    fun theBatchSheetAsksForTheFontOfEachTextType() {
        StudioFonts.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    BatchSheetBody(
                        name = "Solo Leveling",
                        numbers = listOf(1f, 2f, 3f, 4f, 5f),
                        rangeOn = false, from = 0, to = 4, count = 5, pages = 100,
                        settings = Settings(),
                        tgt = Lang.AR,
                        fonts = RoleFonts(dialogue = "cat:tajawal", caption = "cat:tajawal", sfx = "cat:lalezar"),
                        onRow = {}, onFontRow = {}, onToggleRange = {}, onStart = {},
                    )
                }
            }
        }
        capture("batch-fonts")
    }

    @Test
    fun theFolderChoiceIsDrawnWithTheNewFolderPicked() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(
                        questions = emptyList(),
                        folder = BatchPreflight.folderChoice(BatchPreflight.Destination("Solo Leveling")),
                        chosenFolder = "Solo Leveling trans",
                    )
                }
            }
        }
        capture("gate-folder")
    }

    /** The same question when a " trans" folder is already there: the second answer is withdrawn, and it says why. */
    @Test
    fun theFolderChoiceSaysWhenTheTransFolderIsAlreadyThere() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(
                        questions = emptyList(),
                        folder = BatchPreflight.folderChoice(BatchPreflight.Destination("Solo Leveling"), transChapters = 12),
                    )
                }
            }
        }
        capture("gate-folder-taken")
    }

    /** The question the cancel asks: two answers that do different things to his library, and the way out. */
    @Test
    fun theCancelQuestionIsDrawn() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    CancelAskSheetBody(saved = 7, onStop = {}, onStopAndRemove = {}, onKeep = {})
                }
            }
        }
        capture("cancel-ask")
    }

    @Test
    fun theRunningBatchAndItsCancelAreDrawn() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    BatchProgressSheetBody(
                        MihonViewModel.Progress(
                            position = 3, size = 12, pagesDone = 41, pagesTotal = 186, paused = false, running = true,
                            canCarryOn = false, leftOut = 3,
                        ),
                    )
                }
            }
        }
        capture("batch-progress")
    }

    @Test
    fun aStoppedBatchOffersToCarryOn() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    BatchProgressSheetBody(
                        MihonViewModel.Progress(position = 4, size = 12, pagesDone = 55, pagesTotal = 186, paused = false, running = false, canCarryOn = true),
                    )
                }
            }
        }
        capture("batch-stopped")
    }

    @Test
    fun theChaptersThatCouldNotBeFinishedAreDrawn() {
        val problems = listOf(
            BatchProblem(chapterId = 1, chapter = "Ch 014", series = "Solo Leveling", kind = ProblemKind.PAGES_FAILED, pages = 3, at = 1L),
            BatchProblem(
                chapterId = 2, chapter = "Ch 015", series = "Solo Leveling", kind = ProblemKind.SAVE_FAILED,
                detail = "local/Solo Leveling/Ch 015", failure = SaveFailure.WRITE_FAILED, at = 2L,
            ),
            BatchProblem(
                chapterId = 3, chapter = "Ch 016", series = "Solo Leveling", kind = ProblemKind.SAVE_STOPPED, pages = 4,
                chapterIds = listOf(3L, 4L, 5L, 6L), at = 3L,
            ),
        )
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    ProblemsSheetBody(problems = problems)
                }
            }
        }
        capture("problems-list")
    }

    /** The rows Marwan asked for, each carrying its own answer: two chips on the rows that have two, none on the rest. */
    private val answered = listOf(
        BatchPreflight.Question.NumberUsedTwice(12f, listOf("Ch 012", "Ch 012 - Extra")),
        BatchPreflight.Question.ChapterUnreadable("Ch 004", ChapterFormat.FOLDER),
        BatchPreflight.Question.ChapterTooLong("Ch 003 - Long One", 512),
        BatchPreflight.Question.ChapterExists(7f, "Ch 007 - The Gate"),
    )

    private fun answersFor(asked: List<BatchPreflight.Question>) =
        asked.mapIndexed { index, question -> index to BatchPreflight.recommended(question) }.toMap()

    @Test
    fun everyRowShowsTheAnswerItWillTake() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(questions = answered, answers = answersFor(answered))
                }
            }
        }
        capture("gate-answers-en")
    }

    /** The same frame in Arabic, so the pair reads as one screen in two languages. */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun everyRowShowsTheAnswerItWillTakeRightToLeft() {
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(questions = answered, answers = answersFor(answered))
                }
            }
        }
        capture("gate-answers-ar")
    }

    /**
     * The one answer on the sheet that cannot be taken back, asked again by the folder's own name.
     *
     * The dialog is the real [ConfirmDialog] the sheet raises, drawn on its own: what the frame is for is the words, and
     * whether they say plainly that the folder is gone for good rather than "are you sure".
     */
    @Test
    fun theDeleteAnswerAsksByTheFoldersOwnName() {
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2)).padding(20.dp)) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White).padding(20.dp)) {
                        ConfirmDialogBody(
                            title = stringResource(UiR.string.studio_gate_delete_title),
                            message = stringResource(UiR.string.studio_gate_delete_ask, "Ch 007 - The Gate"),
                            confirm = stringResource(UiR.string.studio_gate_delete_confirm),
                            onDismiss = {},
                            onConfirm = {},
                        )
                    }
                }
            }
        }
        capture("gate-delete-ask-en")
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theDeleteAnswerAsksByTheFoldersOwnNameRightToLeft() {
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2)).padding(20.dp)) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White).padding(20.dp)) {
                        ConfirmDialogBody(
                            title = stringResource(UiR.string.studio_gate_delete_title),
                            message = stringResource(UiR.string.studio_gate_delete_ask, "Ch 007 - The Gate"),
                            confirm = stringResource(UiR.string.studio_gate_delete_confirm),
                            onDismiss = {},
                            onConfirm = {},
                        )
                    }
                }
            }
        }
        capture("gate-delete-ask-ar")
    }

    /** A dialog is its own window, so it is drawn from its own root rather than from the activity's. */
    private fun captureDialog(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            compose.waitForIdle()
            val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }

    /**
     * The gate's Arabic frames, drawn the way the phone draws them.
     *
     * The theme alone is not enough here: Robolectric's window keeps a left-to-right direction even when the resources
     * are Arabic, so a capture taken through [PanelglassTheme] laid the chips and the dialog's buttons out the English
     * way and proved nothing about the Arabic screen. [LocalizedFrame] reads the direction from the frame's own locale.
     */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theArabicFramesAreDrawnInARightToLeftLayout() {
        var seen = ""
        compose.setContent {
            LocalizedFrame {
                seen = LocalLayoutDirection.current.toString()
                Text("probe")
            }
        }
        compose.waitForIdle()
        assertEquals("an Arabic frame must be laid out right to left", "Rtl", seen)
    }

    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            compose.waitForIdle()
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (view.width < 2 || view.height < 2) File(dir, "$name-empty.txt").writeText("decor ${view.width}x${view.height}")
        }.onFailure { e ->
            // The reason a render did not happen belongs in the artifact too: a test's own output does not reach the
            // job log, and an empty artifact with no explanation costs a whole round trip to find out.
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }

    /**
     * The gate's cover step with the image search's pictures, in both languages.
     *
     * Same screen as the series one, different footer: the gate starts the batch with the pick or without one. The
     * pictures are handed in as thumbnails because nothing is fetched in a render; what the frames prove is the section,
     * the caption under every tile, and that no picture is ticked.
     */
    @Test
    fun theGateShowsTheImageSearchsPicturesUnderTheCatalogues() {
        val pictures = (1..3).map { WebPicture("https://images.example/$it.jpg", "Picture $it") }
        val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }
        compose.setContent {
            PanelglassTheme(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(
                        questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                        online = emptyList(),
                        onlineAsked = true,
                        onlineReached = false,
                        onlineQuery = "Solo Leveling",
                        pictures = pictures,
                        pictureThumbs = pictures.associate { it.imageUrl to thumb },
                    )
                }
            }
        }
        capture("gate-pictures-en")
    }

    /** The same frame in Arabic, so the pair reads as one screen in two languages. */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
    fun theGateShowsTheImageSearchsPicturesRightToLeft() {
        val pictures = (1..3).map { WebPicture("https://images.example/$it.jpg", "Picture $it") }
        val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }
        compose.setContent {
            // LocalizedFrame, not PanelglassTheme: Robolectric's window keeps a left-to-right direction under the Arabic
            // qualifier, so a frame drawn through the theme alone would place every row from the left.
            LocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF7F6F2))) {
                    GateSheetBody(
                        questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                        online = emptyList(),
                        onlineAsked = true,
                        onlineReached = false,
                        onlineQuery = "Solo Leveling",
                        pictures = pictures,
                        pictureThumbs = pictures.associate { it.imageUrl to thumb },
                    )
                }
            }
        }
        capture("gate-pictures-ar")
    }
}
