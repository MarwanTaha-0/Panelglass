package com.smnexstudio.panelglass.feature.studio.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.feature.studio.LocalizedFrame
import com.smnexstudio.panelglass.core.ui.Tokens
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The cover screen drawn in all eight themes, with its six places filled: three web candidates and three pages. The web
 * pictures cannot be fetched in a test, so what these frames prove is the layout, the captions, the ticks and the two
 * states the search can be in - not the pictures themselves, which the phone fetches.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class CoverChoicesScreenshotTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun after() { if (::db.isInitialized) db.close() }
    }).around(compose)

    @Test
    fun theCoverScreenIsDrawnInEveryTheme() {
        val root = File(context.filesDir, "cover-rig").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val covers = Covers(context, StudioRepository(db, StudioFiles(File(root, "studio"))), OkHttpClient())
        val pages = (1..3).map { n ->
            val f = File(root, "page$n.png")
            val bmp = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawColor(Color.rgb(40 * n, 60, 120))
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Chapter(mangaId = 1, number = n.toFloat()) to f
        }
        val web = listOf(
            CoverCandidate(1, "Solo Leveling", "https://example.invalid/1.jpg"),
            CoverCandidate(2, "Solo Leveling: Ragnarok", "https://example.invalid/2.jpg"),
            CoverCandidate(3, "Only I Level Up", "https://example.invalid/3.jpg"),
        )
        val state = mutableStateOf(WebState.Ready)
        val theme = mutableStateOf(AppTheme.DEFAULT)
        compose.setContent {
            LocalizedFrame(theme.value) {
                Box(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    CoverScreen(
                        web = webOptions(covers, web), webState = state.value, pages = pageOptions(covers, pages),
                        current = null, onPick = { _, _, _ -> }, onStopSearch = {}, onRetrySearch = {}, onDismiss = {},
                    ) { ready -> SaveFooter(ready) }
                }
            }
        }
        compose.waitForIdle()
        for (identity in AppTheme.entries) {
            theme.value = identity
            compose.waitForIdle()
            capture("cover-choices-${identity.id}")
        }
        state.value = WebState.Failed
        theme.value = AppTheme.DEFAULT
        compose.waitForIdle()
        capture("cover-choices-failed")
        // The search running, with the cancel beside its line, and the state after he stops it: the two rows this
        // screen gained when the search learned how to be stopped.
        state.value = WebState.Loading
        compose.waitForIdle()
        capture("cover-choices-searching")
        state.value = WebState.Stopped
        compose.waitForIdle()
        capture("cover-choices-stopped")
    }

    /** The same two rows in English, so the pair reads as one screen in two languages. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theStoppedSearchReadsLeftToRight() {
        val root = File(context.filesDir, "cover-rig-en").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val covers = Covers(context, StudioRepository(db, StudioFiles(File(root, "studio"))), OkHttpClient())
        val state = mutableStateOf(WebState.Loading)
        compose.setContent {
            LocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    CoverScreen(
                        web = emptyList(), webState = state.value, pages = emptyList(), current = null,
                        onPick = { _, _, _ -> }, onStopSearch = {}, onRetrySearch = {}, onDismiss = {},
                    ) { ready -> SaveFooter(ready) }
                }
            }
        }
        compose.waitForIdle()
        capture("cover-choices-searching-en")
        state.value = WebState.Stopped
        compose.waitForIdle()
        capture("cover-choices-stopped-en")
    }

    /**
     * The same sheet on the smallest screen worth supporting: with 2 : 3 candidates the list is taller than the phone,
     * so this frame is the check that it scrolls under the pinned "Save" instead of being cut off by it.
     */
    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w360dp-h640dp-xxhdpi")
    fun theCoverScreenFitsAShortPhone() {
        val root = File(context.filesDir, "cover-rig-small").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val covers = Covers(context, StudioRepository(db, StudioFiles(File(root, "studio"))), OkHttpClient())
        val pages = (1..3).map { n ->
            val f = File(root, "page$n.png")
            val bmp = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawColor(Color.rgb(40 * n, 60, 120))
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Chapter(mangaId = 1, number = n.toFloat()) to f
        }
        val web = listOf(
            CoverCandidate(1, "Solo Leveling", "https://example.invalid/1.jpg"),
            CoverCandidate(2, "Solo Leveling: Ragnarok", "https://example.invalid/2.jpg"),
            CoverCandidate(3, "Only I Level Up", "https://example.invalid/3.jpg"),
        )
        compose.setContent {
            LocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    CoverScreen(
                        web = webOptions(covers, web), webState = WebState.Ready, pages = pageOptions(covers, pages),
                        current = null, onPick = { _, _, _ -> }, onStopSearch = {}, onRetrySearch = {}, onDismiss = {},
                    ) { ready -> SaveFooter(ready) }
                }
            }
        }
        compose.waitForIdle()
        capture("cover-choices-small")
    }

    /**
     * The same sheet in English: the direction has to follow the app language, so this frame must lay out left to right
     * while the Arabic one above lays out right to left. Two frames of one screen, nothing else different.
     */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theCoverScreenFollowsTheLanguageAndLaysOutTheOtherWayInEnglish() {
        val root = File(context.filesDir, "cover-rig-en").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val covers = Covers(context, StudioRepository(db, StudioFiles(File(root, "studio"))), OkHttpClient())
        val pages = (1..3).map { n ->
            val f = File(root, "page$n.png")
            val bmp = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawColor(Color.rgb(40 * n, 60, 120))
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Chapter(mangaId = 1, number = n.toFloat()) to f
        }
        val web = listOf(
            CoverCandidate(1, "Solo Leveling", "https://example.invalid/1.jpg"),
            CoverCandidate(2, "Solo Leveling: Ragnarok", "https://example.invalid/2.jpg"),
            CoverCandidate(3, "Only I Level Up", "https://example.invalid/3.jpg"),
        )
        compose.setContent {
            LocalizedFrame {
                Box(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    CoverScreen(
                        web = webOptions(covers, web), webState = WebState.Ready, pages = pageOptions(covers, pages),
                        current = null, onPick = { _, _, _ -> }, onStopSearch = {}, onRetrySearch = {}, onDismiss = {},
                    ) { ready -> SaveFooter(ready) }
                }
            }
        }
        compose.waitForIdle()
        capture("cover-choices-en")
    }


/** The same pictures the screen is handed in the app, as options: the screen itself knows nothing about files. */
private fun webOptions(covers: Covers, web: List<CoverCandidate>) = web.map { candidate ->
    CoverOption(
        key = "web:${candidate.url}",
        caption = candidate.title,
        preview = { px -> covers.preview(CoverSource.Web(candidate.url), px) },
    )
}

private fun pageOptions(covers: Covers, pages: List<Pair<Chapter, File>>) = pages.map { (chapter, file) ->
    CoverOption(
        key = "page:${file.absolutePath}",
        caption = chapter.number.toString(),
        biasY = -1f,
        preview = { px -> covers.preview(CoverSource.Page(file), px) },
    )
}

/** The footer the series screen supplies: leaving the cover alone, and saving the pick. */
@Composable
private fun SaveFooter(ready: Boolean, onSave: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextAction(stringResource(UiR.string.studio_cover_none)) {}
        Spacer(Modifier.weight(1f))
        PrimaryPill(stringResource(UiR.string.action_save).uppercase(), letterSpaced = true, enabled = ready, onClick = onSave)
    }
}

    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }

    /**
     * The plain image search's pictures, under the catalogues, in both languages.
     *
     * The pictures themselves cannot be fetched in a test, so what these frames prove is what the screen says about them:
     * their own section, the caption that stops one from passing as a cover, and - in the second pair - the sentence for
     * the case where the catalogues failed and the search answered, which must not call the catalogues dead over
     * pictures that are not theirs.
     */
    @Test
    fun theImageSearchsPicturesAreDrawnUnderTheCatalogues() {
        val root = File(context.filesDir, "pictures-rig").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val covers = Covers(context, StudioRepository(db, StudioFiles(File(root, "studio"))), OkHttpClient())
        val pictures = listOf("a", "b", "c").map { n ->
            CoverOption(
                key = "picture:$n",
                caption = context.getString(UiR.string.studio_cover_picture_caption),
                preview = { null },
            )
        }
        val state = mutableStateOf(WebState.Empty)
        compose.setContent {
            LocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    CoverScreen(
                        web = emptyList(), webState = state.value, pages = emptyList(), pictures = pictures,
                        current = null, onPick = { _, _, _ -> }, onStopSearch = {}, onRetrySearch = {}, onDismiss = {},
                    ) { ready -> SaveFooter(ready) }
                }
            }
        }
        compose.waitForIdle()
        capture("cover-pictures-empty-ar")
        // The catalogues could not be reached, and the search did answer: the sentence has to change with what is below.
        state.value = WebState.Failed
        compose.waitForIdle()
        capture("cover-pictures-only-ar")
    }

    /** The same two frames in English, so each pair reads as one screen in two languages. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theImageSearchsPicturesReadLeftToRight() {
        val root = File(context.filesDir, "pictures-rig-en").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val covers = Covers(context, StudioRepository(db, StudioFiles(File(root, "studio"))), OkHttpClient())
        val pictures = listOf("a", "b", "c").map { n ->
            CoverOption(
                key = "picture:$n",
                caption = context.getString(UiR.string.studio_cover_picture_caption),
                preview = { null },
            )
        }
        val state = mutableStateOf(WebState.Empty)
        compose.setContent {
            LocalizedFrame(AppTheme.DEFAULT) {
                Box(Modifier.fillMaxSize().background(Tokens.Bg)) {
                    CoverScreen(
                        web = emptyList(), webState = state.value, pages = emptyList(), pictures = pictures,
                        current = null, onPick = { _, _, _ -> }, onStopSearch = {}, onRetrySearch = {}, onDismiss = {},
                    ) { ready -> SaveFooter(ready) }
                }
            }
        }
        compose.waitForIdle()
        capture("cover-pictures-empty-en")
        state.value = WebState.Failed
        compose.waitForIdle()
        capture("cover-pictures-only-en")
    }
}
