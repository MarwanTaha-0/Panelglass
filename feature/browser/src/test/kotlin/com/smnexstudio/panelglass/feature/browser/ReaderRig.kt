package com.smnexstudio.panelglass.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SfxCacheRepository
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.data.secure.BlobCrypto
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.engine.BatchingTranslator
import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.SfxDictionary
import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.engine.llm.GeminiEngine
import com.smnexstudio.panelglass.core.engine.llm.OpenRouterEngine
import com.smnexstudio.panelglass.core.engine.local.ChatPrompt
import com.smnexstudio.panelglass.core.engine.local.DeviceMemory
import com.smnexstudio.panelglass.core.engine.local.LlmRunner
import com.smnexstudio.panelglass.core.engine.local.LocalEngines
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import com.smnexstudio.panelglass.core.engine.local.LocalModelUse
import com.smnexstudio.panelglass.core.engine.local.ModelStores
import com.smnexstudio.panelglass.core.engine.mt.DeepLEngine
import com.smnexstudio.panelglass.core.engine.mt.GoogleTranslateEngine
import com.smnexstudio.panelglass.core.engine.mt.LanguageDetector
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.engine.mt.PageTranslator
import com.smnexstudio.panelglass.core.engine.mt.PackManager
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.ocr.BoxKind
import com.smnexstudio.panelglass.core.ocr.PageDetection
import com.smnexstudio.panelglass.core.ocr.TextBox
import com.smnexstudio.panelglass.core.ocr.TextDetector
import com.smnexstudio.panelglass.core.pipeline.StageGates
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.core.render.PatchEncoder
import com.smnexstudio.panelglass.core.render.RegionRenderer
import com.smnexstudio.panelglass.core.render.TextEraser
import com.smnexstudio.panelglass.feature.browser.block.BlockListRepository
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import javax.inject.Provider

/**
 * The reader's view model, built by hand for a test to construct, drive and assert on.
 *
 * [ReaderViewModel] takes thirteen collaborators and nothing in this module ever constructed it, so this is the one
 * place that knows how they fit together. It is test-only: nothing in `main` refers to it.
 *
 * Real, because they are final classes and cheap to build: the repositories over one in-memory Room database
 * ([db]), the translation pipeline with its real stages ([pipeline]), the engine registry with every engine
 * ([registry]), the patch caches on a temporary directory ([patches], [privatePatches]).
 *
 * Scripted, because the real one needs a phone, ML Kit or the network: HTTP ([attempted] records every host and every
 * request fails at once), the on-device model ([runner] answers `n: T:<text>`), page-text translation and detection
 * ([pageTranslator] has no ML Kit clients), language packs (nothing downloads) and the page detector ([detector], one
 * line over the middle of whatever it is given).
 *
 * A test:
 *
 * ```
 * @Before fun setUp() { Dispatchers.setMain(main); rig = ReaderRig(context) }   // main = UnconfinedTestDispatcher()
 * @After  fun tearDown() { rig.close(); main.scheduler.runCurrent(); main.scheduler.advanceUntilIdle(); Dispatchers.resetMain() }
 *
 * val vm = rig.vm()                                // built and kept, so close() ends its scope before the db closes
 * rig.settings.setLanguages(Lang.JA, Lang.AR)      // seed state through the real repositories, as the app would
 * rig.sites.add(Site(name = "Comics", url = "https://comics.example/series"))
 * vm.onProgress(37)                                // or drive whichever call the test is about
 * assertEquals(37, vm.ui.value.progress)
 * ```
 *
 * `vm.attach(webView, requestedUrl)` is how a page opens: it builds the module's real `MangaWebViewClient` and reads
 * the `mt.js`/`pt.js` bridge from assets, which Robolectric serves. Nothing in this rig has driven `attach` yet, so
 * that path is unproven here; a test that takes it should assert on the page it lands on, not only on the call.
 *
 * The order in @After is the one `LibraryViewModelTest` uses and it is load-bearing: a view model's collectors are
 * still subscribed to the database, and one landing on Main after `resetMain()` throws "Dispatchers.Main is used
 * concurrently with setting it". A test that renders real text also needs `@GraphicsMode(GraphicsMode.Mode.NATIVE)`
 * on its class, as `TranslationPipelineTest` has; nothing in construction needs it.
 */
internal class ReaderRig(private val context: Context) {

    /** Every directory this rig writes: the caches, and nothing of the app's own. */
    val root = File(context.filesDir, "reader-rig").apply { deleteRecursively(); mkdirs() }

    /** The one database behind [sites], [history] and [glossary]; in memory, so a test starts and ends with it empty. */
    val db: PanelglassDb = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()

    val settings = SettingsRepository(MemoryDataStore())
    val sites = SiteRepository(db, NavigationAllowList.onDisk(context), settings)
    val history = HistoryRepository(db)
    val glossary = GlossaryRepository(db)

    /** Where the reader's patches are cached; [privatePatches] is the private window's own store. */
    val patches = PatchCache(File(root, "patches"))
    val privatePatches = PatchCache(File(root, "patches-private"))

    /** The reader's claim on the on-device model: true while a local-model screen translation is running. */
    val localModelUse = LocalModelUse()

    /** Every host a request was made to. Nothing here reaches the internet, so this is what a test can assert on. */
    val attempted = mutableListOf<String>()

    /** The engines the reader resolves against; [locals] is exposed so a test can swap in its own runner per model. */
    val locals = LocalEngines(context, ModelStores(context, SystemDownloads(context)))
    val registry: EngineRegistry

    /** The reader's "Translate page": no ML Kit client is made, and detection finds nothing unless a test says so. */
    val pageTranslator = PageTranslator().apply {
        translatorFactory = { _, _ -> throw IOException("offline") }
        detector = LanguageDetector { null }
    }

    /** ML Kit's packs: what is on the phone is English and Japanese, and a download always fails. */
    val packs = LanguagePackStore().apply { manager = NoPacks }

    /** The page detector the pipeline calls: one line of [detector]'s [OneLineDetector.text] over the middle of a page. */
    val detector = OneLineDetector()

    val blockLists: BlockListRepository
    val pipeline: TranslationPipeline
    val warmup: ReaderWarmup

    /** What the on-device model answers; [calls] counts translations, not the model's warm-up. */
    val runner = EchoRunner()

    init {
        val http = HttpEngineSupport(offline(), Json { ignoreUnknownKeys = true }, httpsOnly = false)
        val keys = SecureKeyStore(MemoryDataStore(), Plain)
        registry = EngineRegistry(
            locals,
            GeminiEngine(http, keys, settings),
            CustomOpenAiEngine(http, keys, settings),
            DeepLEngine(http, keys),
            GoogleTranslateEngine(),
            OpenRouterEngine(http, keys, settings),
            keys,
            settings,
        )
        blockLists = BlockListRepository(context, offline(), settings)
        pipeline = TranslationPipeline(
            context, detector, RegionRenderer(TextEraser(), PatchEncoder()),
            BatchingTranslator(registry, SfxDictionary(context), SfxCacheRepository(db)),
            patches, privatePatches, glossary, registry, StageGates(),
        )
        warmup = ReaderWarmup(
            context,
            object : Provider<TranslationPipeline> { override fun get() = pipeline },
            object : Provider<SiteRepository> { override fun get() = sites },
            object : Provider<HistoryRepository> { override fun get() = history },
            object : Provider<BlockListRepository> { override fun get() = blockLists },
        )
        locals[LocalModel.QWEN15].runnerFactory = { runner }
        // A Robolectric device reports a few hundred megabytes, so every on-device model is hidden behind DeviceMemory
        // and the reader would fall back before its runner was ever asked - which is what "0 model calls" in the scan
        // budget test was. The rig says the phone has room, and puts the real reading back when it closes.
        DeviceMemory.setTotalBytesForTest(8L * 1024 * 1024 * 1024)
    }

    /** An HTTP client that refuses everything at once, remembering the host it was asked for. */
    private fun offline() = OkHttpClient.Builder().addInterceptor { chain ->
        synchronized(attempted) { attempted += chain.request().url.host }
        throw IOException("offline")
    }.build()

    private val store = ViewModelStore()
    private var n = 0

    /**
     * The reader, constructed once and kept in a store so [close] can end its scope.
     *
     * The view model starts collecting in its constructor (the block lists, the glossary, the on-device-model claim),
     * so it must outlive nothing: `close()` clears it before the database goes.
     */
    fun vm(): ReaderViewModel {
        val built = ReaderViewModel(
            context, pipeline, sites, settings, blockLists, history, registry, pageTranslator, packs, warmup,
            glossary, localModelUse, privatePatches,
        )
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <V : ViewModel> create(modelClass: Class<V>): V = built as V
        }
        val vm = ViewModelProvider(store, factory)["reader" + n++, ReaderViewModel::class.java]
        // The scope is created here, while the view model is alive: after clear() it is cancelled, and asking a cleared
        // view model for it would build a second one that nobody cancels.
        vm.viewModelScope
        return vm
    }

    /** Clears the view models first: their scopes must not outlive the database. */
    fun close() {
        store.clear()
        db.close()
        root.deleteRecursively()
        // The memory reading this rig faked goes back to the device's own, so one test cannot lend it to the next.
        DeviceMemory.setTotalBytesForTest(null)
    }

    /** The line and both boxes from TranslationPipelineTest, scaled together with the fixture art. */
    internal class OneLineDetector(var text: String = "kou otsu hei") : TextDetector {
        @Volatile var calls = 0
        override suspend fun detect(bitmap: Bitmap, lang: Lang): List<TextLine> =
            error("the pipeline asks for whole pages")

        override suspend fun detectPage(bitmap: Bitmap, lang: Lang): PageDetection {
            calls++
            val box = fixtureRect(balloon, bitmap.width, bitmap.height)
            val line = fixtureRect(textBox, bitmap.width, bitmap.height)
            return PageDetection(
                lines = listOf(TextLine(line, text)),
                boxes = listOf(TextBox(box, BoxKind.BUBBLE, 0.9f), TextBox(line, BoxKind.TEXT_BUBBLE, 0.9f)),
            )
        }
        override suspend fun warmUp(lang: Lang) = Unit
        override fun close() = Unit
    }

    /** Answers every numbered line with `n: T:<text>`: what the batching translator expects back. */
    internal class EchoRunner : LlmRunner {
        @Volatile var calls = 0
        private val item = Regex("(?m)^(\\d+): (?:\\(SFX\\) )?(.*)$")
        override suspend fun complete(prompt: ChatPrompt): String {
            if (prompt.user == WARM_UP) return "OK"
            calls++
            return item.findAll(prompt.user).joinToString("\n") { m -> "${m.groupValues[1]}: T:${m.groupValues[2]}" }
        }
        private companion object { const val WARM_UP = "OK" }
    }

    private object NoPacks : PackManager {
        override suspend fun downloaded() = setOf("en", "ja")
        override suspend fun download(tag: String) = throw IOException("offline")
        override suspend fun delete(tag: String) = Unit
    }

    private object Plain : BlobCrypto {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(blob: String) = blob.reversed()
    }
}

// The real pipeline test's grey page, white balloon, and dark lettering, in its 800 × 1200 coordinates.
private val balloon = IntRect(200, 380, 600, 720)
private val textBox = IntRect(262, 492, 534, 602)

private fun fixtureRect(rect: IntRect, w: Int, h: Int) = IntRect(
    (rect.left * w / 800f).toInt(), (rect.top * h / 1200f).toInt(),
    (rect.right * w / 800f).toInt(), (rect.bottom * h / 1200f).toInt(),
)

internal fun readerBubblePage(w: Int, h: Int, background: Int = Color.rgb(170, 170, 170)): Bitmap =
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        eraseColor(background)
        val canvas = Canvas(this)
        canvas.scale(w / 800f, h / 1200f)
        canvas.drawOval(200f, 380f, 600f, 720f, Paint().apply { color = Color.WHITE; isAntiAlias = true })
        val ink = Paint().apply { color = Color.BLACK }
        for (row in 0 until 3) for (k in 0 until 8) {
            canvas.drawRect(270f + k * 32, 500f + row * 34, 292f + k * 32, 524f + row * 34, ink)
        }
    }
