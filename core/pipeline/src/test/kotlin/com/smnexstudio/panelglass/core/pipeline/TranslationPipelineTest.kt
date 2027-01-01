package com.smnexstudio.panelglass.core.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.cache.CachedPage
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.repo.SfxCacheRepository
import com.smnexstudio.panelglass.core.data.secure.BlobCrypto
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.engine.BatchingTranslator
import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.SfxDictionary
import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.engine.llm.GeminiEngine
import com.smnexstudio.panelglass.core.engine.llm.OpenRouterEngine
import com.smnexstudio.panelglass.core.engine.local.ChatPrompt
import com.smnexstudio.panelglass.core.engine.local.LlmRunner
import com.smnexstudio.panelglass.core.engine.local.LocalEngines
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import com.smnexstudio.panelglass.core.engine.local.ModelStores
import com.smnexstudio.panelglass.core.engine.mt.DeepLEngine
import com.smnexstudio.panelglass.core.engine.mt.GoogleTranslateEngine
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.ImageSource
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Patch
import com.smnexstudio.panelglass.core.model.RenderKey
import com.smnexstudio.panelglass.core.model.SfxCacheEntry
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.SkipReason
import com.smnexstudio.panelglass.core.model.TextNorm
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.ocr.BoxKind
import com.smnexstudio.panelglass.core.ocr.PageDetection
import com.smnexstudio.panelglass.core.ocr.TextBox
import com.smnexstudio.panelglass.core.ocr.TextDetector
import com.smnexstudio.panelglass.core.render.PatchEncoder
import com.smnexstudio.panelglass.core.render.RegionRenderer
import com.smnexstudio.panelglass.core.render.TextEraser
import com.smnexstudio.panelglass.core.render.StudioFonts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * The reader's pipeline end to end on the JVM: a scripted detector and a scripted on-device model, with the real
 * detection stage, batching translator, renderer, patch cache and glossary. What the stages do together: cache hits
 * skip the engine, a hung engine fails its image typed, a glossary or notes change misses the cache.
 * Robolectric with native graphics (JUnit 4 via vintage), as the renderer draws real text.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TranslationPipelineTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: PanelglassDb
    private lateinit var root: File
    private lateinit var cache: PatchCache
    /** The private window's store: its own directory, emptied whole when that window closes. */
    private lateinit var privateCache: PatchCache
    private lateinit var glossary: GlossaryRepository
    private lateinit var registry: EngineRegistry
    private lateinit var pipeline: TranslationPipeline
    private lateinit var locals: LocalEngines
    private val detector = ScriptedDetector()
    private val cfg = TranslateConfig(Lang.JA, Lang.EN, EngineId.QWEN15_LOCAL)

    @Before fun setUp() {
        StudioFonts.init(context)
        root = File(context.filesDir, "pipeline-test").apply { deleteRecursively(); mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        val settings = SettingsRepository(MemoryDataStore())
        val keys = SecureKeyStore(MemoryDataStore(), Plain)
        val http = HttpEngineSupport(OkHttpClient(), Json { ignoreUnknownKeys = true }, httpsOnly = false)
        locals = LocalEngines(context, ModelStores(context, SystemDownloads(context)))
        registry = EngineRegistry(
            locals, GeminiEngine(http, keys, settings), com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine(http, keys, settings),
            DeepLEngine(http, keys),
            GoogleTranslateEngine(), OpenRouterEngine(http, keys, settings), keys, settings,
        )
        cache = PatchCache(File(root, "patches"))
        privateCache = PatchCache(File(root, "patches-private"))
        glossary = GlossaryRepository(db)
        pipeline = TranslationPipeline(
            context, detector, RegionRenderer(TextEraser(), PatchEncoder()),
            BatchingTranslator(registry, SfxDictionary(context), SfxCacheRepository(db)),
            cache, privateCache, glossary, registry, StageGates(),
        )
        useRunner(EchoRunner())
    }

    @After fun tearDown() {
        db.close()
        scope.cancel()
        root.deleteRecursively()
    }

    private fun useRunner(r: LlmRunner) { locals[LocalModel.QWEN15].runnerFactory = { r } }

    // ---- fixtures --------------------------------------------------------------------------------------------

    /** A grey page with one white balloon holding dark "lettering" (blocks: the detector is scripted). */
    private fun page(w: Int = 800, h: Int = 1200): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(170, 170, 170))
        val c = Canvas(this)
        c.drawOval(200f, 380f, 600f, 720f, Paint().apply { color = Color.WHITE; isAntiAlias = true })
        val ink = Paint().apply { color = Color.BLACK }
        for (row in 0 until 3) for (k in 0 until 8) c.drawRect(270f + k * 32, 500f + row * 34, 292f + k * 32, 524f + row * 34, ink)
    }

    /**
     * A page of busy art with one large burst of lettering: the classifier reads a region as a sound effect only when
     * the ring around it is not flat, which is exactly the art a real sound effect is drawn on.
     */
    private fun sfxPage(w: Int = 800, h: Int = 1200): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this)
        val dark = Paint().apply { color = Color.rgb(20, 20, 20) }
        val light = Paint().apply { color = Color.rgb(235, 235, 235) }
        for (y in 0 until h step 8) for (x in 0 until w step 8) {
            c.drawRect(x.toFloat(), y.toFloat(), (x + 8).toFloat(), (y + 8).toFloat(), if ((x / 8 + y / 8) % 2 == 0) dark else light)
        }
    }

    private val textBox = IntRect(262, 492, 534, 602)
    private val balloon = IntRect(200, 380, 600, 720)

    private class ScriptedDetector : TextDetector {
        var calls = 0
        var text = "kou otsu hei"
        /** Scripts one large sound effect instead of the balloon: the reader must leave it as drawn. */
        var sfx = false
        /** What the sound effect says: one character is short, two are enough to ask about. */
        var sfxText = "ドン"
        override suspend fun detect(bitmap: Bitmap, lang: Lang): List<TextLine> = error("the pipeline asks for whole pages")
        override suspend fun detectPage(bitmap: Bitmap, lang: Lang): PageDetection {
            calls++
            // Boxes in the detector's own (possibly scaled) pixels: scale from the 800 px page.
            val s = bitmap.width / 800f
            fun sc(r: IntRect) = IntRect((r.left * s).toInt(), (r.top * s).toInt(), (r.right * s).toInt(), (r.bottom * s).toInt())
            if (sfx) return PageDetection(
                lines = listOf(TextLine(sc(sfxBox), sfxText)),
                boxes = listOf(TextBox(sc(sfxBox), BoxKind.TEXT_FREE, 0.9f)),
            )
            return PageDetection(
                lines = listOf(TextLine(sc(IntRect(262, 492, 534, 602)), text)),
                boxes = listOf(TextBox(sc(IntRect(200, 380, 600, 720)), BoxKind.BUBBLE, 0.9f), TextBox(sc(IntRect(262, 492, 534, 602)), BoxKind.TEXT_BUBBLE, 0.9f)),
            )
        }
        override suspend fun warmUp(lang: Lang) = Unit
        override fun close() = Unit
    }

    /** Answers every numbered line with `n: T:<text>`; [calls] counts translations, not the model's warm-up. */
    private class EchoRunner : LlmRunner {
        var calls = 0
        private val item = Regex("(?m)^(\\d+): (?:\\(SFX\\) )?(.*)$")
        override suspend fun complete(prompt: ChatPrompt): String {
            if (prompt.user == WARM_UP) return "OK"
            calls++
            return item.findAll(prompt.user).joinToString("\n") { m -> "${m.groupValues[1]}: T:${m.groupValues[2]}" }
        }
    }

    /** Answers like [EchoRunner], but takes longer than a short watchdog cap to do it. */
    private class SlowRunner(private val delayMs: Long = 900) : LlmRunner {
        private val item = Regex("(?m)^(\\d+): (?:\\(SFX\\) )?(.*)$")
        override suspend fun complete(prompt: ChatPrompt): String {
            if (prompt.user == WARM_UP) return "OK"
            delay(delayMs)
            return item.findAll(prompt.user).joinToString("\n") { m -> "${m.groupValues[1]}: T:${m.groupValues[2]}" }
        }
    }

    /** Answers like [EchoRunner], after a wait the provider itself asked for, longer than a short watchdog cap. */
    private class ProviderWaitRunner(private val waitMs: Long = 900) : LlmRunner {
        private val item = Regex("(?m)^(\\d+): (?:\\(SFX\\) )?(.*)$")
        override suspend fun complete(prompt: ChatPrompt): String {
            if (prompt.user == WARM_UP) return "OK"
            com.smnexstudio.panelglass.core.engine.ProviderWait.during(waitMs)
            return item.findAll(prompt.user).joinToString("\n") { m -> "${m.groupValues[1]}: T:${m.groupValues[2]}" }
        }
    }

    private class HangingRunner : LlmRunner {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        override suspend fun complete(prompt: ChatPrompt): String {
            if (prompt.user == WARM_UP) return "OK"
            started.complete(Unit)
            try { awaitCancellation() } catch (e: CancellationException) { cancelled.complete(Unit); throw e }
        }
    }

    private suspend fun run(
        bmp: Bitmap = page(), c: TranslateConfig = cfg, roi: RegionOfInterest? = null, bypass: Boolean = false,
        privatePage: Boolean = false,
        /** The pipeline to run on: the suite's own, or one built with a store that fails. */
        p: TranslationPipeline = pipeline,
    ): Pair<Result<com.smnexstudio.panelglass.core.model.PageResult>, List<Patch>> {
        val patches = mutableListOf<Patch>()
        val r = p.translate(ImageSource.Native(bmp), c, imageId = "img", roi = roi, bypassCache = bypass, privatePage = privatePage) { patches += it }
        return r to patches
    }

    /** Every file in one of the two stores, so a test can say which store a page landed in. */
    private fun filesIn(dir: String): List<File> = File(root, dir).walkTopDown().filter { it.isFile }.toList()

    /** How many rows the shared sound-effect table holds for the one word on [sfxPage]. */
    private suspend fun sfxRows(): Int =
        db.sfxCache().getAll(listOf(SfxCacheEntry.keyOf(TextNorm.sfxKey("ドン"), cfg.src, cfg.tgt))).size

    /**
     * The patch cache is written in the background after an image (WEBP encoding): wait for it, a condition and not a
     * sleep, with room for a machine busy running every module's tests.
     */
    private suspend fun awaitCached() = withTimeout(30_000) {
        // The key the pipeline itself published. The font, the glossary digest, how the page is drawn and the engine's
        // own profile all take part, so a key built here would be a second implementation of the same rule: it drifts
        // in silence and the wait below times out instead of failing on the thing it was meant to assert.
        pipeline.awaitCacheWrites()
        val key = pipeline.lastCacheKey ?: error("the pipeline wrote no page to the cache")
        check(cache.get(key) != null || privateCache.get(key) != null) {
            "the pipeline wrote $key and neither cache holds it"
        }
    }

    // ---- tests -----------------------------------------------------------------------------------------------

    @Test fun aPageIsDetectedTranslatedAndRenderedToPatches() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val (r, patches) = run()
        val page = r.getOrThrow()
        assertEquals(1, page.regionCount)
        assertFalse(page.fromCache)
        assertTrue("a patch was drawn", patches.isNotEmpty())
        assertEquals(page.patchCount, patches.size)
        patches.forEach { p -> assertTrue(p.xPct >= 0f && p.yPct >= 0f && p.xPct + p.wPct <= 100.01f && p.yPct + p.hPct <= 100.01f) }
        assertEquals(listOf("kou otsu hei" to "T:kou otsu hei"), page.contextPairs.map { it.source to it.translation })
        assertEquals(1, runner.calls)
        assertEquals(1, detector.calls)
    }

    /**
     * A bubble too short to be worth a request is left exactly as the page drew it, and nothing is sent for it.
     *
     * Marwan's rule: one or two characters, or a bubble with no letter in it at all, is not a question worth paying
     * for. This is the reader's own path through [TextRegion.tooShortToAsk].
     */
    @Test fun aBubbleTooShortToAskIsNeverSent() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        detector.text = "ab"
        val (r, patches) = run()
        val page = r.getOrThrow()
        assertEquals("a request went out for a two-character bubble", 0, runner.calls)
        assertEquals("a bubble too short to ask about was drawn over", 0, page.patchCount)
        assertTrue("a bubble too short to ask about was patched", patches.isEmpty())
        assertEquals("the bubble stopped being a bubble", 1, page.regionCount)
    }

    /** Three characters is the first length that is asked about, and it is asked about once. */
    @Test fun aThreeCharacterBubbleIsAsked() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        detector.text = "abc"
        val (_, patches) = run()
        assertEquals("a three-character bubble was not asked about", 1, runner.calls)
        assertTrue("a three-character bubble was not drawn over", patches.isNotEmpty())
    }

    /**
     * The rule itself, on the shapes a bubble comes in: what counts is the characters that are not spaces, and a bubble
     * with no letter in it is short however long it runs.
     */
    @Test fun theShortBubbleRuleCountsCharactersAndWantsALetter() {
        fun region(text: String) = TextRegion(bbox = IntRect(0, 0, 10, 10), kind = RegionKind.ENCLOSED, text = text)
        assertTrue("one character was asked about", region("a").tooShortToAsk())
        assertTrue("two characters were asked about", region("ab").tooShortToAsk())
        assertTrue("a bubble of spaces only was asked about", region("   ").tooShortToAsk())
        assertTrue("digits and symbols alone were asked about", region("12:34").tooShortToAsk())
        assertTrue("symbols alone were asked about", region("!!!").tooShortToAsk())
        assertFalse("three characters were not asked about", region("abc").tooShortToAsk())
        assertFalse("a padded three-character bubble was not asked about", region("  abc ").tooShortToAsk())
        assertFalse(
            "a bubble the engine reads from its picture was not asked about",
            TextRegion.unread(IntRect(0, 0, 10, 10), RegionKind.ENCLOSED).tooShortToAsk(),
        )
        fun effect(text: String) = TextRegion(bbox = IntRect(0, 0, 10, 10), kind = RegionKind.SFX, text = text)
        assertTrue("a one-character sound effect was asked about", effect("ド").tooShortToAsk())
        assertFalse("a two-character sound effect was not asked about", effect("ドン").tooShortToAsk())
    }

    @Test fun cacheNamesTheDrawnFaceBeforeAndAfterTheDownload() = runBlocking {
        val oldDir = StudioFonts.catalogueDir
        val oldRoleFonts = StudioFonts.roleFonts
        StudioFonts.catalogueDir = File(root, "fonts")
        StudioFonts.roleFonts = null
        try {
            val request = cfg.copy(tgt = Lang.AR, fontId = "cat:amiri")
            val font = requireNotNull(StudioFonts.entry(request.fontId)?.download) { "Missing pinned Amiri fixture in merged assets" }
            val before = pipeline.pageCacheKey("page", request, null)
            val defaults = pipeline.pageCacheKey("page", request.copy(fontId = null), null)
            assertEquals("missing requested face uses the actual fallback key", defaults, before)
            val installed = File(StudioFonts.catalogueDir, font.relativePath)
            installed.parentFile!!.mkdirs()
            // Model the repository's final (complete and loadable) file without downloading in a renderer test.
            context.assets.open("fonts/lalezar/Lalezar-Regular.ttf").use { input -> installed.outputStream().use { input.copyTo(it) } }
            java.io.RandomAccessFile(installed, "rw").use { it.setLength(font.size) }
            assertEquals(font.id, StudioFonts.resolveFace(font.id, Lang.AR, false, false, FontRole.DIALOGUE).entry.id)
            val after = pipeline.pageCacheKey("page", request, null)
            assertTrue("the installed font does not match the fallback cache key", before != after)
            installed.delete()
            assertEquals("a retained in-memory Typeface does not keep a deleted face selectable", before, pipeline.pageCacheKey("page", request, null))
        } finally {
            StudioFonts.catalogueDir = oldDir
            StudioFonts.roleFonts = oldRoleFonts
        }
    }

    /** Back-navigation is free: the same pixels again come from the patch cache, with no detection and no engine call. */
    @Test fun theSamePageAgainIsServedFromTheCacheWithoutTheEngine() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val bmp = page()
        val (first, firstPatches) = run(bmp)
        awaitCached()
        val (second, patches) = run(bmp)
        assertTrue(second.getOrThrow().fromCache)
        assertEquals(firstPatches.size, patches.size)
        assertEquals(first.getOrThrow().regionCount, second.getOrThrow().regionCount)
        assertEquals("no second engine call", 1, runner.calls)
        assertEquals("no second detection", 1, detector.calls)
    }

    /**
     * A page shown in a private window is written to the private store, never to the normal cache.
     *
     * The cache file is the page itself, so where it lands decides whether it outlives the window: an entry in the
     * normal cache is one the app keeps, and one in the private store is deleted whole when that window closes.
     */
    @Test fun aPrivatePageIsWrittenToThePrivateStoreAndNotTheNormalOne() = runBlocking<Unit> {
        val bmp = page()
        run(bmp, privatePage = true)
        pipeline.awaitCacheWrites()
        assertEquals("nothing of a private page in the normal cache", emptyList<File>(), filesIn("patches"))
        assertEquals("the page is in the private store", 1, filesIn("patches-private").size)
    }

    /** A private window still reads the normal cache: a page cached in an ordinary window leaks nothing back into it. */
    @Test fun aPrivatePageIsServedFromTheNormalCache() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val bmp = page()
        run(bmp); awaitCached()
        val (again, _) = run(bmp, privatePage = true)
        assertTrue("served from the cache the app already had", again.getOrThrow().fromCache)
        assertEquals("no second engine call", 1, runner.calls)
        assertEquals("a cache hit writes nothing to the private store", emptyList<File>(), filesIn("patches-private"))
    }

    /**
     * A private window leaves a sound effect as drawn even with Replace on: what the engine read off one would land in
     * the shared sfx table, which outlives the window.
     */
    @Test fun aPrivateWindowLeavesSoundEffectsAloneEvenWithReplaceOn() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        detector.sfx = true
        val (r, patches) = run(sfxPage(), c = cfg.copy(sfxMode = SfxMode.REPLACE), privatePage = true)
        val page = r.getOrThrow()
        assertEquals("the sound effect is still a region", 1, page.regionCount)
        assertEquals("the engine was asked about a sound effect", 0, runner.calls)
        assertTrue("a sound effect was drawn over", patches.isEmpty())
        assertTrue("a sound effect reached the page's context", page.contextPairs.isEmpty())
        assertEquals("a private page wrote to the shared sfx table", 0, sfxRows())
    }

    /**
     * A sound effect of one character is the shortest thing on a page and is left as drawn; two characters are enough
     * to be worth the call, which is the floor Marwan set for effects (a bubble's is three).
     */
    @Test fun aOneCharacterSoundEffectIsNeverSent() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        detector.sfx = true
        detector.sfxText = "ド"
        val (r, patches) = run(sfxPage(), c = cfg.copy(sfxMode = SfxMode.REPLACE))
        val page = r.getOrThrow()
        assertEquals("the sound effect is still a region", 1, page.regionCount)
        assertEquals("the engine was asked about a one-character sound effect", 0, runner.calls)
        assertTrue("a one-character sound effect was drawn over", patches.isEmpty())
    }

    /**
     * Outside a private window the setting decides: with Replace on the sound effect is translated like any other text
     * (by the bundled dictionary or the engine, whichever answers first), so it comes back as a translation.
     */
    @Test fun anOrdinaryWindowTranslatesSoundEffectsWhenTheSettingSaysSo() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        detector.sfx = true
        val (r, _) = run(sfxPage(), c = cfg.copy(sfxMode = SfxMode.REPLACE))
        val page = r.getOrThrow()
        assertEquals("the sound effect is still a region", 1, page.regionCount)
        assertEquals("the sound effect was left untranslated with Replace on", 1, page.contextPairs.size)
        assertTrue("no more than the one call it needs", runner.calls <= 1)
    }

    /**
     * A wipe that lands while a page is still being written drops that write.
     *
     * The page is encoded off the caller's thread, so the close can arrive first; a write prepared under the older
     * generation must not put a private page back on disk after its store was emptied.
     */
    @Test fun aWritePreparedBeforeAWipeNeverLandsAfterIt() = runBlocking<Unit> {
        val prepared = privateCache.generation()
        privateCache.clear()
        privateCache.put("prepared-before-the-wipe", CachedPage(800, 1200, 0, emptyList()), prepared)
        assertEquals("a private page came back after the wipe", emptyList<File>(), filesIn("patches-private"))
    }

    /** The other half of it: a write prepared after the wipe is an ordinary page of the new session and does land. */
    @Test fun aWritePreparedAfterTheWipeLands() = runBlocking<Unit> {
        privateCache.clear()
        privateCache.put("prepared-after-the-wipe", CachedPage(800, 1200, 0, emptyList()), privateCache.generation())
        assertEquals("a page of the new session was dropped", 1, filesIn("patches-private").size)
    }

    @Test fun reTranslateBypassesTheCache() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val bmp = page()
        run(bmp); awaitCached()
        val (again, _) = run(bmp, bypass = true)
        assertFalse(again.getOrThrow().fromCache)
        assertEquals(2, runner.calls)
    }

    /** An edited glossary or note must translate the page again, not serve the old patches. */
    @Test fun aGlossaryOrNotesChangeMissesTheCache() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val bmp = page()
        run(bmp); awaitCached()
        assertFalse(run(bmp, c = cfg.copy(notes = "Keep honorifics.")).first.getOrThrow().fromCache)
        assertFalse(run(bmp, c = cfg.copy(glossary = mapOf("kou" to "Kou"))).first.getOrThrow().fromCache)
        assertEquals(3, runner.calls)
    }

    @Test fun aHungEngineFailsItsImageWithTheWatchdog() = runBlocking<Unit> {
        val runner = HangingRunner().also { useRunner(it) }
        pipeline.stageTimeoutMs = 300
        val (r, patches) = run()
        val e = r.exceptionOrNull()
        assertTrue("got $e", e is EngineException)
        val f = (e as EngineException).failure
        assertTrue("got $f", f is EngineFailure.Unavailable && f.reason.startsWith("Watchdog: translate"))
        assertTrue(patches.isEmpty())
        withTimeout(5_000) { runner.cancelled.await() }
    }

    /**
     * A page waiting on the per-minute budget is not a page whose engine has stalled: the wait is the app's own and is
     * not charged against the cap, so a spent minute pauses the page instead of failing it.
     */
    @Test fun aBudgetWaitIsNotChargedAgainstTheWatchdog() = runBlocking<Unit> {
        useRunner(SlowRunner())
        pipeline.stageTimeoutMs = 300
        val real = pipeline.budgetWaiting
        pipeline.budgetWaiting = { true }
        try {
            val (r, patches) = run()
            assertTrue("a wait on the budget failed the page: ${r.exceptionOrNull()}", r.isSuccess)
            assertTrue("the page translated nothing while waiting", patches.isNotEmpty())
        } finally {
            pipeline.budgetWaiting = real
        }
    }

    /**
     * A wait the provider asked for is not a stall: a 429 with a Retry-After makes the engine sleep on the provider's own
     * number, and the watchdog leaves that time out of the cap instead of failing a page that was only obeying it.
     */
    @Test fun aProviderWaitIsNotChargedAgainstTheWatchdog() = runBlocking<Unit> {
        useRunner(ProviderWaitRunner())
        pipeline.stageTimeoutMs = 300
        val (r, patches) = run()
        assertTrue("a wait the provider asked for failed the page: ${r.exceptionOrNull()}", r.isSuccess)
        assertTrue("the page translated nothing while waiting", patches.isNotEmpty())
    }

    /**
     * The batch keeps the page it paid for, under the key it looks it up by: the second run of the same page costs
     * nothing, which is the reuse the cache was for.
     */
    @Test fun aPageAStudioRunTranslatedIsNotPaidForTwice() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val bmp = page()
        val regions = listOf(TextRegion(bbox = textBox, kind = RegionKind.ENCLOSED, text = "kou otsu hei"))

        val first = pipeline.translateRegions(bmp, regions, cfg)
        assertFalse("the first run came from a cache it had not written", first.fromCache)
        pipeline.awaitCacheWrites()
        val paid = runner.calls

        val second = pipeline.translateRegions(bmp, regions, cfg)
        assertTrue("the page a batch translated was paid for again", second.fromCache)
        assertEquals("the second run called the engine again", paid, runner.calls)
        assertEquals(first.translations, second.translations)
    }

    /**
     * A page keeps its translation when the chapter gains a page before it.
     *
     * The entry is keyed by the page's own pixels, not by its place in the chapter: a page the insertion moves along is
     * the same entry, so the chapter pays for the new page and for nothing else. A key that carried the page's index
     * would lose every translation behind the insertion.
     */
    @Test fun anInsertedPageCostsOneTranslationAndNotTheChapter() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val regions = listOf(TextRegion(bbox = textBox, kind = RegionKind.ENCLOSED, text = "kou otsu hei"))
        // Three pages, told apart by one pixel each: the same page is the same pixels whenever the chapter shows it.
        val first = page().apply { setPixel(0, 0, 0xFF101010.toInt()) }
        val second = page().apply { setPixel(0, 0, 0xFF202020.toInt()) }
        val inserted = page().apply { setPixel(0, 0, 0xFF303030.toInt()) }

        // The chapter as it was: two pages, both translated.
        assertFalse("the first page came from a cache it had not written", pipeline.translateRegions(first, regions, cfg).fromCache)
        assertFalse("the second page came from a cache it had not written", pipeline.translateRegions(second, regions, cfg).fromCache)
        pipeline.awaitCacheWrites()
        val paid = runner.calls

        // The chapter now: a new page in front, the same two pages behind it at their new places.
        assertFalse("the new page is the one that pays", pipeline.translateRegions(inserted, regions, cfg).fromCache)
        assertEquals("more than the new page called the engine", paid + 1, runner.calls)
        pipeline.awaitCacheWrites()
        assertTrue("the page behind the insertion lost its translation", pipeline.translateRegions(first, regions, cfg).fromCache)
        assertTrue("the page behind the insertion lost its translation", pipeline.translateRegions(second, regions, cfg).fromCache)
        assertEquals("a page behind the insertion was paid for again", paid + 1, runner.calls)
    }

    /**
     * A page with one bubble too short to ask about is still a page the cache can answer.
     *
     * The short bubble is answered with null - leave it as drawn - so the rest of the page is not paid for a second
     * time. Before, the skipped region had no reading, the entry could never match, and every run of a mixed page paid
     * for its long bubbles again.
     */
    @Test fun aMixedPageIsServedFromTheCacheWithoutPayingAgain() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val bmp = page()
        val short = TextRegion(bbox = IntRect(200, 100, 300, 160), kind = RegionKind.ENCLOSED, text = "ab")
        val long = TextRegion(bbox = textBox, kind = RegionKind.ENCLOSED, text = "kou otsu hei")
        val regions = listOf(short, long)

        val first = pipeline.translateRegions(bmp, regions, cfg)
        assertFalse("the first run came from a cache it had not written", first.fromCache)
        assertNull("a bubble too short to ask about was translated", first.translations[0])
        pipeline.awaitCacheWrites()
        val paid = runner.calls

        val second = pipeline.translateRegions(bmp, regions, cfg)
        assertTrue("a mixed page was paid for again", second.fromCache)
        assertEquals("the second run called the engine again", paid, runner.calls)
        assertNull("the cached page put text on a bubble the rule leaves as drawn", second.translations[0])
        assertEquals("the long bubble came back different", first.translations[1], second.translations[1])
    }

    /**
     * And what the batch keeps is readings, not a drawn page: the reader must translate the page rather than serve an
     * entry whose patches it does not have.
     */
    @Test fun aReadingsOnlyEntryIsNotServedToTheReaderAsADrawnPage() = runBlocking<Unit> {
        useRunner(EchoRunner())
        val bmp = page()
        pipeline.translateRegions(bmp, listOf(TextRegion(bbox = textBox, kind = RegionKind.ENCLOSED, text = "kou otsu hei")), cfg)
        pipeline.awaitCacheWrites()

        val (r, patches) = run(bmp)
        assertFalse("the reader served a page it had no patches for", r.getOrThrow().fromCache)
        assertTrue("the reader drew nothing", patches.isNotEmpty())
    }

    /**
     * Another surface's wait is not this page's. A Studio batch waiting on the provider must not give time back to a
     * reader page that has genuinely stalled - and the exemption used to be one global count, so it did.
     */
    @Test fun anotherSurfacesWaitDoesNotFreezeTheReader() = runBlocking<Unit> {
        useRunner(SlowRunner())
        pipeline.stageTimeoutMs = 300
        val elsewhere = launch { com.smnexstudio.panelglass.core.engine.ProviderWait.during(3_000) }
        try {
            val (r, _) = run()
            val e = r.exceptionOrNull()
            assertTrue("got $e", e is EngineException)
            val f = (e as EngineException).failure
            assertTrue("a stall was excused by another coroutine's wait: $f", f is EngineFailure.Unavailable && f.reason.startsWith("Watchdog: translate"))
        } finally {
            elsewhere.cancel()
        }
    }

    /** And the cap still bites: the same slow call, with nothing waiting, fails as it always did. */
    @Test fun theSameSlowCallWithoutAWaitStillFails() = runBlocking<Unit> {
        useRunner(SlowRunner())
        pipeline.stageTimeoutMs = 300
        val (r, _) = run()
        val e = r.exceptionOrNull()
        assertTrue("got $e", e is EngineException)
        val f = (e as EngineException).failure
        assertTrue("got $f", f is EngineFailure.Unavailable && f.reason.startsWith("Watchdog: translate"))
    }

    @Test fun aBrokenEngineIsATypedFailureNotACrash() = runBlocking<Unit> {
        useRunner(object : LlmRunner {
            override suspend fun complete(prompt: ChatPrompt): String = if (prompt.user == WARM_UP) "OK" else throw IllegalStateException("runtime died")
        })
        val e = run().first.exceptionOrNull()
        assertTrue("got $e", e is EngineException)
    }

    /** Stop: cancelling the caller cancels the generation and returns nothing. */
    @Test fun cancellingTheCallerCancelsTheGeneration() = runBlocking<Unit> {
        val runner = HangingRunner().also { useRunner(it) }
        val job = async(Dispatchers.Default) { run() }
        withTimeout(10_000) { runner.started.await() }
        job.cancel()
        withTimeout(5_000) { runner.cancelled.await() }
        assertTrue(job.isCancelled)
    }

    @Test fun aSnapshotTooSmallIsSkippedBeforeDetection() = runBlocking<Unit> {
        val (r, _) = run(Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888))
        assertEquals(SkipReason.TOO_SMALL, r.getOrThrow().skippedReason)
        assertEquals(0, detector.calls)
    }

    /** Text under a page control (or outside the page's images) is not translated: no engine call. */
    @Test fun nothingInTheRegionOfInterestMeansNoEngineCall() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val (r, patches) = run(roi = RegionOfInterest(exclude = listOf(balloon)))
        assertEquals(SkipReason.NO_REGIONS, r.getOrThrow().skippedReason)
        assertTrue(patches.isEmpty())
        assertEquals(0, runner.calls)
    }

    /** An area an earlier capture already translated is not read or translated again. */
    @Test fun anAreaAlreadyTranslatedIsNotTranslatedAgain() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val (r, _) = run(roi = RegionOfInterest(done = listOf(balloon)))
        assertEquals(SkipReason.NO_REGIONS, r.getOrThrow().skippedReason)
        assertEquals(0, runner.calls)
        assertTrue(textBox.area > 0)
    }

    /**
     * A second viewport can start before the last one finished, so two runs of one page share a cache key and both
     * write it. Both must return their patches and the page must end up cached: a write lost to the second run is a
     * page translated again every time the reader scrolls back to it.
     */
    @Test fun twoRunsOfOnePageAtOnceBothFinishAndThePageIsCached() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        val bmp = page()
        val first = async(Dispatchers.Default) { run(bmp) }
        val second = async(Dispatchers.Default) { run(bmp) }
        val (ra, pa) = first.await()
        val (rb, pb) = second.await()
        assertTrue("the first run failed: ${ra.exceptionOrNull()}", ra.isSuccess)
        assertTrue("the second run failed: ${rb.exceptionOrNull()}", rb.isSuccess)
        assertTrue("both runs drew their patches", pa.isNotEmpty() && pb.isNotEmpty())
        assertEquals("both runs saw the same page", ra.getOrThrow().regionCount, rb.getOrThrow().regionCount)
        assertTrue("the engine answered at least one of them", runner.calls >= 1)
        // The key the pipeline writes under is present: neither run's write was dropped.
        awaitCached()
    }

    /**
     * A page whose cache write fails still reaches the reader with its patches, and nothing is cached: the next call
     * translates again rather than serving a page that was never written. This is the consequence of the encoder
     * refusing a page, and of a process dying between the draw and the write.
     */
    @Test fun aPageWhoseCacheWriteFailsIsStillReturnedAndIsNotCached() = runBlocking<Unit> {
        val runner = EchoRunner().also { useRunner(it) }
        // "blocked" is a regular file, so the folder beneath it can never be created and every write into it fails.
        val blocked = File(root, "blocked").apply { writeText("not a directory") }
        val broken = PatchCache(File(blocked, "patches"))
        val p = TranslationPipeline(
            context, detector, RegionRenderer(TextEraser(), PatchEncoder()),
            BatchingTranslator(registry, SfxDictionary(context), SfxCacheRepository(db)),
            broken, broken, glossary, registry, StageGates(),
        )
        val bmp = page()
        val (r1, patches) = run(bmp, p = p)
        assertTrue("a failed cache write must not fail the page: ${r1.exceptionOrNull()}", r1.isSuccess)
        assertTrue("the patches still reached the reader", patches.isNotEmpty())
        p.awaitCacheWrites()
        assertEquals("nothing was cached", emptyList<File>(), filesIn("blocked/patches"))
        val (r2, _) = run(bmp, p = p)
        assertFalse("a page that was never written must not come back as cached", r2.getOrThrow().fromCache)
        assertEquals("the engine was asked twice", 2, runner.calls)
    }

    private companion object {
        /** The one burst of lettering on [sfxPage]: large, so the classifier can read it as a sound effect. */
        val sfxBox = IntRect(250, 450, 550, 750)

        /** The user turn of LocalLlmEngine.warmUp's one-time prompt. */
        const val WARM_UP = "OK"
    }

    private object Plain : BlobCrypto {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(blob: String) = blob.reversed()
    }
}
