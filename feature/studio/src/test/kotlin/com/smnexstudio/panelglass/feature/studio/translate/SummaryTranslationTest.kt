package com.smnexstudio.panelglass.feature.studio.translate

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.engine.TranslationEngine
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Translating a series summary with the engine a page would use.
 *
 * A summary is the one piece of text the app translates that belongs to no page, and the failure that matters is a
 * summary that comes back untranslated or in the wrong language while looking translated: it answers with a failure
 * instead, which the screen words as its own state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SummaryTranslationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository
    private lateinit var root: File
    private val settings = SettingsRepository(MemoryDataStore())

    /** What the scripted engine answers, and the request it was handed. */
    private var answer: (String) -> String = { "AR($it)" }
    private var failure: EngineFailure? = null
    private var seen: TranslateRequest? = null

    private val resolver = object : EngineResolver {
        override suspend fun resolveSelected() = error("the Studio resolves the engine it was given")
        override suspend fun resolve(id: EngineId): EngineResolution = failure?.let { EngineResolution.Failed(it) }
            ?: EngineResolution.Ready(object : TranslationEngine {
                override val id = id
                override val acceptsImages = false
                override suspend fun translate(req: TranslateRequest): List<TranslatedItem> {
                    seen = req
                    return req.items.map { TranslatedItem(it.i, answer(it.text)) }
                }
            })
    }

    @Before fun setUp() {
        db = androidx.room.Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "summary-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    /**
     * The stages and the loader are never reached by a summary: it has no image to read and no page to save. They are
     * here because the translator needs them, and a call into either would be a defect this test should fail on.
     */
    private object UnusedLoader : PageLoader {
        override fun load(file: File, budgetPixels: Int): LoadedPage? = error("a summary has no page to load")
    }

    private object UnusedStages : StudioStages {
        override suspend fun detect(bitmap: android.graphics.Bitmap, cfg: com.smnexstudio.panelglass.core.model.TranslateConfig) =
            error("a summary has no page to detect")
        override suspend fun translate(
            bitmap: android.graphics.Bitmap,
            regions: List<com.smnexstudio.panelglass.core.model.TextRegion>,
            cfg: com.smnexstudio.panelglass.core.model.TranslateConfig,
            prior: List<com.smnexstudio.panelglass.core.model.ContextPair>,
            chapterId: Long?,
        ) = error("a summary has no page to translate")
        override suspend fun read(
            bitmap: android.graphics.Bitmap,
            rect: com.smnexstudio.panelglass.core.model.IntRect,
            cfg: com.smnexstudio.panelglass.core.model.TranslateConfig,
            kind: com.smnexstudio.panelglass.core.model.RegionKind,
        ) = error("a summary is text already, nothing to read")
        override fun clean(
            bitmap: android.graphics.Bitmap,
            bubbles: List<com.smnexstudio.panelglass.core.model.Bubble>,
            strokes: List<com.smnexstudio.panelglass.core.model.BrushStroke>,
        ): android.graphics.Bitmap = error("a summary has no page to clean")
    }

    private fun translator() = StudioTranslator(repo, UnusedStages, UnusedLoader, resolver, settings)

    private suspend fun manga(): Long = repo.import(
        ImportTarget.NewManga(Manga(title = "Solo Leveling", srcLang = Lang.KO, tgtLang = Lang.AR), Chapter(mangaId = 0)),
        emptyList(),
    )

    @Test fun theSummaryGoesToTheAppsOwnEngineInTheSeriesOwnLanguages() = runBlocking<Unit> {
        val id = manga()
        val out = translator().translateText("  Sung Jinwoo was the weakest hunter.  ", id, Lang.AR)
        assertEquals("the engine's words are what the screen gets", "AR(Sung Jinwoo was the weakest hunter.)", out.getOrNull())
        val request = seen
        assertEquals("the series' own source language is what it is translated from", Lang.KO, request?.src)
        assertEquals("and the language the button asks for is the target", Lang.AR, request?.tgt)
        assertEquals("one item, the summary, trimmed", 1, request?.items?.size)
    }

    @Test fun anEngineThatCannotBeUsedAnswersAFailureRatherThanTheOriginalText() = runBlocking<Unit> {
        val id = manga()
        failure = EngineFailure.MissingKey(EngineId.GEMINI)
        val out = translator().translateText("Sung Jinwoo was the weakest hunter.", id, Lang.AR)
        assertTrue("a refused engine is a failure, never a summary that looks translated", out.isFailure)
    }

    @Test fun anEngineThatAnswersWithNothingIsAFailureToo() = runBlocking<Unit> {
        val id = manga()
        answer = { "   " }
        assertTrue("an empty reply is not a translation", translator().translateText("Sung Jinwoo.", id, Lang.AR).isFailure)
    }

    @Test fun anEmptySummaryIsNotSentToTheEngineAtAll() = runBlocking<Unit> {
        val id = manga()
        assertTrue(translator().translateText("   ", id, Lang.AR).isFailure)
        assertEquals("nothing was asked of the engine", null, seen)
    }
}
