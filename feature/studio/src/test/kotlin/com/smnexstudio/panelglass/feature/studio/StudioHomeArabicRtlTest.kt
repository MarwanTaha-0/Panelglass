package com.smnexstudio.panelglass.feature.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.TextUtils
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.feature.studio.cover.Covers
import com.smnexstudio.panelglass.feature.studio.translate.LoadedPage
import com.smnexstudio.panelglass.feature.studio.translate.PageLoader
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import com.smnexstudio.panelglass.feature.studio.translate.StudioStages
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The Studio home screen measured, not only photographed.
 *
 * The header is the screen's whole direction in one row: the title and its subtitle at the reading start, then the
 * fonts button and the Import pill at the far end. In an Arabic window the title has to start at the right edge and the
 * pill has to be at the left one, and the first tile of the grid - the "New manga" tile - has to sit in the right-hand
 * column. A screen that keeps the title at the left and the pill at the right is laid out left to right, and this goes
 * red on the title, the pill and the tile at once.
 *
 * The screen is the real one, over a real view model and an in-memory database; nothing here is a drawing of it. Two
 * classes because the qualifier has to sit on the class for the frame to read the language and direction it names.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class StudioHomeArabicRtlTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The rig closes after the frame is gone: the screen's own queries are still reading the database until then.
    @get:Rule val rules: RuleChain =
        RuleChain.outerRule(object : ExternalResource() { override fun after() { rig.close() } }).around(compose)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: StudioRig

    @Test
    fun theHeaderAndTheFirstTileAreLaidOutRightToLeft() {
        rig = StudioRig(context)
        compose.setContent { TheStudioHome(rig.vm) }
        compose.waitForIdle()
        val middle = compose.activity.window.decorView.width / 2f
        val title = compose.onNodeWithText(string(UiR.string.nav_studio), useUnmergedTree = true).fetchSemanticsNode()
        val pill = compose.onNodeWithText(string(UiR.string.studio_import).uppercase(), useUnmergedTree = true).fetchSemanticsNode()
        val tile = compose.onNodeWithText(string(UiR.string.studio_new_manga), useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(
            "the title has to start at the right edge; it runs ${title.left()}..${title.right()} of a $middle px middle",
            title.right() > middle,
        )
        assertTrue("the Import pill has to sit at the left end; it starts at ${pill.left()}", pill.left() < middle)
        assertTrue("the first tile has to be in the right-hand column; it starts at ${tile.left()}", tile.center() > middle)
        compose.activity.save("studio-home-ar")
    }

    private fun string(id: Int): String = compose.activity.getString(id)
}

/** The same screen in English: the pair proves the measurement is the direction, not the shape of the row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
class StudioHomeEnglishRtlTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain =
        RuleChain.outerRule(object : ExternalResource() { override fun after() { rig.close() } }).around(compose)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: StudioRig

    @Test
    fun theHeaderAndTheFirstTileAreLaidOutLeftToRight() {
        rig = StudioRig(context)
        compose.setContent { TheStudioHome(rig.vm) }
        compose.waitForIdle()
        val middle = compose.activity.window.decorView.width / 2f
        val title = compose.onNodeWithText(string(UiR.string.nav_studio), useUnmergedTree = true).fetchSemanticsNode()
        val pill = compose.onNodeWithText(string(UiR.string.studio_import).uppercase(), useUnmergedTree = true).fetchSemanticsNode()
        val tile = compose.onNodeWithText(string(UiR.string.studio_new_manga), useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("the title has to start at the left edge; it starts at ${title.left()}", title.left() < middle)
        assertTrue("the Import pill has to sit at the right end; it starts at ${pill.left()}", pill.left() > middle)
        assertTrue("the first tile has to be in the left-hand column; it starts at ${tile.left()}", tile.center() < middle)
        compose.activity.save("studio-home-en")
    }

    private fun string(id: Int): String = compose.activity.getString(id)
}

/**
 * The real screen over a real view model: an in-memory database, a cover store that reaches nothing, and a translator
 * whose stages are never called, since the screen draws the library and starts nothing.
 */
private class StudioRig(context: Context) {
    private val root = File(context.filesDir, "studio-rtl-rig").apply { deleteRecursively(); mkdirs() }
    private val db: PanelglassDb = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
    private val settings = SettingsRepository(MemoryDataStore())
    val vm: StudioHomeViewModel

    init {
        val repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        val translator = StudioTranslator(repo, NoStages, NoLoader, NoEngines, settings)
        vm = StudioHomeViewModel(repo, Covers(context, repo, OkHttpClient()), StudioBatchRunner(translator, repo, settings), settings, context)
    }

    /** Only the files sit outside the database: an in-memory one dies with the test. */
    fun close() = root.deleteRecursively()
}

private object NoStages : StudioStages {
    override suspend fun detect(bitmap: Bitmap, cfg: TranslateConfig): List<TextRegion> = error("not used")
    override suspend fun translate(
        bitmap: Bitmap,
        regions: List<TextRegion>,
        cfg: TranslateConfig,
        prior: List<ContextPair>,
        chapterId: Long?,
    ): TranslationPipeline.StudioTranslation = error("not used")

    override suspend fun read(bitmap: Bitmap, rect: IntRect, cfg: TranslateConfig, kind: RegionKind): TextRegion = error("not used")
    override fun clean(bitmap: Bitmap, bubbles: List<Bubble>, strokes: List<BrushStroke>): Bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
}

private object NoLoader : PageLoader {
    override fun load(file: File, budgetPixels: Int) = LoadedPage(Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888), 1f)
}

private object NoEngines : EngineResolver {
    override suspend fun resolveSelected() = EngineResolution.Failed(EngineFailure.Unavailable(EngineId.GOOGLE))
    override suspend fun resolve(id: EngineId) = EngineResolution.Failed(EngineFailure.Unavailable(id))
}

/**
 * The screen the way the app draws it: the theme, and the direction the frame's own locale asks for.
 *
 * Robolectric's window stays left to right even under an Arabic qualifier, so the direction is read from the
 * configuration's locale rather than pinned to a constant.
 */
@Composable
private fun TheStudioHome(vm: StudioHomeViewModel) {
    val rtl = TextUtils.getLayoutDirectionFromLocale(LocalConfiguration.current.locales[0]) == View.LAYOUT_DIRECTION_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        PanelglassTheme(AppTheme.DEFAULT) {
            StudioHomeScreen(onOpenManga = {}, onImport = {}, onOpenFonts = {}, vm = vm)
        }
    }
}

/** A node's own left edge in the window, in pixels: where the layout put it, not where it was asked to go. */
private fun SemanticsNode.left(): Float = positionInRoot.x

/** A node's own right edge in the window, in pixels. */
private fun SemanticsNode.right(): Float = positionInRoot.x + size.width

/** A node's own middle in the window, in pixels. */
private fun SemanticsNode.center(): Float = positionInRoot.x + size.width / 2f

/** The window is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
private fun ComponentActivity.save(name: String) {
    val dir = File("build/screenshots").apply { mkdirs() }
    val view: View = window.decorView
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
