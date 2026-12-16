package com.smnexstudio.panelglass.feature.studio.source

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.data.studio.CoverService
import com.smnexstudio.panelglass.core.data.studio.OnlineCover
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.ui.NavTab
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.PillNavBar
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.R as UiR
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The cover screen in the language and the direction Marwan reads it in.
 *
 * Every picture of this sheet so far was English and left to right, and neither proves anything about the screen he
 * actually opens: Arabic flips the order of the rows and the side the text hangs from, so the grid, the pinned stack and
 * the two cut edges all have to be looked at again in Arabic. This draws the same three positions as the English
 * captures - the start, a stop in the middle of the list, and the end - so the two sets can be compared side by side.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class CoverArabicScreenshotTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /**
     * Six picked covers the cover screen can actually decode.
     *
     * They are served as real pictures rather than made-up URIs: a URI nothing answers makes the decode fail on a worker
     * thread, which draws empty cards and leaves a failure behind for whichever test runs next.
     */
    private lateinit var folder: List<CoverCandidate>

    @org.junit.Before
    fun servePickedCovers() {
        Robolectric.setupContentProvider(FrameCovers::class.java, FrameCovers.AUTHORITY)
        val colors = listOf(0xFFB9C4D6, 0xFFD6C0B9, 0xFFC0D6C2, 0xFFC2BFD6, 0xFFD6D2B9, 0xFFB9CED6)
        folder = colors.mapIndexed { i, color ->
            CoverCandidate(FrameCovers.serve(compose.activity, "p${i + 1}.jpg", color.toInt()), "الفصل ${i + 1}", page = 1, chapter = "00${i + 1}")
        }
    }
    private val catalogue = (1..3).map {
        OnlineCover(listOf("غلاف $it"), 2020, CoverService.ANILIST, "$it", "https://s4.anilist.co/$it.jpg")
    }
    private val thumb = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFB9C4D6.toInt()) }

    @Test
    fun theCoverScreenAtItsStartIsCleanAboveAndBelow() {
        frame("cover-ar-start", initialScroll = 0)
    }

    /** The same screen in the same state in English, so the pair can be read as one screen in two languages. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theCoverScreenAtItsStartInEnglishIsTheSameState() {
        frame("cover-en-start", initialScroll = 0)
    }

    @Test
    fun theCoverScreenMidListSignalsBothCutsInArabic() {
        frame("cover-ar-mid", initialScroll = 1000)
    }

    @Test
    fun theCoverScreenAtItsEndSignalsOnlyTheTopInArabic() {
        frame("cover-ar-end", initialScroll = 5000)
    }

    /**
     * The questions sheet in Arabic, where every count on it comes from a resource.
     *
     * This is the sheet Marwan reads before a batch runs, and every number on it used to arrive in Arabic-Indic digits
     * because a resource formats with the language's digits. The picture is the proof that they are Western now.
     */
    @Test
    fun theQuestionsSheetInArabicCountsInWesternDigits() {
        frameContent("gate-ar-questions") {
            GateSheetBody(
                questions = listOf(
                    BatchPreflight.Question.ChapterExists(7f, "الفصل 007"),
                    BatchPreflight.Question.ChapterTooLong("الفصل 002", 320),
                    BatchPreflight.Question.TooManyChapters(40, 20),
                ),
                folder = BatchPreflight.FolderChoice("Solo Leveling", "Solo Leveling trans", 4),
            )
        }
    }

    /** The cover search while it runs: the line that says it is looking, and the cancel beside it. */
    @Test
    fun theCoverSearchCarriesItsCancelInArabic() {
        frameContent("cover-ar-searching") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                onlineLoading = true,
                onlineQuery = "Solo Leveling",
            )
        }
    }

    /** After he stopped it himself: it says so, and offers to ask again, in the same row. */
    @Test
    fun aStoppedCoverSearchOffersTheWayBackInArabic() {
        frameContent("cover-ar-stopped") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                onlineAsked = true,
                onlineStopped = true,
                onlineQuery = "Solo Leveling",
            )
        }
    }

    /**
     * The anime badge, on the tile it belongs to.
     *
     * He asked for the anime catalogue as well as the manga one because its picture is sometimes the one he wants, and the
     * two are different pictures of one series - so the tile has to say which it is. This is the picture that proves it:
     * the badge sits in the corner of the poster, and the second capture has that same poster chosen, where the tick and
     * the badge are on the screen together.
     */
    @Test
    fun anAnimePosterIsMarkedOnItsTileInArabic() {
        val mixed = mixed()
        frameContent("cover-ar-anime-badge") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                online = mixed,
                onlineThumbs = mixed.associate { it.catalogueId to thumb },
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
            )
        }
    }

    @Test
    fun theChosenAnimePosterShowsBothItsTickAndItsBadge() {
        val mixed = mixed()
        frameContent("cover-ar-anime-badge-chosen") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                online = mixed,
                onlineThumbs = mixed.associate { it.catalogueId to thumb },
                onlineAsked = true,
                onlineQuery = "Solo Leveling",
                chosenCover = CoverPick.FromCatalogue(mixed[1]),
            )
        }
    }

    /** Three catalogue covers with the middle one an anime poster, which is what the badge is for. */
    private fun mixed(): List<OnlineCover> = listOf(
        catalogue[0],
        catalogue[1].copy(anime = true),
        catalogue[2],
    )

    /** The same two states in English, so the pair reads as one screen in two languages. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theCoverSearchCarriesItsCancelInEnglish() {
        frameContent("cover-en-searching") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                onlineLoading = true,
                onlineQuery = "Solo Leveling",
            )
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun aStoppedCoverSearchOffersTheWayBackInEnglish() {
        frameContent("cover-en-stopped") {
            GateSheetBody(
                questions = listOf(BatchPreflight.Question.CoverChoice(6)),
                covers = folder,
                onlineAsked = true,
                onlineStopped = true,
                onlineQuery = "Solo Leveling",
            )
        }
    }

    private fun frameContent(name: String, content: @Composable () -> Unit) {
        frame(name, 0, content)
    }

    private fun frame(name: String, initialScroll: Int, content: (@Composable () -> Unit)? = null) {
        compose.setContent {
            // The direction follows the language, as the app's does. Robolectric gives the resources the qualifier's
            // locale but leaves the activity's window left to right, so an Arabic capture without this shows Arabic
            // words laid out left to right - a picture of a screen nobody will ever see. It is read from the locale
            // rather than pinned, so the English capture of the same screen comes out left to right.
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            PanelglassTheme(AppTheme.DEFAULT) {
                Column(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    // The system's status bar is not part of a Robolectric window, so it is drawn here.
                    Row(
                        Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("9:41", fontSize = 11.sp, color = Tokens.Ink, fontWeight = FontWeight.W700)
                        Spacer(Modifier.weight(1f))
                        Text("\u25CF \u25CF \u25CF", fontSize = 8.sp, color = Tokens.InkSoft)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
                            Text(
                                stringResource(UiR.string.nav_studio), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 22.sp,
                                color = Tokens.Ink,
                            )
                            listOf("Solo Leveling", "The Beginning After The End").forEach { title ->
                                Text(
                                    title, fontFamily = headingFont(), fontWeight = FontWeight.W700, fontSize = 14.sp,
                                    color = Tokens.Ink, modifier = Modifier.padding(top = 14.dp),
                                )
                                Text(
                                    numberedPlural(UiR.plurals.studio_chapters, 32, 32),
                                    fontSize = 11.sp, color = Tokens.InkSoft,
                                )
                            }
                        }
                        StudioSheet(onDismiss = {}) {
                            if (content != null) content() else sheet(initialScroll)
                        }
                    }
                    PillNavBar(tabs = tabs(), selected = "studio", onSelect = {})
                }
            }
            }
        }
        capture(name)
    }

    @Composable
    private fun sheet(initialScroll: Int) {
        GateSheetBody(
            questions = listOf(BatchPreflight.Question.CoverChoice(6)),
            initialScroll = initialScroll,
            covers = folder,
            online = catalogue,
            onlineThumbs = catalogue.associate { it.catalogueId to thumb },
            onlineAsked = true,
            onlineQuery = "Solo Leveling",
            chosenCover = CoverPick.FromCatalogue(catalogue[0]),
        )
    }

    @Composable
    private fun tabs(): List<NavTab> = listOf(
        NavTab("sites", stringResource(UiR.string.nav_sites), Icons.AutoMirrored.Filled.ViewList),
        NavTab("history", stringResource(UiR.string.nav_history), Icons.Filled.History),
        NavTab("studio", stringResource(UiR.string.nav_studio), Icons.Filled.AutoStories),
        NavTab("settings", stringResource(UiR.string.nav_settings), Icons.Filled.Settings),
    )

    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            compose.waitForIdle()
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }
}
