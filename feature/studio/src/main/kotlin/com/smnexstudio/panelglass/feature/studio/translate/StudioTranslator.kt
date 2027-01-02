package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.render.BalloonFit
import com.smnexstudio.panelglass.core.render.CleanTiming
import com.smnexstudio.panelglass.core.render.PageCleaner
import com.smnexstudio.panelglass.core.ocr.UnreadableCrops
import com.smnexstudio.panelglass.core.ocr.seam.SeamBandGeometry
import com.smnexstudio.panelglass.core.ocr.seam.bandLeftOn
import com.smnexstudio.panelglass.core.ocr.seam.SeamCanvas
import com.smnexstudio.panelglass.core.ocr.seam.SeamChapterPlan
import com.smnexstudio.panelglass.core.ocr.seam.SeamConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnership
import com.smnexstudio.panelglass.core.ocr.seam.SeamOwnershipConfig
import com.smnexstudio.panelglass.core.ocr.seam.SeamPage
import com.smnexstudio.panelglass.core.ocr.seam.SeamAmbiguity
import com.smnexstudio.panelglass.core.ocr.seam.SeamPageWork
import com.smnexstudio.panelglass.core.ocr.seam.SeamPatch
import com.smnexstudio.panelglass.core.ocr.seam.splitAtSeam
import com.smnexstudio.panelglass.core.ocr.seam.bandCrop
import com.smnexstudio.panelglass.core.ocr.seam.fillColourInArgb
import com.smnexstudio.panelglass.core.ocr.seam.planChapterSeams
import com.smnexstudio.panelglass.core.ocr.seam.unitGeometryOf
import com.smnexstudio.panelglass.core.model.sameJoin
import com.smnexstudio.panelglass.core.ocr.seam.withSeamPair
import com.smnexstudio.panelglass.core.pipeline.DetectorSeamTextSource
import com.smnexstudio.panelglass.core.pipeline.SeamScanStage
import com.smnexstudio.panelglass.core.engine.Reading
import com.smnexstudio.panelglass.core.engine.SeamJob
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.SeamLayer
import com.smnexstudio.panelglass.core.data.studio.SeamLayerRole
import com.smnexstudio.panelglass.core.data.studio.SeamLayers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.model.BrushMode
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.GlyphMask
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.ModelLadder
import com.smnexstudio.panelglass.core.model.NetworkKind
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.RoleFonts
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.SfxEditMode
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.render.SfxRenderer
import com.smnexstudio.panelglass.feature.studio.StorageSpace
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.LegacyTranslations
import com.smnexstudio.panelglass.core.model.TranslationOwner
import com.smnexstudio.panelglass.core.model.TextLine
import com.smnexstudio.panelglass.core.model.TextRegion
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslateConfig
import android.os.Process
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

enum class RunPhase { QUEUED, READING, TRANSLATING, CLEANING, DONE, FAILED, CANCELLED }

/** Where a chapter's run is: its phase, pages done of those the phase has to do, and what stopped it. */
data class ChapterRun(
    val chapterId: Long,
    val phase: RunPhase,
    val done: Int = 0,
    val total: Int = 0,
    val failure: EngineFailure? = null,
    /** Pages left untranslated by failures that did not stop the run (a timeout, an unreadable reply). */
    val failedPages: Int = 0,
    /** Why the run is waiting before its next page ([RunGate]); null while it works. */
    val paused: PauseReason? = null,
    /** Pages of work this run has finished: read, translated or cleaned, each counted once. */
    val workPages: Int = 0,
    /** How long those pages took, in milliseconds, with the pauses around them taken out: the batch's estimate. */
    val workMs: Long = 0,
    /** True when the batch runner owns pause and resume for this chapter. */
    val batchOwned: Boolean = false,
    /** Pages this run answered from the translated-pages cache instead of paying the engine for them. */
    val cachedPages: Int = 0,
    /** A remaining-page action owns only these pages. Null is a chapter or batch run. */
    val targetPageIds: Set<Long>? = null,
    /** The pages of this pass the engine could not translate: written out as the source had them. */
    val failedPageIds: Set<Long> = emptySet(),
) {
    val active: Boolean get() = phase == RunPhase.QUEUED || phase == RunPhase.READING || phase == RunPhase.TRANSLATING ||
        phase == RunPhase.CLEANING
}

/** Told when a chapter run starts, so it can be kept alive while the app is in the background ([StudioRunService]). */
fun interface RunHost {
    fun started(chapterId: Long)

    companion object {
        val NONE = RunHost { }
    }
}

/**
 * Reads and translates chapters in the background, one chapter at a time (one page decoded, one model in memory).
 * A run goes stage by stage: every page is read first (detector + OCR), then every page translated in order, each
 * page's bubbles and stages saved the moment it is done. Run again, it starts from the first page missing a stage, so
 * a cancelled run or a killed app loses at most the page in progress.
 *
 * The engine is the one selected in Settings. One that cannot be used (no key, no model, a missing language pack)
 * stops the run with that failure, for the UI to act on; the engine is never switched.
 */
@Singleton
class StudioTranslator @Inject constructor(
    private val repo: StudioRepository,
    private val stages: StudioStages,
    private val loader: PageLoader,
    private val resolver: EngineResolver,
    private val settings: SettingsRepository,
) {
    /**
     * App-wide: a run outlives the screen that started it. Its own thread runs at background priority, so what the
     * user is doing (in this app or another) comes first. Tests run [run] directly.
     */
    private val scope = CoroutineScope(SupervisorJob() + RUN_DISPATCHER)

    /** Where a run waits between pages, and who keeps it alive; bound by Hilt, open and nobody in tests. */
    internal var gate: RunGate = RunGate.OPEN

    /**
     * What became of every unit this run met, one count per kind.
     *
     * Measurement only: nothing that decides anything reads it. A test turns it off and runs the same page to pin that.
     */
    internal val exposure = SeamExposure()
    private var host: RunHost = RunHost.NONE

    /**
     * The wait between two pages of a batch (Settings › Studio), in seconds. A cancellable delay, so a cancel lands
     * during the pause as it does anywhere else in a run; a test swaps in its own to count the pauses instead of
     * sitting through them.
     */
    internal var pageGap: suspend (Int) -> Unit = { seconds -> delay(seconds * 1000L) }

    /** The clock a page's work is timed with; a test moves it by hand instead of waiting for real seconds. */
    internal var now: () -> Long = System::currentTimeMillis

    @Inject fun bindRun(gate: RunGate, host: RunHost) {
        this.gate = gate
        this.host = host
    }
    private val one = Mutex()

    /**
     * The boundaries this process has already decided, so a chapter run again over the same files does not read them.
     *
     * Keyed on what can change a boundary's answer: both files as the disk reports them (path, size, modified), the two
     * configs it was decided under, and the language the text was read in. Nothing on disk, nothing to migrate - the
     * process ends and it is gone, which is exactly as long as it is trusted. It is cleared wholesale when it grows past
     * a chapter's worth of boundaries.
     */
    private val seamScanCache = HashMap<String, List<SeamScanStage.SeamHit>>()
    private val jobs = ConcurrentHashMap<Long, Job>()

    /**
     * Chapters whose run was cancelled. A cancel only lands at the run's next suspension point, so the page it was in
     * can still report a phase afterwards; nothing it says may put the card back to "working" once the user stopped
     * it. A new run ([RunPhase.QUEUED]) clears the mark.
     */
    private val cancelled: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val _runs = MutableStateFlow<Map<Long, ChapterRun>>(emptyMap())
    val runs: StateFlow<Map<Long, ChapterRun>> = _runs.asStateFlow()

    /**
     * Reads and translates what [chapterId] is missing; [redo] reads and translates every page again (Translate
     * again), by first taking every page's stages off ([run]), so a redo cut short carries on as one.
     *
     * [batch] says the run is one chapter of a batch, which is the only kind that takes the pause between pages he set
     * on Settings › Studio: a chapter he started himself is never held.
     */
    fun start(
        chapterId: Long, redo: Boolean = false, batch: Boolean = false, legacyChoice: LegacyTranslations? = null,
        seams: Boolean? = null,
    ) = enqueue(chapterId, redo, batch, legacyChoice, requestedPageIds = null, seams = seams)

    /** The chapter card's Continue action. An empty or stale selection must never expand to a chapter run. */
    fun startRemainingPages(chapterId: Long, pageIds: Set<Long>) {
        if (pageIds.isEmpty()) return
        enqueue(chapterId, redo = false, batch = false, legacyChoice = null, requestedPageIds = pageIds.toSet())
    }

    /**
     * A selection run as one chapter of a batch: the same pages-only rule as [startRemainingPages], but the batch owns
     * it, so it keeps the run service, the notification and the progress - and the batch is what writes a finished
     * chapter out. An empty selection never expands to a chapter run.
     */
    fun startPages(chapterId: Long, pageIds: Set<Long>, seams: Boolean? = null) {
        if (pageIds.isEmpty()) return
        enqueue(chapterId, redo = false, batch = true, legacyChoice = null, requestedPageIds = pageIds.toSet(), seams = seams)
    }

    private fun enqueue(
        chapterId: Long, redo: Boolean, batch: Boolean, legacyChoice: LegacyTranslations?, requestedPageIds: Set<Long>?,
        seams: Boolean? = null,
    ) {
        if (jobs[chapterId]?.isActive == true) return
        // A chapter he starts by hand is never held by a pause left over from an earlier run. A batch's pause is the
        // batch's, not this run's: clearing it here dropped a pause he set at the moment one chapter ended, and the
        // batch went on through the next chapter as though he had never pressed it.
        if (!batch) gate.setOwnPaused(false)
        set(ChapterRun(chapterId, RunPhase.QUEUED, batchOwned = batch, targetPageIds = requestedPageIds))
        host.started(chapterId)
        jobs[chapterId] = scope.launch {
            try {
                // How long this chapter stood in the queue before it got the one run slot, and nothing else. A card that
                // says "waiting its turn" with nothing on the screen behind it has no other evidence: the run's own log
                // starts when the run does, so the wait is invisible in it. This is the line that makes the next one
                // answerable - it names the wait, and the line before it in the log names what was still going.
                val queuedAt = System.currentTimeMillis()
                one.withLock {
                    val waited = System.currentTimeMillis() - queuedAt
                    if (waited >= 250) Log.i(TAG, "chapter $chapterId waited ${waited}ms for the one run slot")
                    // Remembered once this run actually holds the one run slot, and not before: a chapter still waiting
                    // behind another used to write its id first, and the run that finished ahead of it cleared the
                    // record, so a kill during this chapter offered nothing to carry on. A run the system stopped (the
                    // app killed, which skips `finally`) is the one that leaves it behind.
                    // A page request cannot be recovered from a chapter id alone. Do not turn it into a chapter run
                    // if the process dies; the unfinished page rows will still be there to select again.
                    if (requestedPageIds == null) settings.setStudioRunChapter(chapterId)
                    run(chapterId, redo, batch, legacyChoice, requestedPageIds, seams)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Whatever a page threw that no [EngineFailure] describes (the storage filled up, a bitmap would not
                // fit, a model failed natively) ends this chapter's run and says so. It never reaches the thread's own
                // handler, which would take the app down and leave the card saying "working" with nothing behind it.
                Log.w(TAG, "chapter $chapterId stopped by an unexpected error", t)
                set(ChapterRun(chapterId, RunPhase.FAILED, failure = unexpected(engineForMessage(), t), targetPageIds = requestedPageIds))
            } finally {
                // Only its own record is cleared. A chapter that started behind this one has written its own id by now,
                // and that is the id the next open has to ask about; clearing the key outright took it with it, so the
                // prompt never appeared for the chapter that was really interrupted.
                if (requestedPageIds == null) withContext(NonCancellable) { settings.clearStudioRunChapter(chapterId) }
                // A job that ends while its chapter is still QUEUED never ran: it died in the wait for the one run slot.
                // Nothing else settles that row - [cancel] does, but a job can be cancelled by something that never
                // goes through it (the scope ending, a batch's own stop), and then the card reads "waiting its turn"
                // over a job that is gone and offers to pause a batch that is not there. Settled here, at the source,
                // so no path can leave a queue behind it. Only this chapter's own job may speak for its row: a newer
                // run of the same chapter has replaced it in the map by then, and its own state is the true one.
                val me = coroutineContext[Job]
                if (me != null && jobs[chapterId] === me) {
                    jobs.remove(chapterId, me)
                    if (_runs.value[chapterId]?.phase == RunPhase.QUEUED) set(ChapterRun(chapterId, RunPhase.CANCELLED))
                }
            }
        }
    }

    fun cancel(chapterId: Long) {
        cancelled += chapterId
        jobs.remove(chapterId)?.cancel()
        gate.setOwnPaused(false)
        set(ChapterRun(chapterId, RunPhase.CANCELLED))
    }

    /** The batch's pause, as the sheet draws it. */
    val userPaused: StateFlow<Boolean> get() = gate.userPaused
    val ownPaused: StateFlow<Boolean> get() = gate.ownPaused

    /** Pauses a chapter he started by hand: its own pause, which a batch's pause never sets and never clears. */
    fun pause() = gate.setOwnPaused(true)
    fun resume() = gate.setOwnPaused(false)

    /** Pauses the batch: every batch run stops before its next page until [resumeBatch]. */
    fun pauseBatch() = gate.setUserPaused(true)
    fun resumeBatch() = gate.setUserPaused(false)

    /** The chapter a killed process left part-done, held back for the user to decide on; null when there is nothing. */
    private var pending: Long? = null

    /**
     * The run the system stopped (the app killed while it worked), for the prompt on app open. It only reads: nothing
     * is started, nothing is written, and the chapter stays exactly where it stopped until [resumePending]. Null when
     * no run was cut short, when its chapter is gone, or when a run is already going.
     *
     * A run the user stopped himself is not offered: cancelling forgets the record (see [start]).
     */
    suspend fun pendingResume(): Long? {
        val id = settings.studioRunChapter() ?: return null
        if (jobs[id]?.isActive == true) return null
        if (repo.getChapter(id) == null) {
            settings.clearStudioRunChapter(id)
            return null
        }
        pending = id
        return id
    }

    /** Carries on the run [pendingResume] offered, and only after the user said yes. */
    fun resumePending() {
        val id = pending ?: return
        pending = null
        start(id)
    }

    /** Not now: the chapter stays where it stopped, and the next open asks again (the record is kept for it). */
    fun dismissPending() {
        pending = null
    }

    /**
     * Forgets a finished run's status (the message was read).
     *
     * No screen calls this today: the chapter screen keeps the last run's message on purpose, so `_runs` holds one
     * entry per chapter for the life of the process. Kept rather than deleted (the test drives it, and a screen that
     * wants the message gone will need it).
     */
    fun dismiss(chapterId: Long) {
        if (_runs.value[chapterId]?.active != true) _runs.update { it - chapterId }
    }

    /**
     * The chapter's translation settings, or why its engine cannot be used (never another engine instead). The engine
     * is the batch choice in Settings: a chapter run is Studio work, and the reader's own choice is not it.
     */
    private sealed interface Setup {
        /** The font per text type, null when the user has chosen none and the page is lettered as it was. */
        val fonts: RoleFonts?

        class Ready(val cfg: TranslateConfig, override val fonts: RoleFonts? = null) : Setup
        class Refused(val failure: EngineFailure) : Setup {
            override val fonts: RoleFonts? get() = null
        }
    }

    private suspend fun setup(chapterId: Long): Setup? {
        val chapter = repo.getChapter(chapterId) ?: return null
        val manga = repo.getManga(chapter.mangaId) ?: return null
        val s = settings.current()
        (resolver.resolve(s.batchEngineId) as? EngineResolution.Failed)?.let { return Setup.Refused(it.failure) }
        val cfg = TranslateConfig(
            src = manga.srcLang, tgt = chapter.language ?: manga.tgtLang, engineId = s.batchEngineId,
            sfxMode = s.sfxMode, freeTextMode = s.freeTextMode, fontId = s.readerFontId, contextMode = s.contextMode,
            contextLines = s.contextLines,
            // The stored quality, which the Studio used to drop and always render at the default 100.
            patchQuality = s.patchQuality,
            pagePixelBudget = s.pagePixelBudget,
            // The manga's own glossary (the "Remember this effect" entries, later).
            seriesKey = seriesKey(manga.id),
            notes = s.translationNotes,
            // The same switch the reader reads: one choice, both paths. Off sends the on-device OCR's text.
            imageInput = s.sendImagesToEngine,
            // The one key he selected: the reader's pages and this batch translate with the same entry.
            customEntryId = s.customKeyInUse()?.id,
        )
        // A pair with one language on both sides is not a translation: the engine is asked to turn Arabic into Arabic,
        // it hands the source back, and that source is lettered onto the page in the app's own font and written out as
        // a translated chapter, every page of it paid for. The reader refuses the same pair; the Studio did not, and a
        // chapter's own ComicInfo language is enough to make the pair without anyone choosing it.
        if (cfg.src == cfg.tgt) return Setup.Refused(EngineFailure.Unavailable(s.batchEngineId, SAME_LANGUAGE))
        // A source language this app does not read from - a series whose own ComicInfo.xml names one, which no screen
        // asks about. The detector and the recognizer then read a script they were not built for, the engine is told the
        // page is in a language it is not, and the result is lettered onto every page and written out as a translation,
        // paid for page after page. Refused before anything is read, the same way the pair above is.
        if (cfg.src !in Lang.sourceChoices) return Setup.Refused(EngineFailure.Unavailable(s.batchEngineId, UNREADABLE_LANGUAGE))
        return Setup.Ready(fonts = RoleFonts(s.fontDialogue, s.fontCaption, s.fontSfx).takeUnless { it.isAuto }, cfg = cfg)
    }

    /**
     * Translates one piece of plain text - a series summary - with the engine and languages a Studio page would use: the
     * batch choice in Settings, and the series' own source language into [tgt].
     *
     * A summary is a paragraph, not a page: there is no image to read and nothing to save, so it goes to the engine as
     * a single caption item. An engine that cannot be used, a missing pack or a reply with nothing in it comes back as
     * a failure rather than as a summary in the wrong language, because a summary nobody translated must not look
     * translated.
     */
    suspend fun translateText(text: String, mangaId: Long, tgt: Lang): Result<String> = one.withLock {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withLock Result.failure(IllegalArgumentException("nothing to translate"))
        val manga = repo.getManga(mangaId) ?: return@withLock Result.failure(IllegalArgumentException("no manga"))
        val s = settings.current()
        val engine = when (val r = resolver.resolve(s.batchEngineId)) {
            is EngineResolution.Ready -> r.engine
            is EngineResolution.Failed -> return@withLock Result.failure(EngineException(r.failure))
        }
        // A summary "translated" from the language it is already in comes back as the source, and a summary nobody
        // translated must not look translated.
        if (manga.srcLang == tgt) {
            return@withLock Result.failure(EngineException(EngineFailure.Unavailable(s.batchEngineId, SAME_LANGUAGE)))
        }
        runCatching {
            val request = TranslateRequest(
                items = listOf(RegionItem(0, SUMMARY_KEY, RegionKind.CAPTION, trimmed)),
                src = manga.srcLang,
                tgt = tgt,
                notes = s.translationNotes,
                customEntryId = s.customKeyInUse()?.id,
            )
            engine.translate(request).firstOrNull { it.i == 0 }?.text?.trim().orEmpty()
        }.mapCatching { out -> out.ifEmpty { throw IllegalStateException("the engine answered with nothing") } }
    }

    /**
     * Translates one bubble again (its source text may have been corrected), with the page's earlier bubbles as
     * context. Waits for a chapter run in progress (one model at a time). Returns the failure, or null.
     */
    suspend fun retranslateBubble(
        bubbleId: Long, pageId: Long, stillWanted: () -> Boolean = { true },
        onApplied: (before: Bubble, after: Bubble) -> Unit = { _, _ -> },
    ): EngineFailure? = one.withLock {
        val page = repo.getPage(pageId) ?: return@withLock null
        val all = repo.bubbleList(pageId).filter { !it.ignored }
        val bubble = all.firstOrNull { it.id == bubbleId } ?: return@withLock null
        val setup = setup(page.chapterId)
        val cfg = when (setup) {
            is Setup.Ready -> setup.cfg
            is Setup.Refused -> return@withLock setup.failure
            null -> return@withLock null
        }
        val loaded = loadPage(repo.files.file(page.file), cfg.pagePixelBudget)
            ?: return@withLock EngineFailure.Unavailable(cfg.engineId, UNREADABLE_PAGE)
        try {
            val out = stages.translate(
                loaded.bitmap, listOf(RegionScale.scale(regionOf(bubble), loaded.scale)), cfg,
                contextOf(all.takeWhile { it.id != bubbleId }), chapterId = page.chapterId,
            )
            val input = if (bubble.region?.unread == true && bubble.sourceText.isNotBlank()) {
                bubble.copy(region = regionOf(bubble))
            } else bubble
            val translated = applied(input, out, 0, loaded.scale)
            if (translated.translatedText.isBlank()) return@withLock EngineFailure.Unavailable(cfg.engineId, NO_BUBBLE_TRANSLATION)
            val (beforeWrite, afterWrite) = repo.applyBubbleRetranslation(bubble, translated, stillWanted)
                ?: return@withLock EngineFailure.Unavailable(cfg.engineId, BUBBLE_EDIT_CHANGED)
            onApplied(beforeWrite, afterWrite)
            null
        } catch (e: EngineException) {
            e.failure
        } finally {
            loaded.bitmap.recycle()
        }
    }

    /**
     * A bubble the user boxed on a page ([rect], page pixels): its text read (or left for an engine that reads the
     * crop), then translated, and saved last in reading order. Returns the new bubble's id (null if the page is gone)
     * and the failure, if translating it failed: the bubble is kept either way, with what could be read.
     */
    suspend fun addBubble(pageId: Long, rect: IntRect, kind: RegionKind): Pair<Long?, EngineFailure?> = one.withLock {
        val page = repo.getPage(pageId) ?: return@withLock null to null
        val setup = setup(page.chapterId)
        val cfg = when (setup) {
            is Setup.Ready -> setup.cfg
            is Setup.Refused -> return@withLock addUnread(page, rect, kind) to setup.failure
            null -> return@withLock null to null
        }
        val loaded = loadPage(repo.files.file(page.file), cfg.pagePixelBudget)
            ?: return@withLock addUnread(page, rect, kind) to EngineFailure.Unavailable(cfg.engineId, UNREADABLE_PAGE)
        try {
            val region = RegionScale.scale(stages.read(loaded.bitmap, RegionScale.rect(rect, loaded.scale), cfg, kind), 1f / loaded.scale)
                .copy(bbox = rect, container = rect)
            val order = (repo.bubbleList(pageId).maxOfOrNull { it.order } ?: -1) + 1
            val bubble = Bubble(
                pageId = pageId, order = order, kind = kind, polygon = rect(rect),
                sourceText = if (region.unread) "" else region.text, region = region.copy(mask = null, preserveStudioPolygon = true),
            ).let { if (it.kind == RegionKind.SFX) it.copy(sfx = SfxRenderer.initial(it, SfxRenderer.modeOf(cfg.sfxMode))) else it }
            val id = repo.addBubble(bubble)
            val saved = bubble.copy(id = id)
            val failure = try {
                val prior = contextOf(repo.bubbleList(pageId).filter { !it.ignored && it.id != id })
                // A manually boxed effect is an explicit request to translate this item. Only this call bypasses
                // global Skip: the stored effect mode still controls whether the original art is kept.
                val requested = if (kind == RegionKind.SFX) cfg.copy(sfxMode = SfxMode.REPLACE) else cfg
                val out = stages.translate(
                    loaded.bitmap, listOf(RegionScale.scale(regionOf(saved), loaded.scale)), requested, prior,
                    chapterId = page.chapterId,
                )
                repo.saveTranslation(repo.getPage(pageId) ?: page, listOf(applied(saved, out, 0, loaded.scale)))
                null
            } catch (e: EngineException) {
                e.failure
            }
            id to failure
        } finally {
            loaded.bitmap.recycle()
        }
    }

    /** A boxed bubble saved without reading it (the engine cannot be used or the page cannot be decoded). */
    private suspend fun addUnread(page: StudioPage, rect: IntRect, kind: RegionKind): Long {
        val order = (repo.bubbleList(page.id).maxOfOrNull { it.order } ?: -1) + 1
        val b = Bubble(pageId = page.id, order = order, kind = kind, polygon = rect(rect), region = null)
        return repo.addBubble(if (kind == RegionKind.SFX) b.copy(sfx = SfxRenderer.initial(b, SfxEditMode.REPLACE)) else b)
    }

    /** [b] with the translation [out] gave for item [i]; what an engine that reads crops read becomes its source text. */
    private fun applied(b: Bubble, out: com.smnexstudio.panelglass.core.pipeline.TranslationPipeline.StudioTranslation, i: Int, scale: Float): Bubble {
        val readNow = b.region?.unread == true
        val region = out.regions.getOrNull(i)?.let { RegionScale.scale(it, 1f / scale) }
        return b.copy(
            translatedText = out.translations.getOrNull(i).orEmpty(),
            sourceText = if (readNow) region?.text.orEmpty() else b.sourceText,
            region = if (readNow) region?.copy(mask = null, preserveStudioPolygon = b.region?.preserveStudioPolygon == true) ?: b.region else b.region,
            sourceFromCrop = readNow || b.sourceFromCrop,
        )
    }

    internal suspend fun run(
        chapterId: Long, redo: Boolean = false, batch: Boolean = false, legacyChoice: LegacyTranslations? = null,
        requestedPageIds: Set<Long>? = null,
        /** The batch sheet's answer for this run's seams: null follows the stored setting. */
        sheetSeams: Boolean? = null,
    ) {
        // A page set with a batch is the series' failed-pages path: the batch runner hands the pages it is retrying to
        // startPages, and that is a batch. What stays refused is a page set with redo, because a redo clears the
        // chapter's translated stage for every page, not only the ones he named.
        require(requestedPageIds == null || !redo)
        // Resolved under the run lock, after any permission dialog or wait behind another chapter. Never pick up
        // a page omitted at the tap or reprocess a page that has since been translated.
        val targetPageIds = requestedPageIds?.let { requested ->
            repo.pageList(chapterId).filter { it.id in requested && StudioStage.TRANSLATED !in it.stages }
                .mapTo(mutableSetOf()) { it.id }
        }
        fun publish(state: ChapterRun) = set(state.copy(targetPageIds = targetPageIds))
        if (targetPageIds?.isEmpty() == true) {
            publish(ChapterRun(chapterId, RunPhase.DONE))
            return
        }
        fun selected(page: StudioPage): Boolean = targetPageIds == null || page.id in targetPageIds
        if (redo && repo.getChapter(chapterId)?.legacyTranslations == LegacyTranslations.ASK) {
            if (legacyChoice == null) {
                // The UI normally collects this before queuing. Never run a destructive refresh without it.
                publish(ChapterRun(chapterId, RunPhase.CANCELLED))
                return
            }
            repo.chooseLegacyTranslations(chapterId, legacyChoice)
        }
        val setup = setup(chapterId)
        var cfg = when (setup) {
            is Setup.Ready -> setup.cfg
            is Setup.Refused -> { publish(ChapterRun(chapterId, RunPhase.FAILED, failure = setup.failure)); return }
            // The chapter, or the manga it belongs to, is gone: deleted while this run waited for the one run slot.
            // Returning here left the row QUEUED, which is an active phase, and the batch runner waits for a chapter to
            // settle - so one chapter deleted mid-batch stopped the whole queue on a row nothing would ever finish.
            null -> { publish(ChapterRun(chapterId, RunPhase.CANCELLED)); return }
        }
        // The models this chapter may move between, in his order, and where it is on them. A run that keeps failing at
        // one of his own Custom entries moves down this ladder instead of stopping the chapter over it: three pages in a
        // row at one model is the point where the model, not the page, is the trouble. A chapter he started by hand
        // follows the same rule as a batch (his call, Dec 30) - the only runs without a ladder are the engines that are
        // not his own list.
        val ladder = settings.current().let { s ->
            val order = s.customKeys.map { it.id }
            if (cfg.engineId == EngineId.CUSTOM && order.isNotEmpty()) {
                ModelLadder(order, current = cfg.customEntryId ?: order.first())
            } else {
                null
            }
        }
        var models = ladder
        // The cache key is built from the entry this run started on, not from the one answering now: a move off a model
        // mid-chapter is the app's own doing, and it must not cost the chapter the entries written before it.
        if (ladder != null) {
            cfg = cfg.copy(cacheEntryId = ladder.current)
        }
        // Re-translate only the words. The existing regions, clean layer and review are still the user's work;
        // clearing this one stage also lets an ordinary run finish any pages left by an interrupted re-translate.
        if (redo) repo.clearStages(chapterId, setOf(StudioStage.TRANSLATED))
        val read = !cfg.readsCrops
        // The pages this run has worked, and how long they took with the waiting taken out. A page is timed from the
        // moment the gate lets it through to the moment its work is done, so a pause before it, the breather after the
        // one before it, and a wait for the network in the middle of it are all outside the number.
        var worked = 0
        var workedMs = 0L
        // How the run's work splits between the three passes, in the same terms: the work only, with the waiting taken
        // out. One line at the end of the chapter, so a chapter that takes minutes says which pass took them instead of
        // being guessed at. Nothing acts on these numbers; they are the measurement the cost of a run is read from.
        var readMs = 0L
        var translateMs = 0L
        var cleanMs = 0L
        suspend fun pageWork(block: suspend () -> Unit) {
            val started = now()
            block()
            worked++
            workedMs += (now() - started).coerceAtLeast(0L)
        }

        // How often a batch takes that breather, in pages of the chapter (Settings › Studio). Read once for the run: a
        // value changed under a chapter would move the count the run is keeping.
        val gapEvery = settings.current().studioPageGapPages.coerceAtLeast(1)

        // Before every page: the run waits while something stops it (paused, too hot, the reader using the model…).
        // [at] is the page's own place in the chapter, from 0, which is what the breather counts.
        suspend fun ready(state: ChapterRun, at: Int, gap: Boolean = true) {
            // The counters go with every state this run publishes, the paused one included: the batch reads them off the
            // run, and a pause that dropped them would make it take the same page's work twice when the run came back.
            publish(state.copy(workPages = worked, workMs = workedMs, batchOwned = batch))
            gate.await(cfg.engineId, batch) { why -> publish(state.copy(paused = why, workPages = worked, workMs = workedMs, batchOwned = batch)) }
            // A batch's own breather, after the gate has let it go: between two pages, never before the first (a
            // chapter started by hand is not held at all, and a batch does not wait before its opening page either).
            // It is owed once every [gapEvery] pages, and the count is the page's own place rather than this run's
            // tally, so a chapter picked up again carries on the count it had; it is never taken after a chapter's last
            // page either, because the pause comes before the page that follows it and there is no such page.
            if (gap && batch && at > 0 && at % gapEvery == 0) {
                val seconds = settings.current().studioPageGapSeconds
                if (seconds > 0) pageGap(seconds)
            }
        }

        // ---- read: detector + OCR, every page first ----------------------------------------------------------
        val chapterPages = repo.pageList(chapterId)
        // The switch as this run reads it: the sheet's answer when it has one, the stored setting otherwise. A batch that
        // said yes scans even with the setting off, and one that said no leaves the setting out of it.
        val seamsOn = sheetSeams ?: settings.current().seamsEnabled
        val scanned = scanSeams(chapterPages, cfg, seamsOn, sheetSeams != null)
        // A page a unit joins has to be read this run even when it was read before: the unit exists only where both of
        // its pages give their box up, and a page this run does not read keeps it. Without this a chapter translated
        // before the switch was turned on could never build a unit - the scan would find its boundaries and none of them
        // would be this run's.
        // Only the boundaries that carry a unit: a hit ownership answered as art has no unit, and reading both of its
        // pages again on every run was the cost of a boundary nothing rides.
        val unitPages = scanned?.let { s ->
            s.hits.filter { hit -> hit.ownership.unit != null && !unitAnswered(chapterPages, s, hit) }
                .flatMap { hit -> listOfNotNull(s.indexOf[hit.candidate.above], s.indexOf[hit.candidate.below]) }
                .filter { it in chapterPages.indices }
                .mapTo(HashSet()) { chapterPages[it].id }
        }.orEmpty()
        val toRead = pagesToRead(chapterPages, { selected(it) }, { needsReading(it, read) }, unitPages)
        // What this run is about to do, in one line: a run that read and cleaned a chapter again had nothing in the log
        // that said why it ran or what it thought was missing, so thirteen pages and a LaMa pass were explained after the
        // fact by counting them. A page count, the pages that need reading and the ones a unit forces, and the switch.
        RunLog.add(
            "run: chapter $chapterId pages=${chapterPages.size} to-read=${toRead.size} " +
                "unit-pages=${unitPages.size} seams=${if (seamsOn) "on" else "off"}",
        )
        // Where each page sits in the chapter. The three passes walk the same chapter, so a page keeps its place across
        // all of them, which is what makes the breather's count the chapter's own and not one pass's.
        val placeOf = chapterPages.withIndex().associate { (i, page) -> page.id to i }
        // The chapter's seams, planned once before any page is read: a page's detection has to know which boxes it gives
        // up, and the plan is the same for every page of the chapter. Only the pages this run will read can carry a unit.
        val seams = scanned?.let { bindSeams(it, chapterPages, toRead.map { p -> p.id }.toSet()) }
        // The places whose unit this run builds: their pages are detected again even when they already carry a reading,
        // because the unit's box is one the page has to give up and an old reading never gave it up.
        val seamPlaces = seams?.let { s ->
            chapterPages.indices.filter { s.plan.workFor(it).isNotEmpty() }.flatMap { listOf(it, it + 1) }.toSet()
        }.orEmpty()
        for ((i, page) in toRead.withIndex()) {
            ready(ChapterRun(chapterId, RunPhase.READING, i, toRead.size), at = placeOf.getValue(page.id))
            val place = placeOf.getValue(page.id)
            var found: ReadBoxes? = null
            pageWork {
                // The wall clock, not [now]: the run's own accounting can be swapped by a test, and a measurement that
                // moved that clock would change the number it is measuring.
                val started = System.currentTimeMillis()
                found = if (StudioStage.DETECTED in page.stages && place !in seamPlaces) readExistingRegions(page, cfg)
                else readPage(page, cfg, read, seams, place)
                readMs += System.currentTimeMillis() - started
            }
            found?.let { read ->
                seams?.let { s ->
                    s.boxes[place] = read
                    // The boundary above this page is answered now, with both pages read: this page is the one below it.
                    val above = place - 1
                    val works = s.plan.workFor(above)
                    // Asked for every boundary, and the answer decides it: the join carries a unit when it separated
                    // something - a line with half of itself on each page, or a balloon it cut with lettering on both
                    // sides - and nothing when it only ran past art. One answer per boundary, and a boundary can carry
                    // more than one unit: the answer is about the join, and every unit on it takes the same one.
                    val work = works.firstOrNull()
                    if (work != null && s.plan.judgedCut(above) == null) {
                        val aboveRead = s.boxes[above]
                        if (aboveRead != null) {
                            val decision = SeamAmbiguity.decide(
                                work, aboveRead.detected(), read.detected(), cfg.sfxMode != SfxMode.SKIP,
                            )
                            val extent = decision.extent
                            val record = "policy=${decision.why} count=${decision.count} regions=${decision.regions} " +
                                "crossings=${decision.components} height=%.2f".format(decision.height) +
                                (extent?.let { " extent=${it.width}x${it.rows}" } ?: "")
                            s.plan.judge(above, decision.cut, record, decision.why)
                            // The element the join cut, in each page's own rows: what the unit's canvas covers, and
                            // null for the strip fallback below, which keeps the band it was planned with.
                            s.plan.recordExtent(above, extent)
                            val hostPage = chapterPages.getOrNull(above)
                            if (hostPage != null) {
                                RunLog.add(
                                    "seam: boundary ${hostPage.index}/${page.index} verdict=${if (decision.cut) "CUT" else "CLEAN"} " +
                                        record,
                                )
                                // A page can host more than one unit, and this run carries the first of them and no
                                // other: the read, the crop, the row and the layer are all one per page, so saying
                                // "left for a later pass" would promise a pass that does not exist. Said out loud so a
                                // chapter with two elements over one join is a fact in the log, not a mystery in the
                                // export.
                                if (works.size > 1) {
                                    RunLog.add(
                                        "seam: page ${hostPage.index} carries ${works.size} units on this join; " +
                                            "this run carries the first and does not carry the other " +
                                            "${works.size - 1}",
                                    )
                                }
                                // An element that is most of the page is carried on its strip: a canvas that big is the
                                // page, and the strip band was planned for exactly that shape. Said out loud, because a
                                // unit that silently changed size is a crop nobody can explain from the log.
                                if (decision.fallbackToStrip) {
                                    RunLog.add(
                                        "seam: page ${hostPage.index} falls back to the strip: its element is " +
                                            "${decision.extentRows} rows of ${work.band.abovePageHeight}, over 60%",
                                    )
                                }
                            }
                            val cut = decision.cut
                            // Not a cut: the unit is not carried, so the boxes it took go back to their pages, in the
                            // order the reader gave them. The read pass finishes before any page's request, so the
                            // page's own call still sees its whole list.
                            if (!cut) {
                                restoreBoxes(chapterPages[above], aboveRead, cfg)
                                restoreBoxes(page, read, cfg)
                                // A unit an earlier run built here belongs to a rule that no longer holds: its row and
                                // the two halves of its layer go with the verdict that contradicts them.
                                val host = chapterPages.getOrNull(above)
                                if (host != null) {
                                    // An accepted unit is his answer: the verdict does not overrule it, and the run says
                                    // so instead of taking a line he has already seen out of the export.
                                    // With the box the pass has in hand, so his answer is found by the join as well:
                                    // an acceptance at a box the reader has since moved is still his answer, and a
                                    // verdict that arrives later does not overrule it.
                                    val forgotten = repo.forgetSeamUnit(host.id, page.id, seamUnitId(host, work.tight), work.tight)
                                    if (!forgotten) {
                                        RunLog.add(
                                            "seam: page ${host.index} keeps its unit: he has accepted it and the " +
                                                "verdict does not overrule that",
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // One page's boxes are enough: the boundary below this one is answered when the page below is read.
                    s.boxes.remove(above)
                }
            }
        }
        // A boundary nothing answered keeps the behaviour it has today - no unit - and says so: a page this run did not
        // read has no boxes of its own, and an unanswered boundary read as "art" would be a silent verdict.
        seams?.let { s -> unjudgedSeamLines(s.plan, chapterPages).forEach { RunLog.add(it) } }
        // What the boundaries this run planned were judged: a cut, art the page keeps, or nothing answered. A chapter
        // that ends with no unit is only diagnosable beside these numbers - the count says whether the reader called the
        // crossings art, whether the boundaries were answered at all, and whether anything was planned to begin with.
        seams?.let { s ->
            // The plan's own places, asked one by one: the map it was built from is the plan's business, not the run's.
            val places = chapterPages.indices.filter { s.plan.workFor(it).isNotEmpty() }
            val by = places.groupingBy { s.plan.judgedWhy(it)?.name?.lowercase() ?: "unjudged" }.eachCount()
            RunLog.add(
                "seam: verdicts " + by.entries.sortedBy { it.key }.joinToString(" ") { "${it.key}=${it.value}" } +
                    " on ${places.size} unit(s) of ${s.plan.unitCount} planned",
            )
        }
        // ---- translate: in page order, each page carrying the end of the one before --------------------------
        // One read of the chapter for both the translating and the cleaning that follows: the stages the read pass
        // just saved are what both of them filter on, and neither pass changes the other's filter.
        val pages = repo.pageList(chapterId)
        // The pages he has accepted as they are: a page in here is not a page that failed, so a chapter whose only bad
        // pages are these finishes, and a finished chapter is the only kind that is written out. Read again as the run
        // goes - before each page, before the pass that writes pages, and before the ending is decided - because an
        // ignore he adds while the run is going is his answer about a page of this chapter. Read once, it belonged to the
        // next run, and a chapter he had answered for was left unfinished: the app then ran the whole chapter again to
        // write it, from page one.
        var ignored = settings.studioIgnoredPages().of(chapterId)
        val toTranslate = pages.count { selected(it) && StudioStage.TRANSLATED !in it.stages }
        // A page he has accepted as it is is left exactly as it is, in this pass too: cleaning it would rewrite the very
        // image he said to keep, and a clean that cannot be made for a page with nothing translated would stop the run
        // on a page he has already answered for.
        val chapterClean = if (targetPageIds == null) pages.filter { it.id !in ignored && StudioStage.DETECTED in it.stages && needsCurrentClean(it) } else null
        // The context of the pages this run skips: their bubbles in one query for the chapter, not one query per page.
        // A page already translated is not written again by this run, so its bubbles cannot change under the map.
        val skipped = repo.bubblesOfPages(pages.filter { StudioStage.TRANSLATED in it.stages }.map { it.id }).groupBy { it.pageId }
        var context = emptyList<ContextPair>()
        var done = 0
        var failedPages = 0
        // The pages the engine could not translate, by id: the chapter is written out with them as the source had them
        // and the problem list names them, instead of the whole chapter being held back over one page.
        val failedIds = mutableSetOf<Long>()
        var cachedPages = 0
        var last: EngineFailure? = null
        // Pages that failed one after another, with none translated in between: an engine that has stopped answering
        // properly fails every page the same way, and a batch would pay for each one and a repair call behind it.
        var inARow = 0
        // How many units this run asked for and did not get. Every unit gets its own single attempt - the page's call
        // carries it, and one call carries it alone when that fails - and a unit still without a line is the page's
        // unfinished item. This counts them for the chapter's own line, and nothing stops the next unit from trying.
        var seamDropped = 0
        // The denominator is the chapter's: a run starts it empty and writes it out once the translating pass is over.
        exposure.reset()
        // Where the run goes when the model it is on has stopped working: the model **before** the one that failed first
        // on his order, and if that one fails too the first model he has that has not been tried at all. False when every
        // model has been tried. The direction is his rule, and it is not "down": a step back is what a model that has
        // stopped answering sends the batch to, because the model in front of it is the one that was just refused.
        suspend fun moveOn(why: String): Boolean {
            val next = models?.step() ?: return false
            val from = cfg.customEntryId
            models = next
            cfg = cfg.copy(customEntryId = next.current)
            // The tick on the engines list follows the key the run is actually on, so he can see which one is answering.
            // His own pick is kept for the end of the run (SettingsRepository.restoreCustomSelection). A chapter he
            // started by hand has no end-of-run restore behind it, so its ladder moves without writing the selection:
            // the key he chose stays his instead of being quietly replaced by the one that answered.
            if (batch) settings.setCustomSelectedKey(next.current)
            inARow = 0
            // Said in the run's own log: the sheet shows the chapter's state, and this is the one line that says the
            // batch moved off a model by itself, and which model it moved to.
            // The line carries why it moved and where it was: the failure that moved it, on the page it landed on, or
            // the run of pages that stopped answering. Without it the log says a batch moved and not what broke.
            val line = "model moved: $from -> ${next.current} (${next.tried.size} tried) at $why"
            Log.i(TAG, line)
            RunLog.add(line)
            return true
        }
        // The pages that failed since the last page that translated, by their place in this pass. A move between models
        // is not a reason to leave them behind: they were asked at a model that had stopped answering, so they are
        // asked again at the one the batch moved to, in their order, and the pass carries on from where it was. None of
        // them is a page of the chapter that failed until it has failed at a model that works for the pages around it.
        val runOfFailures = mutableListOf<Int>()
        // The units the run still owes a line, by the place of the page that hosts each one.
        //
        // A unit is asked by a page's request and by nothing else: its host's first, and then any later page this run
        // still asks - not the next one by position, any one that has not been sent yet. Five chances at most
        // ([SEAM_UNIT_CHANCES]), and only a reply that came back parsed counts as one: a request that failed, or a page
        // the cache answered, spends nothing. What no chance ever answered is the chapter's unfinished item, written
        // once at the end of the pass; nothing here asks a unit on its own.
        val carried = LinkedHashMap<Int, SeamCarry>()
        var rewound = false
        // The pass's place is a variable, not the for's: a move between models walks back over the pages that failed.
        var place = 0
        // [uncounted] is how many of the run's last pages this pass has not counted as walked yet: the page that
        // triggers the move is counted after the loop it is in, so it is one of them. Counting it out here would take
        // the chapter's count one below what it holds, which is a number about the wrong thing.
        fun askThemAgain(uncounted: Int = 0) {
            for ((i, back) in runOfFailures.withIndex()) {
                if (failedIds.remove(pages[back].id)) failedPages--
                // Counted as walked by this pass, and walked again now: the chapter's count says how many of its
                // pages are done, so a page asked twice is not two pages.
                if (i < runOfFailures.size - uncounted) done--
            }
            place = runOfFailures.firstOrNull() ?: place
            runOfFailures.clear()
            rewound = true
        }
        // ---- read the units: after they are known, before anything is translated -------------------------------
        // A unit crosses a join, so neither page's own read covers it: its crop is read on its own, once, and the line
        // is kept for the pass that translates it. Here rather than inside the translating pass, where the read sat
        // behind a page that had not been translated - so a page the cache answered never read its unit at all, and the
        // unit came back later as a call of its own.
        val seamsHere = seams
        if (seamsHere != null) {
            for (at in 0 until (pages.size - 1)) {
                val work = seamsHere.plan.workFor(at).firstOrNull() ?: continue
                if (work.extent == null) continue
                val host = pages[at]
                val below = pages.getOrNull(at + 1) ?: continue
                if (host.id in ignored || !selected(host)) continue
                val crop = canvasCrop(work, host, below, at, seamsHere) ?: continue
                val text = readUnitText(crop, work, cfg)?.takeIf { it.isNotBlank() } ?: continue
                seamsHere.unitSources[at] = text
                RunLog.add("seam: unit on page ${host.index} read before translating (${text.length} chars)")
            }
        }
        // A unit this run planned and never asked is a line the chapter is missing, and it has to be in the unfinished
        // list rather than nowhere: its box was merged into a neighbouring region on one of its pages, or its crop could
        // not be cut. Both leave the ignore applied to the pages - the box is given up - so a chapter that finishes
        // without a row for it would be written with that line simply gone from the export and from the list.
        // Written after the units' lines are read, not during the read: a merged unit's line is read here like any
        // other, and a row written before that said it had no line without saying which line it was.
        for (at in chapterPages.indices) {
            recordUnitNotAsked(chapterPages, at, chapterPages[at], cfg, seams)
        }
        while (place < pages.size) {
            val page = pages[place]
            if (StudioStage.TRANSLATED in page.stages) {
                context = contextOf(skipped[page.id].orEmpty())
                place++
                continue
            }
            if (!selected(page)) {
                place++
                continue
            }
            // Read again for this page: an ignore that lands while the run is going is his answer about it, honoured
            // where the run stands instead of leaving the chapter to be run again to pick it up.
            ignored = settings.studioIgnoredPages().of(chapterId)
            // A page he has accepted as it is is not attempted at all: accepting a page must not pay for it a second
            // time, and the engine's answer about it is the one he has already given.
            if (page.id in ignored) {
                place++
                continue
            }
            ready(ChapterRun(chapterId, RunPhase.TRANSLATING, done, toTranslate, last, failedPages, cachedPages = cachedPages), at = place)
            // A page the read pass could not decode carries no detected regions at all, so translating it would do
            // nothing but mark it translated: the chapter would read as finished with an untranslated page inside it,
            // and the mark the read pass left on that page would be cleared on the way. It counts as a page that failed
            // and stays unmarked, so the next run tries it again and the chapter is left unsaved rather than half-done.
            if (StudioStage.DETECTED !in page.stages) {
                // Ignored, it is one of the pages he decided to keep as it is, so it does not hold the chapter back.
                if (page.id !in ignored) {
                    failedPages++
                    failedIds += page.id
                }
                place++
                continue
            }
            // A connection that goes away under a page is the one failure the run can wait out: [ready] holds the run
            // while the phone is offline (PauseReason.OFFLINE), and the page is asked for again when it is back, before
            // it counts as a page that failed. Anything else that stops a run stops it on the first page, as before.
            var dropped = 0
            // One more ask for a page that failed on its own answer, inside the same chapter pass. A page that failed
            // once used to end the chapter there: it was not written, it went back to the batch, and every page of it
            // was walked again behind a counter that started at the top - the chapter starting over that he reported.
            // One call is cheaper than that pass, and it is bounded to one per page.
            var askedAgain = false
            while (true) {
                try {
                    pageWork {
                        val started = System.currentTimeMillis()
                        val riding = carried.values.toList()
                        val pageResult = translatePage(
                            page, cfg, context, seams, placeOf.getValue(page.id), pages.getOrNull(place + 1), riding,
                        )
                        // What the request answered leaves the book; what its reply came back without spends a chance.
                        for (c in riding) {
                            if (c.hostPlace in pageResult.carriedAnswered) {
                                carried.remove(c.hostPlace)
                            } else if (c.hostPlace in pageResult.carriedRefused) {
                                // Refused for its own reason: out of the book, and the chapter is not held open for it.
                                carried.remove(c.hostPlace)
                                RunLog.add("seam: the unit of page ${c.hostPage.index} was refused and leaves the book")
                            } else if (c.hostPlace in pageResult.carriedMissed) {
                                c.misses++
                                // Out of chances: it is the chapter's unfinished item now, not one still waiting.
                                if (c.misses >= SEAM_UNIT_CHANCES) {
                                    // Every reply parsed and none of them carried the line: the unit is dropped quietly.
                                    // An answer of nothing is not a failure, so nothing is written for it and no page is
                                    // unfinished for it. A call that failed is the page's own failure and never gets here.
                                    RunLog.add("seam: the unit of page ${c.hostPage.index} had no line in ${c.misses} replies; dropped")
                                    carried.remove(c.hostPlace)
                                    seamDropped++
                                }
                            }
                        }
                        // The page's own unit, unanswered, waits for a later page of this run to carry it. Its own
                        // request was chance one: counting the carries alone made "five chances" six requests.
                        // A unit with no line yet rides a later page either way: one the engine never answered for, and
                        // one it answered empty - the model may simply have left the item out, and a later reply can
                        // still carry it.
                        if (pageResult.unitMissing || pageResult.unitEmpty) {
                            carryOf(page, pages.getOrNull(place + 1), seams, place)?.let { carry ->
                                carried[place] = carry.also { it.misses = 1 }
                            }
                        }
                        translateMs += System.currentTimeMillis() - started
                        context = pageResult.context
                        if (pageResult.fromCache) cachedPages++
                        // A unit that never came back is an item of this page that did not complete: the page keeps the
                        // lines it has, and it goes with the pages the run did not finish, where he can retry it (which
                        // asks for the unit again) or accept it as it is.
                        if (pageResult.unitMissing || pageResult.unitEmpty) seamDropped++
                        if (pageResult.unitMissing && page.id !in ignored) {
                            failedPages++
                            failedIds += page.id
                        }
                    }
                    // The page was translated: whatever failed before it was this page's own trouble, not the engine's.
                    // And the model it worked at is the one the batch is on, with what failed before it forgotten.
                    inARow = 0
                    runOfFailures.clear()
                    models?.let { on -> models = on.succeeded(cfg.customEntryId ?: on.current) }
                    break
                } catch (e: EngineException) {
                    val f = e.failure
                    if (f is EngineFailure.Network && f.kind == NetworkKind.UNREACHABLE && dropped < NETWORK_RETRIES) {
                        dropped++
                        // The same page again, not a new one: the batch's breather belongs between pages.
                        ready(ChapterRun(chapterId, RunPhase.TRANSLATING, done, toTranslate, f, failedPages, cachedPages = cachedPages), at = place, gap = false)
                        continue
                    }
                    // A failure that stops the whole run is never asked again: a missing key, an empty quota or a
                    // language pack that is not there answers the same way the second time. What it does instead is move
                    // on his ladder, because every one of these is this model's answer and not the chapter's: a spent
                    // key, a spent quota, a model that is not there. It moves from the page it landed on, not after three
                    // of them - three pages is what a model that answers badly costs before the batch moves, and these
                    // say it in one. A network failure is the phone's, and never moves him; a rate limit and a busy
                    // provider are the page's own ([stopsTheRun]) and get here through three pages in a row instead.
                    if (stopsTheRun(f)) {
                        if (f !is EngineFailure.Network && moveOn("page ${page.index}: ${failureName(f)}")) {
                            // This page, and the pages that failed before it at the model the batch just left.
                            askThemAgain()
                            askedAgain = false
                            break
                        }
                        repo.recordPageFailure(page.id, encode(f))
                        // The unit the page carries is not failed by this: its host's request never came back parsed, so
                        // it spends no chance and waits for a later page of this run to carry it.
                        carryOf(page, pages.getOrNull(place + 1), seams, place)?.let { carried[place] = it }
                        publish(ChapterRun(chapterId, RunPhase.FAILED, done, toTranslate, f, failedPages + 1))
                        // The run stops here, and the units it met before it stopped are still the chapter's denominator.
                        RunLog.add(exposure.summary())
                        exposure.nextChapter()
                        return
                    }
                    // The page's own trouble, asked once more before it is recorded as a page that failed: the
                    // chapter's pass is what a single bad answer used to cost, and it is the same page either way.
                    if (!askedAgain) {
                        askedAgain = true
                        ready(
                            ChapterRun(
                                chapterId, RunPhase.TRANSLATING, done, toTranslate, f, failedPages,
                                cachedPages = cachedPages,
                            ),
                            at = place,
                            gap = false,
                        )
                        continue
                    }
                    repo.recordPageFailure(page.id, encode(f))
                    // As above: a page that failed spends none of its unit's chances, and the unit rides on.
                    carryOf(page, pages.getOrNull(place + 1), seams, place)?.let { carried[place] = it }
                    // A page he has accepted as it is does not count as a failure and does not count towards the run of
                    // failures that stops the chapter: it is the answer he gave, not the engine's behaviour.
                    if (page.id !in ignored) {
                        failedPages++
                        failedIds += page.id
                        runOfFailures += place
                        last = f
                    }
                    // One page that cannot be read is that page's: it is recorded and the chapter carries on. A run of
                    // them is the engine, so the run stops on a failure the batch stops on, and the chapters behind
                    // this one are held for the user instead of being paid for one at a time.
                    if (page.id !in ignored && ++inARow >= PAGES_IN_A_ROW_BEFORE_STOP) {
                        // Three pages in a row is the model, not the page: the batch moves to the model before the one it
                        // is on - and then to the first it has never tried - and the pages are asked again there. With
                        // nowhere left to move it stops, and the chapters behind this one wait for him, as they did
                        // before there was a ladder.
                        if (moveOn("$PAGES_IN_A_ROW_BEFORE_STOP pages in a row")) {
                            // All three that failed in a row, asked again at the model the batch moved to, in their
                            // order: the page that moved it is not the only page the model broke. That page is the
                            // one this pass has not counted yet.
                            askThemAgain(uncounted = 1)
                            askedAgain = false
                            break
                        }
                        publish(
                            ChapterRun(
                                chapterId, RunPhase.FAILED, done, toTranslate,
                                tooManyPagesFailed(cfg.engineId, inARow), failedPages,
                            ),
                        )
                        // This stop is a stop like the other one: the units the pass met before it are still its count.
                        RunLog.add(exposure.summary())
                        exposure.nextChapter()
                        return
                    }
                    break
                }
            }
            if (rewound) {
                rewound = false
            } else {
                done++
                place++
            }
        }
        // Whatever the run could not get a line for. A unit that rode its chances and never came back is the chapter's
        // unfinished item now, with the count of the replies that came back without it; one that never got a carrier at
        // all says that instead. Nothing here asks a unit on its own: a call of its own is his to start, from its row.
        for (c in carried.values) {
            // A unit the run never got a line for goes with the run, quietly: no reply carried it, and nothing that came
            // back failed. The page it belongs to keeps its own lines and stays finished.
            RunLog.add("seam: the unit of page ${c.hostPage.index} left without a line (${c.misses} replies); dropped")
            seamDropped++
        }
        carried.clear()
        RunLog.add(exposure.summary())
        exposure.nextChapter()
        // ---- clean: every read page in scope whose clean layer is missing or out of date -----------------------
        // For a page retry, use its just-saved row: a translated sound effect may have invalidated its old layer.
        // Read again before the pass that writes pages: an ignore that landed while the chapter was translating is his
        // answer about a page this pass has not cleaned yet, and cleaning it would rewrite the very page he kept.
        ignored = settings.studioIgnoredPages().of(chapterId)
        val toClean = (chapterClean ?: repo.pageList(chapterId).filter {
            it.id !in ignored && selected(it) && StudioStage.DETECTED in it.stages && needsCurrentClean(it)
        }).filter { it.id !in ignored }
        try {
            for ((i, page) in toClean.withIndex()) {
                ready(ChapterRun(chapterId, RunPhase.CLEANING, i, toClean.size, last, failedPages), at = placeOf.getValue(page.id))
                var why: String? = null
                // Already off the main thread, at the run's low priority.
                pageWork {
                    val started = System.currentTimeMillis()
                    why = cleanOff(page)
                    // The unit between this page and the next is cleaned here, in its place in the queue: a page, then
                    // the unit that crosses its join, then the page below it.
                    if (why == null && seams != null) {
                        val place = placeOf[page.id] ?: -1
                        cleanSeamUnit(page, pages.getOrNull(place + 1), place, seams)
                    }
                    cleanMs += System.currentTimeMillis() - started
                }
                // Read once into a val: the lambda above writes it, so the compiler will not narrow the field itself.
                val reason = why
                if (reason != null) {
                    val failure = EngineFailure.Unavailable(cfg.engineId, reason)
                    repo.recordPageFailure(page.id, encode(failure))
                    if (stopsTheRun(failure)) {
                        publish(ChapterRun(chapterId, RunPhase.FAILED, done, toTranslate, failure, failedPages + 1))
                        return
                    }
                    if (page.id !in ignored) {
                        failedPages++
                        failedIds += page.id
                        last = failure
                    }
                }
            }
        } finally {
            // Whatever ended the pass, the inpainter it loaded is let go: a stop part-way must not keep it in memory.
            if (toClean.isNotEmpty()) stages.cleaningDone()
        }
        // The pages he accepted while the run was going are not pages that failed: read once more before the chapter's
        // ending is decided, so a page accepted mid-run does not keep a finished chapter out of the library - which is
        // what made the app run the whole chapter again, from page one, just to write it.
        ignored = settings.studioIgnoredPages().of(chapterId)
        if (failedIds.isNotEmpty() && failedIds.removeAll { it in ignored }) failedPages = failedIds.size
        val chapterLine =
            "chapter $chapterId pages=${pages.size} read=${readMs}ms translate=${translateMs}ms clean=${cleanMs}ms " +
                "work=${workedMs}ms worked=$worked failed=$failedPages cached=$cachedPages seam=$seamDropped"
        Log.i(TAG, chapterLine)
        // And where the settings screen can reach it: this is the line a run is read by.
        RunLog.add(chapterLine)
        // A chapter that asked for units and got none of them says so once, with the number: the line above carries it
        // too, but a run read for its seams needs the sentence, not a number in a row of them.
        if (seamDropped > 0) {
            val line = "seam: ${seamDropped} unit(s) did not come back in this chapter; each is in the unfinished pages"
            Log.i(TAG, line)
            RunLog.add(line)
        }
        // A chapter is not finished over a page it could not translate: it stays out of the library, and the pages it
        // failed on go with the run so the row can name them by number. What changed is that the chapter is not run
        // again by itself - a failed chapter is not where [BatchQueue.resumeIndex] starts - and a retry asks only for
        // the pages that are missing, which is where [failedIds] is read next.
        // And a chapter is not finished over a unit it could not draw either: a line the run never got is a hole at the
        // join, and it keeps the chapter out of the library until he retries that unit or accepts it. The count comes
        // from the rows, so a unit that came back on a later chance, or one he accepted, is not in it.
        val unitsUnfinished = runCatching { repo.unfinishedSeams(chapterId) }.getOrDefault(0)
        if (unitsUnfinished > 0) {
            val line = "seam: $unitsUnfinished unit(s) still have no line; the chapter stays unfinished until each is retried or accepted"
            Log.i(TAG, line)
            RunLog.add(line)
        }
        publish(
            ChapterRun(
                chapterId, if (failedPages > 0 || unitsUnfinished > 0) RunPhase.FAILED else RunPhase.DONE,
                done, toTranslate, last, failedPages,
                workPages = worked, workMs = workedMs, failedPageIds = failedIds,
            ),
        )
    }

    suspend fun needsCurrentClean(page: StudioPage): Boolean = StudioStage.CLEANED !in page.stages ||
        withContext(Dispatchers.IO) { !repo.files.file(StudioFiles.layer(page.file, StudioFiles.CLEAN)).isFile }

    /**
     * Rebuilds one page's clean layer now (the editor, after a reshape or a brush stroke). Waits for a chapter run in
     * progress. Returns false when the page could not be decoded.
     */
    suspend fun cleanPage(pageId: Long): Boolean = one.withLock {
        val page = repo.getPage(pageId) ?: return@withLock false
        cleanNow(page)
    }

    /**
     * The clean layer: the original with every bubble's text removed and the strokes applied, written as the current clean-layer file
     * beside the page (through a `.part` file, so a killed write never leaves half a layer), then the page marked
     * [StudioStage.CLEANED]. The latest page row is read again before saving: an edit made meanwhile is kept.
     */
    // Decoding, LaMa and the PNG write take seconds (tens on an emulator): never on the caller's thread, which for the
    // editor's re-clean is the main thread (an ANR while LaMa ran).
    private suspend fun cleanNow(page: StudioPage): Boolean = withContext(Dispatchers.Default) { cleanOff(page) == null }

    /**
     * Builds the clean layer and marks the page [StudioStage.CLEANED]; null when it worked, or the reason it did not.
     *
     * The layer is written through a `.part` file, and the page is only marked cleaned once the layer really replaced
     * the old one: a page that says CLEANED with no layer behind it is never rebuilt (the export only cleans a page
     * that is missing the stage), so a silent failure here comes out later as an export of untranslated pages.
     */
    private suspend fun cleanOff(page: StudioPage): String? {
        val pageStarted = System.currentTimeMillis()
        // A page with nothing to remove is its own clean layer. Decoding it, running the pass over no bubbles and writing
        // a whole page back out as PNG costs seconds for a layer that would be the original again; copying its bytes is
        // exact and takes a moment. Every page of a chapter with no detected text takes this way out.
        // The page's bubbles, read once for the whole page: the nothing-to-remove test, the tracing and the pass all
        // work from this list. Tracing hands back the outlines it found, so the pass below sees them without the second
        // read it used to make.
        val savedBubbles = withContext(Dispatchers.IO) {
            // The cleaner's own test, not "no bubbles": a page whose bubbles are all dismissed, or sound effects set
            // to Keep, or shapes too small to hold a region, comes out of the pass as the original pixel for pixel.
            // A stroke that brings the original back has nothing to bring back when nothing was taken away.
            val bubbles = repo.bubbleList(page.id)
            val keepsPixels = bubbles.none { PageCleaner.cleansable(it) } &&
                StrokeStore.read(repo.files.file(StudioFiles.layer(page.file, StudioFiles.STROKES)))
                    .none { it.mode != BrushMode.RESTORE }
            if (keepsPixels) null else bubbles
        }
        val nothingToRemove = savedBubbles == null
        if (nothingToRemove) return copyOriginalAsClean(page)
        // Decoded mutable on purpose: the cleaner then writes the cleaned pixels into this very page instead of building
        // a second full-page bitmap beside it, which on a page near the phone's budget is the difference between a clean
        // and an OutOfMemoryError. The bitmap is not read again once the layer is written.
        val decodeStarted = System.currentTimeMillis()
        val loaded = try {
            loader.loadMutable(repo.files.file(page.file), settings.current().pagePixelBudget)
        } catch (e: OutOfMemoryError) {
            null
        } ?: return UNREADABLE_PAGE
        val decodeMs = System.currentTimeMillis() - decodeStarted
        val replacedEffects: Set<Long>
        val timing = CleanTiming()
        var traceMs = 0L
        var pngMs = 0L
        var bubbleCount = 0
        var strokeCount = 0
        val pageW = loaded.bitmap.width
        val pageH = loaded.bitmap.height
        try {
            // Speech balloons still shaped as their detected box take the balloon's own outline first: fill, border,
            // cleaning and text then all follow the bubble, not the rectangle around it. The list comes back with the
            // outlines it just found, so the layer is built from those without reading the page again.
            val traceStarted = System.currentTimeMillis()
            val traced = traceBalloons(savedBubbles!!, loaded.bitmap, loaded.scale)
            traceMs = System.currentTimeMillis() - traceStarted
            val bubbles = traced.map { b ->
                if (loaded.scale == 1f) b
                else b.copy(polygon = b.polygon.map { Pt(it.x * loaded.scale, it.y * loaded.scale) }, region = b.region?.let { RegionScale.scale(it, loaded.scale) })
            }
            replacedEffects = bubbles.filter { it.replacesSfxArt }.map { it.id }.toSet()
            val strokes = StrokeStore.scaled(StrokeStore.read(repo.files.file(StudioFiles.layer(page.file, StudioFiles.STROKES))), loaded.scale)
            bubbleCount = bubbles.size
            strokeCount = strokes.size
            val clean = try {
                stages.clean(loaded.bitmap, bubbles, strokes, timing)
            } catch (e: OutOfMemoryError) {
                return OUT_OF_MEMORY
            }
            try {
                val target = repo.files.file(StudioFiles.layer(page.file, StudioFiles.CLEAN))
                val tmp = File(target.path + ".part")
                val pngStarted = System.currentTimeMillis()
                try {
                    tmp.outputStream().buffered().use { clean.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } catch (e: IOException) {
                    tmp.delete()
                    return if (StorageSpace.isFull(e)) STORAGE_FULL else CLEAN_WRITE_FAILED
                }
                pngMs = System.currentTimeMillis() - pngStarted
                if (!tmp.renameTo(target)) {
                    // The layer that is already there is his page as he last saw it, and a retry that deletes it first is
                    // a retry that can lose it: the second attempt goes through the file system's own replace, and a
                    // second failure leaves the old layer exactly where it was.
                    if (runCatching { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isFailure) {
                        tmp.delete()
                        return CLEAN_WRITE_FAILED
                    }
                }
            } finally {
                clean.recycle()
            }
        } finally {
            loaded.bitmap.recycle()
        }
        if (!repo.markCleanIfSfxUnchanged(page.id, replacedEffects)) {
            // Do not give a pending writer's obsolete pixels to review or export, even if the old stage said Cleaned.
            repo.files.file(StudioFiles.layer(page.file, StudioFiles.CLEAN)).delete()
            return CLEAN_INPUT_CHANGED
        }
        // One line for the page, with every step in it. `other` is the total minus the parts that are timed - the
        // database reads, the scaling of bubbles and strokes, the mark - so the numbers add up rather than leaving a
        // gap that could be read as a step. Nothing here is estimated: a step that is not timed is in `other`.
        val total = System.currentTimeMillis() - pageStarted
        val timed = decodeMs + traceMs + timing.pixelsMs + timing.eraseMs + timing.lamaMs + pngMs
        val line = "clean ${pageW}x$pageH bubbles=$bubbleCount strokes=$strokeCount ms=$total " +
            "decode=${decodeMs}ms trace=${traceMs}ms pixels=${timing.pixelsMs}ms erase=${timing.eraseMs}ms " +
            "lama=${timing.lamaMs}ms png=${pngMs}ms other=${(total - timed).coerceAtLeast(0)}ms " +
            "fill=${timing.fill} inpaint=${timing.inpaint} halo=${timing.halo} mask=${timing.mask} " +
            "rejected=${timing.rejected} none=${timing.none} " +
            "strokeClean=${timing.strokeClean} strokeRestore=${timing.strokeRestore}"
        Log.i(TAG, line)
        // The same line where the settings screen can reach it: the app's own log cannot be read on the phone.
        RunLog.add(line)
        return null
    }

    /** The clean layer of a page that has nothing to clean: the original's own bytes, moved in through a `.part` file. */
    private suspend fun copyOriginalAsClean(page: StudioPage): String? = withContext(Dispatchers.IO) {
        val original = repo.files.file(page.file)
        val target = repo.files.file(StudioFiles.layer(page.file, StudioFiles.CLEAN))
        val tmp = File(target.path + ".part")
        try {
            original.inputStream().buffered().use { input ->
                tmp.outputStream().buffered().use { out -> input.copyTo(out) }
            }
        } catch (e: IOException) {
            tmp.delete()
            return@withContext if (StorageSpace.isFull(e)) STORAGE_FULL else CLEAN_WRITE_FAILED
        }
        if (!tmp.renameTo(target)) {
            if (runCatching { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isFailure) {
                tmp.delete()
                return@withContext CLEAN_WRITE_FAILED
            }
        }
        if (!repo.markCleanIfSfxUnchanged(page.id, emptySet())) {
            target.delete()
            return@withContext CLEAN_INPUT_CHANGED
        }
        null
    }

    /**
     * Each speech balloon of the page whose shape is still its detected rectangle is given the balloon's traced
     * outline ([BalloonFit.outline], on the original page in [bitmap], [scale] = bitmap / page pixels). Captions, free
     * text and sound effects keep their rectangle, as does any balloon whose paper cannot be found, and a bubble saved
     * without a region (a box drawn where nothing could be read) is left exactly as it is.
     *
     * Explicit Studio rectangles are tagged in their saved region. Older untagged rectangles cannot be distinguished.
     */
    private suspend fun traceBalloons(bubbles: List<Bubble>, bitmap: Bitmap, scale: Float): List<Bubble> {
        var traced = bubbles
        for (b in bubbles) {
            if (!mayTraceBalloon(b)) continue
            val l = (b.polygon.minOf { it.x } * scale).toInt().coerceIn(0, bitmap.width - 1)
            val t = (b.polygon.minOf { it.y } * scale).toInt().coerceIn(0, bitmap.height - 1)
            val r = (b.polygon.maxOf { it.x } * scale).toInt().coerceIn(l + 1, bitmap.width)
            val bt = (b.polygon.maxOf { it.y } * scale).toInt().coerceIn(t + 1, bitmap.height)
            val w = r - l
            val h = bt - t
            // A bubble whose box is all the shape there is keeps its box, and says so: without the marker every open
            // of the page reads it as still to trace and cleans the whole page again for it.
            if (w < 8 || h < 8) { repo.markBalloonTraced(b.id, b.polygon); continue }
            // A bubble that big, on a phone already holding a page, a model and a clean layer, can run out of
            // memory: that one bubble keeps its box and the page's clean layer is still made.
            val px = try { IntArray(w * h) } catch (e: OutOfMemoryError) { repo.markBalloonTraced(b.id, b.polygon); continue }
            bitmap.getPixels(px, 0, w, l, t, w, h)
            val outline = BalloonFit.outline(px, w, h)
            val polygon = outline?.map { (x, y) -> Pt((x + l) / scale, (y + t) / scale) }
            if (polygon == null || isBox(polygon)) {
                // No paper found, or a balloon that is a rectangle: the box is the shape, and tracing it again would
                // find the same thing.
                repo.markBalloonTraced(b.id, b.polygon)
                continue
            }
            repo.applyTracedBalloon(b.id, b.polygon, polygon)
            // The same outline the database now holds, handed back in the list so the clean layer is built from it
            // without reading the page's bubbles a second time.
            traced = traced.map { if (it.id == b.id) it.copy(polygon = polygon) else it }
        }
        return traced
    }

    /**
     * A page decoded for a run, or null when it cannot be decoded or there is no room to hold it.
     *
     * A page too large for the phone's memory is that page's problem: it fails on its own and the rest of the chapter
     * still runs, instead of one huge strip taking the whole batch down with it.
     */
    private fun loadPage(file: File, budgetPixels: Int): LoadedPage? = try {
        loader.load(file, budgetPixels)
    } catch (e: OutOfMemoryError) {
        null
    }

    /**
     * The chapter's seams: which page carries a unit, and the crop that page sends.
     *
     * [dropped] holds the pages whose unit must not be sent after all - the detector merged the seam's text into a
     * neighbouring region there, so the page keeps that region and the unit would be the same line twice.
     */
    /** What one page's translate step answered: the chapter's context after it, and what did not complete. */
    internal class PageResult(
        val context: List<ContextPair>,
        val fromCache: Boolean,
        /** The page's seam unit has no line: the page carries the rest of its work and this one item is unfinished. */
        val unitMissing: Boolean = false,
        /**
         * The engine answered for the unit and had no line in it: the unit is dropped and the page is finished.
         *
         * Not the same thing as [unitMissing], which is a call that never answered. An answer of nothing is what an
         * engine says about a crop with no legible lettering, and reporting that as a failed page left the join looking
         * like work the run still owed.
         */
        val unitEmpty: Boolean = false,
        /** The hosts of the carried units this request answered, by the place of the page that hosts each one. */
        val carriedAnswered: Set<Int> = emptySet(),
        /**
         * The hosts of the carried units whose reply came back parsed and without them: one chance spent, not a failure.
         *
         * A reply that never arrived - a failed request, a page from the cache - spends nothing, and the unit rides the
         * next page the run still asks.
         */
        val carriedMissed: Set<Int> = emptySet(),
        /**
         * The carried units this pass refused for their own reason - a line no balloon holds, under the floor.
         *
         * They leave the book instead of spending a chance: nothing about them can change by riding another page, and a
         * unit that stays in the book is read again on every page of the chapter.
         */
        val carriedRefused: Set<Int> = emptySet(),
    )

    /**
     * One unit riding a request that is not its host page's: the line the run still owes, carried by a later page.
     *
     * It is stored under [hostPage] and its boundary with [belowPage], never under the page that carried it. [misses] is
     * the number of parsed replies that came back without it; a request that failed spends none.
     */
    internal class SeamCarry(
        val hostPlace: Int,
        val hostPage: StudioPage,
        val belowPage: StudioPage,
        val unitId: String,
        val work: SeamPageWork,
        val crop: IntArray,
        /**
         * Whether the host page's crossing sits in a balloon, decided where that page's balloons were in hand.
         *
         * The page that carries the unit has its own balloons, not the host's: asking again there answers about the
         * wrong page, so the answer travels with the unit.
         */
        val held: Boolean = true,
        var misses: Int = 0,
    )

    internal class ChapterSeams(
        val plan: SeamChapterPlan,
        val crops: Map<Int, IntArray>,
        /**
         * The hosts whose unit a page gives a box up for.
         *
         * A page can be two things at once - the page below one unit and the host of the next - so this is a set and
         * not one host: written as one, the second boundary's host overwrote the first, and a merge on that page
         * dropped the wrong unit.
         */
        val hostsOf: Map<Int, Set<Int>>,
        /**
         * The pages whose unit this run asks again: the rows they host are this run's to answer, with a line or with a
         * failure. Every other unit touching a page this run reads is a unit nothing will replace.
         */
        val plannedHosts: Set<Long> = emptySet(),
        /**
         * The units this run plans, as the two pages each joins and the box it is planned at.
         *
         * [plannedHosts] says which pages are this run's to answer; this says which joins. A unit's id carries its box to
         * the pixel, and a re-read moves a box by a pixel or two, so a unit is recognised by its join - the same two
         * pages, mostly the same box - and never by the id alone: matched by the id, a unit he answered came back as a
         * unit nothing planned the moment the reading moved its box.
         */
        val plannedJoins: List<PlannedJoin> = emptyList(),
        /**
         * The canvases this run has already cut, by the place of the page that hosts them.
         *
         * A unit is cropped twice - once when its page is translated and once when it is carried to the page below - and
         * cutting it twice means reading its rows twice, cleaning them twice and writing the two halves twice. The crop
         * is the same both times: the extent it comes from does not change inside a run. Last, so a caller that builds
         * this positionally keeps building it the way it always did.
         */
        val canvasCrops: MutableMap<Int, IntArray> = HashMap(),
        /**
         * The paper colour each of those canvases was lettered on, by the place of the page that hosts it.
         *
         * Sampled from the cleaned canvas, not from the crop: the crop is the page's own pixels - what the reader reads and
         * what the engine is sent - and its border can be lettering, which is the one colour a fill must not be.
         */
        val canvasFills: MutableMap<Int, Int> = HashMap(),
        /**
         * The line the reader got off each unit's own crop, by the place of the page that hosts it.
         *
         * A unit crosses a join, so neither page's own read covers it: its crop is read on its own, once, in the pass
         * that runs after the units are known - not inside the translating pass, where a page the cache answered never
         * reached the read at all. Last, so a caller that builds this positionally keeps building it as it always did.
         */
        val unitSources: MutableMap<Int, String> = HashMap(),
        /**
         * Where each canvas was cut, by the place of the page that hosts it: its first column on the page, and the page
         * row its first row is. A page box becomes a canvas box by those two numbers, and the translating pass builds the
         * unit's region from the page's own - so it needs them, and the canvas itself is cut before it asks.
         */
        val canvasOrigins: MutableMap<Int, Pair<Int, Int>> = HashMap(),
    ) {
        val dropped = HashSet<Int>()

        /** One unit a run plans: the two pages it joins, and the box it is planned at in the band's own coordinates. */
        class PlannedJoin(val hostPageId: Long, val belowPageId: Long, val box: IntRect)

        /**
         * What the reader found on a page this pass read, in the page's own order.
         *
         * Kept here rather than read back from the store because the store no longer holds the boxes the unit owns - the
         * page gave them up - and those are exactly the boxes an ambiguous boundary is asked about. The same list is
         * what a boundary that turns out not to be a cut gives back to the page, in its own reading order. A page's entry
         * is dropped as soon as the boundary above it is answered, so the pass holds two pages at most.
         */
        val boxes = HashMap<Int, ReadBoxes>()

        /** The units a merge on [place] invalidates: every host whose box this page gave up. */
        fun unitsOf(place: Int): Set<Int> = hostsOf[place] ?: setOf(place)
    }

    /**
     * A page as the seam scan needs it: its file and its pixel size.
     *
     * The size is the one the import recorded, so a page is not decoded to learn it; a row that never got one is read
     * from the file's header alone.
     */
    private fun seamPageOf(page: StudioPage): SeamPage? {
        val file = repo.files.file(page.file)
        if (!file.isFile) return null
        var width = page.width
        var height = page.height
        if (width <= 0 || height <= 0) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
            width = bounds.outWidth
            height = bounds.outHeight
        }
        if (width <= 0 || height <= 0) return null
        return SeamPage(file, width, height, page.file)
    }

    /**
     * Scans the chapter's pages for seams and binds each one to its page, or null when the switch is off.
     *
     * Nothing is read when the switch is off, and nothing is read when the scan finds no unit, which is the app as it
     * behaves today. The scan costs one strip read per page and runs before the read pass, so a page's own detection
     * knows which boxes to give up.
     */
    /**
     * The pages this run reads: the ones that need it, and every page a unit joins.
     *
     * A unit exists only where both of its pages give their box up, and a page this run does not read keeps its box - so
     * a chapter read before the switch was turned on would scan its boundaries and find none of them its own. Those
     * pages are read again even when they already carry a reading; the rest of the chapter is left as it is.
     */
    internal fun pagesToRead(
        chapterPages: List<StudioPage>,
        selected: (StudioPage) -> Boolean,
        needsReading: (StudioPage) -> Boolean,
        unitPageIds: Set<Long>,
    ): List<StudioPage> = chapterPages.filter { selected(it) && (needsReading(it) || it.id in unitPageIds) }

    /** What the scan found, before the run decides which of it is its own. */
    private class ScannedSeams(
        val stage: SeamScanStage,
        val seamPages: List<SeamPage>,
        val seamPlaces: List<Int>,
        val indexOf: Map<SeamPage, Int>,
        val hits: List<SeamScanStage.SeamHit>,
        val boundaries: Int,
        val startedAt: Long,
    )

    /**
     * Scans the chapter's boundaries once, and writes one line about it whatever it finds.
     *
     * A zero in the exposure and a scan that never happened read the same in a log that only writes what it found, and
     * that is what made a switch that went nowhere look like a chapter with no seam in it. So the line is written for
     * every chapter: what was scanned and what carried something, or why the scan did not run at all.
     *
     * [on] is this run's answer - the sheet's when it has one, the stored setting otherwise - and [asked] says which of
     * the two it was, so the line names the thing that turned it off.
     */
    /**
     * Whether the unit on this boundary is already answered: a line stored for it, or a join he accepted or ignored.
     *
     * A page a unit joins is read again on every run so the unit can exist at all, but a unit that is already answered
     * has nothing to be read for - and reading a page clears its TRANSLATED and CLEANED stages, so the page is translated
     * and cleaned again for a join nothing is owed on. Pressing ignore on the last two units of a chapter re-ran thirteen
     * pages of it, LaMa included. An answered unit leaves the run the way an ignored one always did.
     */
    private suspend fun unitAnswered(pages: List<StudioPage>, scan: ScannedSeams, hit: SeamScanStage.SeamHit): Boolean {
        val unit = hit.ownership.unit ?: return false
        val host = pages.getOrNull(scan.indexOf[hit.candidate.above] ?: return false) ?: return false
        val below = pages.getOrNull(scan.indexOf[hit.candidate.below] ?: -1)
        // By the join and not by the box to the pixel: an ordinary re-read moves a box a pixel or two, and a unit he
        // answered is the same join whichever box this scan gave it.
        val row = seamRowFor(host, below, unit.line) ?: return false
        if (row.accepted || row.ignored) return true
        val layer = SeamLayers(repo.files).read(host.file)
            .firstOrNull { it.id == row.unitId && it.target.isNotBlank() } ?: return false
        val problem = layerProblem(layer, host.file, below?.file) ?: return true
        // Not an answer, and said so: a layer the export cannot draw once is a layer this run cleans again, and a
        // chapter that reads its join pages on every run for ever is a thing to see in the log rather than to guess at.
        RunLog.add("seam: page ${host.index} unit ${row.unitId} is read again: its stored layer has $problem")
        return false
    }

    /**
     * What keeps a stored layer from answering this build, or null when it answers.
     *
     * The question is what the export would draw, so it is asked of the disk and not of the layer's own fields. A layer
     * written by 0.10.4 names neither half, and both files are usually still beside their pages: the export reads them
     * by path and draws the line once, so the unit is answered and its pages are left alone. Judged on the fields, that
     * layer was called a one-half layer and its two join pages were read, translated and cleaned again - and when that
     * pass merged again, or its clean did not land, nothing ever wrote the names, so every run after it did the same.
     * That is the thirteen-page re-run he reported.
     *
     * One half is the case that is not an answer: the fit then sees half a balloon and sets the whole line inside it,
     * once per page. No half at all is fine - the export draws the layer's fill under the line instead.
     *
     * The style is judged on the paper the line will be set on: the layer's own fill when it measured one, and nothing
     * when it did not, because a transparent fill is measured from the cleaned half at draw time and a style is dropped
     * there when it does not read.
     */
    internal fun layerProblem(layer: SeamLayer, hostFile: String, belowFile: String?): String? {
        // The halves the export will draw, counted by the same rule the export draws them with: a half the layer names,
        // or the path the pass stores it at, per side. Counted per field instead, a layer that named one half and had the
        // other beside its page was answered for two halves while the export drew one - the whole line inside half a
        // balloon, once per page, and nothing would ever read that unit again.
        val halves = SeamLayers(repo.files).halves(layer, hostFile, belowFile)
        if (halves.size == 1) return "one half of its cleaned balloon on disk"
        val filled = ((layer.fillColor ushr 24) and 0xFF) != 0
        // No half and no fill: the export draws neither the cleaner's pixels nor a fill under the line, so the page's own
        // source lettering stays there - and a style is then judged against nothing, which lets the white lettering that
        // was picked for a white balloon sit on the white paper it was picked against. The same white-on-white, arrived
        // at the other way, so the unit is read again.
        if (halves.isEmpty() && !filled) return "no cleaned half and nothing to cover the page's own lettering"
        if (filled && layer.style?.let { !styleReadsOn(it, layer.fillColor) } == true) {
            return "a style that does not read on its fill"
        }
        return null
    }

    private suspend fun scanSeams(
        pages: List<StudioPage>, cfg: TranslateConfig, on: Boolean, asked: Boolean,
    ): ScannedSeams? {
        if (!on) {
            RunLog.add("seam: scan not run: the switch is off (${if (asked) "this batch" else "the setting"})")
            return null
        }
        val seamPages = ArrayList<SeamPage>()
        // The page each seam page came from: a page with no file is left out of the scan, so the scan's own places are
        // not the chapter's, and the boundaries this run may scan are read off these.
        val seamPlaces = ArrayList<Int>()
        val indexOf = HashMap<SeamPage, Int>()
        for ((i, page) in pages.withIndex()) {
            val seamPage = seamPageOf(page) ?: continue
            seamPages += seamPage
            seamPlaces += i
            indexOf[seamPage] = i
        }
        if (seamPages.size < 2) {
            RunLog.add("seam: scan not run: ${seamPages.size} page(s) of ${pages.size} with a file")
            return null
        }
        val source = stages.seamTextSource(cfg.src)
        if (source == null) {
            RunLog.add("seam: scan not run: the engine has no text source for ${cfg.src.code}")
            return null
        }
        val stage = SeamScanStage(SeamConfig.PROVISIONAL, SeamOwnershipConfig.PROVISIONAL)
        // What this process already knows about a boundary, by the things that can change its answer.
        val scope = "${SeamConfig.PROVISIONAL}|${SeamOwnershipConfig.PROVISIONAL}|${cfg.src.code}"
        val keyOf = { a: SeamPage, b: SeamPage ->
            "$scope|${a.file.path}|${a.file.length()}|${a.file.lastModified()}|" +
                "${b.file.path}|${b.file.length()}|${b.file.lastModified()}"
        }
        if (seamScanCache.size > SEAM_SCAN_CACHE_MAX) seamScanCache.clear()
        // Neighbours in the scan are not neighbours in the chapter: a page with no file is left out of the scan, and the
        // pages on either side of it then sit next to each other in the list. A boundary is the chapter's only when the
        // two scan pages it joins were neighbours in the chapter as well. The list itself is never shortened - two pages
        // that are not neighbours must not be compared as one boundary.
        val neighbour = { i: Int -> seamPlaces.getOrNull(i + 1) == seamPlaces[i] + 1 }
        val boundaries = (0 until (seamPages.size - 1).coerceAtLeast(0)).count(neighbour)
        val startedAt = System.currentTimeMillis()
        val hits = runCatching {
            stage.scan(seamPages, source, neighbour, seamScanCache, keyOf)
        }.getOrElse {
            // A chapter whose strips cannot be read is a chapter with no seams, never a chapter that does not run.
            // What failed and where: a scan that threw is a fact about this chapter, and the class alone sent a hunt
            // through the whole scan the last time it happened.
            val where = it.stackTrace.firstOrNull { f -> f.fileName != null }?.let { f -> " at ${f.fileName}:${f.lineNumber}" }
            RunLog.add(
                "seam: scan failed: ${it.javaClass.simpleName}${it.message?.let { m -> ": $m" } ?: ""}" +
                    " on ${seamPages.size} page(s)${where ?: ""}",
            )
            return null
        }
        val detector = source as? DetectorSeamTextSource
        // One line per boundary that had something to say, before the chapter's own line: the verdict and the reason it
        // was reached. A clean boundary with nothing on it is the common case and says nothing; a skipped one, an aligned
        // one, a cut and one decided by its text are exactly the boundaries a reader needs to see when the count is zero.
        val verdicts = stage.boundaries
        // A clean boundary with nothing on it is the common case and says nothing; a clean one that still has a reason
        // - aligned strips, a text pair that decided it - is exactly the boundary a reader needs when the count is zero.
        verdicts
            .filterNot { line -> line.contains("verdict=clean") && !line.contains("reason=") }
            .forEach { RunLog.add(it) }
        val kinds = verdicts.groupingBy { it.substringAfter("verdict=").substringBefore(' ') }.eachCount()
        RunLog.add(
            // The source of the answer is named with the numbers: "the switch is off" is only useful beside which
            // switch was read, and a batch's answer and the stored setting are two different switches.
            "seam: scan on=${if (asked) "this batch" else "the setting"} pages=${seamPages.size} " +
                "boundaries=$boundaries carried=${hits.size} " +
                "verdicts=" + (if (kinds.isEmpty()) "none" else kinds.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }) + " " +
                "(${System.currentTimeMillis() - startedAt}ms, ${stage.stats.fromMemory} from memory, " +
                "${stage.stats.strips} strip(s) read, ${detector?.calls ?: 0} detector call(s))",
        )
        return ScannedSeams(stage, seamPages, seamPlaces, indexOf, hits, boundaries, startedAt)
    }

    /**
     * The box the plan would give one hit's unit: the element's line grown by the crop margin, inside the strip band.
     *
     * It is the same box [planChapterSeams] builds, which is what lets a stored row be compared with a hit: the row keeps
     * the box, and a re-run of the same chapter builds the same one for the same join.
     */
    private fun tightOf(hit: SeamScanStage.SeamHit): IntRect? {
        val unit = hit.ownership.unit ?: return null
        return unitGeometryOf(
            hit.candidate.above.width, hit.candidate.above.height,
            hit.candidate.below.width, hit.candidate.below.height,
            unit.line, SeamConfig.PROVISIONAL.stripRows, SEAM_CROP_MARGIN_PX,
        )?.tight
    }

    /**
     * The units this run can carry, from what the scan found: a boundary whose two pages are both read this run.
     *
     * Both pages give a box up - a line cut in two has ink on both sides - so both must be read: a unit whose page below
     * was detected before this run would have its box left in that page's own regions, and the same line would be sent
     * twice, once as the page's and once as the unit's.
     */
    private suspend fun bindSeams(scanned: ScannedSeams, pages: List<StudioPage>, reading: Set<Long>): ChapterSeams? {
        val indexOf = scanned.indexOf
        val usable = scanned.hits.filter { hit ->
            val host = pages.getOrNull(indexOf[hit.candidate.above] ?: -1)
            val below = pages.getOrNull(indexOf[hit.candidate.below] ?: -1)
            host != null && below != null && host.id in reading && below.id in reading
        }.filter { hit ->
            // A unit he answered as not wanted is not built: its boxes are not taken from either page, it is not read, and
            // it does not come back as an unfinished item. The row is the record, and the row is compared by the box it
            // stored - the same box the plan would give the unit - so the answer survives a re-run of the same chapter.
            val host = pages.getOrNull(indexOf[hit.candidate.above] ?: -1) ?: return@filter true
            val ignored = repo.seamRows(host.id).filter { it.ignored }
            if (ignored.isEmpty()) return@filter true
            val tight = tightOf(hit) ?: return@filter true
            // By overlap, not by the box to the pixel: an ordinary re-read moves a box a few pixels, and his answer about
            // the join must survive that. The two boxes have to be mostly the same box - half of the smaller one, in both
            // directions - which is the same join and not the one beside it.
            ignored.none { row ->
                sameJoin(IntRect(row.boxLeft, row.boxTop, row.boxRight, row.boxBottom), tight)
            }
        }
        if (usable.isEmpty()) {
            // Said even when nothing came of it: a chapter with no seam and a scan that saw no boundary look the same in
            // a log that only writes what it found, and the difference is the whole point of the trial.
            // The verdicts are not a zero here: nothing was planned, so nothing was judged. Saying "cut=0" would be a
            // number about a measurement that never happened.
            RunLog.add(
                "seam: 0 unit(s) from ${scanned.boundaries} boundary(ies), ${scanned.hits.size} carried something, " +
                    "${reading.size} page(s) read this run; verdicts=not judged (no unit planned)",
            )
            return null
        }
        val plan = planChapterSeams(
            usable.map { it.candidate to it.ownership },
            pageIndex = { indexOf[it] },
            stripRows = SeamConfig.PROVISIONAL.stripRows,
            marginPx = SEAM_CROP_MARGIN_PX,
        )
        // One line per chapter, whatever it found: the units the scan carries, the pages that gave a box up for them,
        // and how many boundaries the ink found under it all.
        // The short lines are counted here, with the units: they crossed the join and were refused for being too short to
        // be a unit of their own, so the chapter's own line says how much of the scan went that way.
        val short = scanned.hits.count { it.ownership.shortLine }
        RunLog.add(
            "seam: ${plan.unitCount} unit(s) on ${plan.pageCount} page(s) from ${scanned.boundaries} boundary(ies), " +
                "${scanned.hits.size} carried something, $short short line(s) left on their pages",
        )
        if (plan.isEmpty) return null
        val hostsOf = HashMap<Int, MutableSet<Int>>()
        for (hit in usable) {
            val host = indexOf[hit.candidate.above] ?: continue
            val below = indexOf[hit.candidate.below] ?: continue
            hostsOf.getOrPut(below) { mutableSetOf() } += host
            hostsOf.getOrPut(host) { mutableSetOf() } += host
        }
        val crops = scanned.stage.crops(scanned.seamPages, plan, usable)
        val plannedHosts = pages.indices.filter { plan.workFor(it).isNotEmpty() }.mapTo(HashSet()) { pages[it].id }
        // The same answer by the join itself: a re-read keeps the units it plans and forgets the ones it does not, and a
        // join is two pages and a box, not an id with a box written into it.
        val plannedJoins = pages.indices.flatMap { place ->
            val below = pages.getOrNull(place + 1) ?: return@flatMap emptyList()
            plan.workFor(place).map { ChapterSeams.PlannedJoin(pages[place].id, below.id, it.tight) }
        }
        return ChapterSeams(plan, crops, hostsOf, plannedHosts, plannedJoins = plannedJoins)
    }

    /** Detects and reads one page and saves its bubbles; later stages are cleared (they belonged to the old ones). */
    internal suspend fun readPage(
        page: StudioPage, cfg: TranslateConfig, read: Boolean,
        seams: ChapterSeams? = null, place: Int = -1,
    ): ReadBoxes? {
        val loaded = loadPage(repo.files.file(page.file), cfg.pagePixelBudget)
        if (loaded == null) {
            repo.recordPageFailure(page.id, encode(EngineFailure.Unavailable(cfg.engineId, UNREADABLE_PAGE)))
            return null
        }
        // A page that carries a seam gives up the boxes the unit owns, and says so when the detector merged the unit's
        // text into a neighbouring region: the page keeps that region and the unit is dropped for this boundary.
        // The boxes are page pixels and the bitmap may be a reduced one: a box handed over unscaled lands outside the
        // image on a page the loader halved.
        val ignore = seams?.plan?.ignoreFor(place).orEmpty().map { it.scale(loaded.scale) }
        val merged = ArrayList<IntRect>()
        // Every region the reader found, in reading order, before the unit's own are taken out: what the page gets back
        // when the boundary above it is not a cut.
        val all = ArrayList<TextRegion>()
        // A re-read decides this page's seams again, and the units stored beside it belong to the reading that just went.
        // A unit this run plans is left as it is: a line stored for it is an answer, and a unit with no line is this run's
        // to answer at the box it was planned at. The rest - a unit whose box this reading no longer gives, so nothing
        // will replace it - go from both of their pages and stay unfinished, because half a line drawn on one side of a
        // join reads as a finished line.
        // The run's own answer, not only the stored one: a batch that turned the switch on reads its pages' old units
        // as units of a reading that has just gone.
        if (seams != null || settings.current().seamsEnabled) {
            runCatching {
                val planned = seams?.plannedJoins.orEmpty()
                repo.rereadSeams(
                    page.id, seams?.plannedHosts.orEmpty(),
                    kept = { row -> row.accepted || row.ignored || row.joinsOne(planned) },
                    reason = encode(EngineFailure.Unavailable(cfg.engineId, SEAM_READ_AGAIN)),
                )
            }.onFailure { RunLog.add("seam: the units beside page ${page.index} could not be forgotten (${it.javaClass.simpleName})") }
        }
        val regions = try {
            val found = if (ignore.isEmpty()) stages.detect(loaded.bitmap, cfg)
            else stages.detectWithSeam(loaded.bitmap, cfg, ignore, merged, all)
            if (merged.isNotEmpty()) {
                seams?.dropped?.addAll(seams.unitsOf(place))
                // Why a unit never reached an engine, in numbers: the region the detector found, the box the unit was
                // planned at, and how far the region reaches past it on each side. Without this line a chapter could say
                // a join was merged and nothing could say which side gave way or by how much.
                val work = seams?.plan?.workFor(place)?.firstOrNull()
                val tight = work?.tight
                if (tight != null && work != null) {
                    // Both boxes in the page's own pixels, and the same page's: the detector answered on the bitmap it was
                    // given, which on a long page is a reduced one, and the unit's box is in the band's rows and columns.
                    // Read in two spaces, "past left" was a difference of two different scales - a number nobody could
                    // check against the row it is about. The unit's box is turned into the page's own by the same rule the
                    // row's own box is read back with.
                    val pageWidth = (loaded.bitmap.width / loaded.scale).toInt()
                    val unitOnPage = bandToAbovePage(
                        tight, work.band.width, pageWidth, work.band.seamRowInBand, work.band.abovePageHeight,
                    )
                    val why = merged.joinToString("; ") { r ->
                        // A box, not a region: the detector's own box is an IntRect, and RegionScale.rect is what
                        // takes one back to the page's pixels.
                        val region = RegionScale.rect(r, 1f / loaded.scale)
                        "region=${region.left},${region.top},${region.width}x${region.height} " +
                            "unit=${unitOnPage.left},${unitOnPage.top},${unitOnPage.width}x${unitOnPage.height} " +
                            "past left=${unitOnPage.left - region.left} top=${unitOnPage.top - region.top} " +
                            "right=${region.right - unitOnPage.right} bottom=${region.bottom - unitOnPage.bottom}"
                    }
                    RunLog.add("seam: page ${page.index} merged the unit's box into a neighbouring region: $why")
                }
            }
            found.map { RegionScale.scale(it, 1f / loaded.scale) }
        } catch (e: UnreadableCrops) {
            // A page whose text could not be read at all fails as a page, the same way one that cannot be decoded does,
            // and the run's own three-in-a-row rule decides whether that is this page or this engine. It used to come
            // back with no bubbles, be stamped done, and be exported with its source lettering still on it.
            repo.recordPageFailure(page.id, encode(EngineFailure.Unavailable(cfg.engineId, UNREADABLE_PAGE)))
            return null
        } finally {
            loaded.bitmap.recycle()
        }
        // The row is read again before it is written: [page] came from the list the pass started with, and a page
        // deleted or edited while this one was being read is kept as it is now rather than brought back from there.
        val latest = repo.getPage(page.id) ?: return null
        val stagesNow = latest.stages - CLEARED_BY_READING + StudioStage.DETECTED + (if (read) setOf(StudioStage.READ) else emptySet())
        repo.saveDetection(latest.copy(stages = stagesNow, failed = null), bubblesOf(page.id, regions, SfxRenderer.modeOf(cfg.sfxMode)))
        // Everything the reader found, in page pixels, in the page's own order: the kept list and the list that the
        // unit's boxes were taken from.
        val before = if (all.isEmpty()) regions else all.map { RegionScale.scale(it, 1f / loaded.scale) }
        return ReadBoxes(regions, before)
    }

    private suspend fun ocrRegion(bubble: Bubble, loaded: LoadedPage, cfg: TranslateConfig): Bubble {
        val region = requireNotNull(bubble.region)
        val rect = RegionScale.rect(region.bbox, loaded.scale)
        val ocr = RegionScale.scale(stages.read(loaded.bitmap, rect, cfg, bubble.kind), 1f / loaded.scale)
        return bubble.copy(
            sourceText = ocr.text,
            sourceFromCrop = false,
            // Keep the detected geometry, colour and container. Only the reading came from the OCR crop.
            region = region.copy(text = ocr.text, state = ocr.state, lines = ocr.lines),
        )
    }

    /** For a text engine, OCR the existing regions instead of detecting new bubbles and losing their identity. */
    private suspend fun readExistingRegions(page: StudioPage, cfg: TranslateConfig): ReadBoxes? {
        val stored = repo.bubbleList(page.id)
        val sources = stored.filter { bubble ->
            !bubble.ignored && bubble.translationOwner == TranslationOwner.AUTO &&
                bubble.region?.let { !it.unreadable && (it.unread || it.text == bubble.sourceText) } == true
        }
        val refreshed = if (sources.isEmpty()) emptyList() else {
            val loaded = loadPage(repo.files.file(page.file), cfg.pagePixelBudget)
            if (loaded == null) {
                repo.recordPageFailure(page.id, encode(EngineFailure.Unavailable(cfg.engineId, UNREADABLE_PAGE)))
                return null
            }
            try {
                sources.map { bubble -> bubble to ocrRegion(bubble, loaded, cfg) }
            } finally {
                loaded.bitmap.recycle()
            }
        }
        repo.saveChapterTranslationStep(page.id, StudioStage.READ, refreshed)
        // A page an earlier run detected gives up the same boxes, and its stored list no longer holds the ones the unit
        // took. The rows read at the top of this call are what there is to ask about then - one query, not two - and a
        // page nothing was taken from is its own list, so nothing is given back.
        val boxes = stored.mapNotNull { it.region }
        return ReadBoxes(boxes, boxes)
    }

    /** Translates one page's automatic text; the saved rows, in page order, supply continuity to the next page. */
    /** A translated page: the lines the next page continues from, and whether the cache answered instead of the engine. */
    internal suspend fun translatePage(
        page: StudioPage, cfg: TranslateConfig, prior: List<ContextPair>,
        seams: ChapterSeams? = null, place: Int = -1,
        /** The page after this one in the chapter: it draws the lower half of this page's unit. */
        nextPage: StudioPage? = null,
        /** The units the run still owes a line, riding this request because its page is the next one it asks. */
        carry: List<SeamCarry> = emptyList(),
    ): PageResult {
        val bubbles = repo.bubbleList(page.id).filter { !it.ignored && it.translationOwner == TranslationOwner.AUTO }
        // The unit this page carries: its own id (the page's, the seam's box and the band it came from), so the reply
        // cannot be confused with one of the page's own items. The bitmap is the crop the scan cut, nothing re-read.
        val work = seams?.plan?.workFor(place)?.firstOrNull()
        // The join carries a unit only when it separated something: a line with half of itself on each page, or a balloon
        // it cut with lettering on both sides. The answer was asked at the end of the read pass, where both pages' text is
        // in hand, and is read here: a boundary nothing answered keeps the behaviour it has today and the run says so in
        // its log. Art crossing a join belongs to its page, which is what this guard leaves it as.
        val crossingsAreArt = work != null && seams?.plan?.judgedCut(place) == false
        // A unit the pass took out before building anything, for one of two reasons. A boundary with no crop is neither:
        // it is a unit that could not be cut, and it has its own row.
        // A merge and a verdict are two different answers: the detector gave the unit's box to a neighbouring region, or
        // the reader judged the crossing art and the page keeps it. Both leave nothing built here, and the count keeps
        // them apart because they mean different things about the page.
        val merged = place in (seams?.dropped ?: emptySet<Int>())
        // The join this page hosts, before anything is cut: its id is its two pages and its box, and both are known here.
        // The id is the count's too, and the count names a merge and a verdict as the answers they are - so it is the
        // work's id even when the join is one of those two and nothing is asked for it.
        val workId = work?.let { seamUnitId(page, it.tight) }
        val joinId = workId?.takeIf { !merged && !crossingsAreArt }
        // A unit this page already carries, in the language being read, is not read again: a retry of a page is a retry
        // of the page's own work, and a line already at the join is a line already answered.
        // The line this join already has, whatever box it was filed under: a re-read moves a box by a pixel or two, and a
        // unit answered at the old box is still answered at the new one.
        val stored = work?.takeIf { joinId != null }?.let { it ->
            SeamLayers(repo.files).read(page.file).firstOrNull { layer ->
                // A layer with no line is the geometry a pass left for a unit it could not answer, not an answer: read
                // as one, the next run would skip the unit it still owes a line and leave it unfinished forever.
                layer.target.isNotBlank() && layer.tgt == cfg.tgt.code && sameJoin(boxOf(layer), it.tight)
            }
        }
        if (stored != null) exposure.record(SeamExposure.Kind.STORED, workId.orEmpty(), page.index)
        // A unit he accepted as it is is his answer about that join: nothing is asked for it, and a line built here would
        // be drawn over the page he said to leave alone. Read before anything is cut or sent, so his answer costs him no
        // call and no clean: cutting the crop cleans the canvas and writes the two halves of the export layer, and a join
        // that is already answered has nothing to clean for.
        // Matched by the join, not by the id the box is written into: a re-read moves a box by a pixel or two, and his
        // answer is about the join. Asked by id, the moved box read as a unit nobody had answered, so the run cut it,
        // asked for it and lettered a line over the answer he gave.
        val answeredUnit = joinId != null && work?.let { seamRowFor(page, nextPage, it.tight)?.accepted == true } == true
        // The element's own rows when the pass gave it an extent, the scan's strip slices otherwise.
        val crop = if (joinId == null || stored != null || answeredUnit) null
        else work?.let { canvasCrop(it, page, nextPage, place, seams) } ?: seams?.crops?.get(place)
        val unit = work?.takeIf { crop != null && joinId != null }
        if (work != null && unit == null) {
            when {
                merged -> exposure.record(SeamExposure.Kind.MERGED, workId.orEmpty(), page.index)
                crossingsAreArt -> exposure.record(SeamExposure.Kind.ART_REMOVED, workId.orEmpty(), page.index)
            }
        }
        val unitId = if (unit != null) joinId else null
        var seamJob: SeamJob? = null
        var seamBitmap: Bitmap? = null
        // The paper colour the unit's line is lettered on, sampled from the crop's own border here, where the crop is
        // known to be there. The layer is built inside a lambda that cannot see that, so the colour travels with it.
        var seamFill = 0
        // An engine that does not read pictures is sent the unit's line as text, read off the same crop by the app's own
        // OCR - the reader every bubble already goes through. The line then rides the page's own call as one more region.
        var unitText: String? = null
        // The same line, kept whatever the engine is: a picture engine answers with the translation and no source, and a
        // unit whose source is empty is a unit the review screen shows with a translation and nothing it was written for.
        // The OCR reading is already here for every engine, so it is what the layer stores when the engine says nothing.
        var unitSource: String? = null
        // A unit refused for carrying too short a line on art: the page keeps its box, and the run does not record the
        // unit as one that was asked and came back empty.
        var refusedShort = false
        // The carried units this pass refuses for the same reason, by the place of the page that hosts them.
        val carriedRefused = HashSet<Int>()
        // Whether this page's crossing sits in a balloon: the floor its line is held to, and a fact the unit's row keeps
        // so a retry can apply the same floor without a plan or a read pass.
        val held = judgedInABalloon(place, seams)
        if (unit != null && crop != null && stored == null && !answeredUnit) {
            // The paper the line is lettered on, from the cleaned canvas where the lettering was inpainted away: the
            // crop is the page's own pixels now, and a fill sampled from those can land on the very ink it replaces.
            seamFill = seams?.canvasFills?.get(place) ?: fillColourInArgb(
                crop, unit.tight.width, IntRect(0, 0, unit.tight.width, unit.tight.height),
            )
            // The crop is read once, for every engine, before the branch that decides how the unit travels: the floor
            // and the exposure count are the same policy whether the engine is sent a picture or the text the app read
            // for it. Read inside the branch, a picture engine would have had neither, and the policy would have
            // changed with the engine the chapter happened to use.
            // The line the units pass already read off this crop: read again here it would be the same OCR run twice for
            // a picture engine, and the pass exists so a page the cache answers still has its unit read.
            val read = seams?.unitSources?.get(place) ?: readUnitText(crop, unit, cfg)
            unitSource = read
            val letters = read?.let { SeamAmbiguity.lettersIn(it) } ?: 0
            // The floor is the policy's own ladder, applied here because this is the pass that knows the balloons: a
            // balloon carries from one letter, lettering on the art needs four, and a crop with no letters at all carries
            // nothing either way. The unit is left on its page: nothing is sent for it, and the run says so instead of
            // recording a unit that carries nothing.
            val floor = if (held) SEAM_MIN_LETTERS_IN_A_BALLOON else SEAM_MIN_LETTERS_OUTSIDE_BALLOON
            // A crop the reader found nothing legible in has no letters, and no letters is the bottom of the ladder: it is
            // refused like any other line under the floor, on every engine and whether or not the page has a bubble of
            // its own. Read as "no line" instead, a text engine would leave the page unfinished for a unit it never sent,
            // and a picture engine would send the empty crop and pay for it.
            val refused = letters < floor
            // Exposure, not a guard. The reader can turn art into a line, and a boundary whose line no balloon holds is
            // where that line would be invented. Every boundary the plan answered is recorded with the reason it was
            // answered on, the letters its crop gave back and what became of it, so a run on real pages leaves a
            // denominator behind: how many lines came off art, and how many of them the floor kept out.
            val why = seams?.plan?.judgedWhy(place)
            val ink = work.crossings.joinToString(",") { "x${it.rect.left}..${it.rect.right}" }
            RunLog.add(
                // An unanswered boundary is recorded as unanswered rather than left out: a boundary nothing judged
                // carries a unit on its own, and a counter that skipped it would report a denominator that is smaller
                // than the number of units it is a denominator for.
                // The line counts the characters it read and quotes none of them: a count is what the denominator
                // needs, and a log that copies a page's own text is the page leaving the app's keeping.
                "seam: exposure page ${page.index} why=${why ?: "unjudged"} letters=$letters " +
                    "result=${if (refused) "refused" else "kept"} over ink at $ink, " +
                    "text-chars=${read?.length ?: 0}",
            )
            exposure.record(
                SeamExposure.Kind.NOT_STORED, unitId.orEmpty(), page.index,
                if (refused) "result=refused" else "result=kept",
            )
            if (refused) {
                // The floor and where the crossing sits, not a guess at either: a balloon's line is held to one letter
                // and the art's to four, and a line that says "outside a balloon" whatever the boundary was is the line
                // that sent the first reading of this chapter looking for a balloon that was there all along.
                RunLog.add(
                    "seam: page ${page.index} unit ${if (held) "in a balloon" else "outside a balloon"} reads " +
                        "$letters letter(s), under a floor of $floor: left on its page",
                )
                refusedShort = true
            }
            if (refused) {
                // Nothing is sent and nothing is drawn for it.
            } else if (cfg.readsCrops) {
                seamBitmap = Bitmap.createBitmap(unit.tight.width, unit.tight.height, Bitmap.Config.ARGB_8888)
                seamBitmap.setPixels(crop, 0, unit.tight.width, 0, 0, unit.tight.width, unit.tight.height)
                RunLog.add("seam: page ${page.index} unit sent as a picture")
            } else {
                unitText = read
                RunLog.add(
                    if (unitText == null) "seam: page ${page.index} unit sent as text, but the OCR found nothing"
                    else "seam: page ${page.index} unit sent as text (${unitText.length} chars)",
                )
            }
        }
        // The line the OCR read off the crop, when there is one: a val of its own, because the request below is built in
        // a lambda and a captured var cannot be smart-cast there.
        val unitLine = unitText
        // The unit's region is the detector's, found on the unit's own canvas and built into a Bubble by the same
        // [bubblesOf] a page's regions go through - not a box assembled here out of the two halves' regions. A page's
        // bubble carries the detector's lines, colours and size, and so does the unit's; the seam flag, which lives on
        // the region because a Bubble has no field for it, is the one thing that says this line is a join's.
        // The unit's own reading, once: the detector on its canvas is the same call a page's bubbles are found by, and
        // both the request's region and the layer's lines come from it. Assembled twice - the region from the canvas and
        // the lines from the two halves' regions - a line the seam cuts through entered as two halves, and each half's
        // height dragged the average down: the unit was then lettered at a size no page bubble of that balloon gets.
        val unitDetected = if (unit != null && unitId != null && !refusedShort) unitRegionOnCanvas(page, unit, cfg) else null
        // A unit under the floor is not sent at all, and a unit a picture engine is sent goes as its crop alone: a region
        // is what carries a line to an engine that reads text, and a picture engine reads the crop itself, so a region
        // built for one sends the same unit twice - once as an item and once as the job - and the item's answer is the
        // one that lands. Those two are the only reasons this is null.
        val unitRegion = if (unitDetected != null && unitLine != null) {
            val bubble = bubblesOf(page.id, listOf(unitDetected)).single()
            val asked = bubble.copy(sourceText = unitLine)
            // No scale: the canvas is cut at the pages' own pixels ([unitCanvas] says why), so the region the detector
            // gave on it is already in the page pixels everything after the crop is in.
            RegionScale.scale(regionOf(asked), 1f)
        } else {
            null
        }
        // The lines the export letters the unit by, and the size they measure - the detector's own, the same ones the
        // region above carries. A region the canvas could not be found for keeps none: its box is the unit's planned box
        // in the band's rows, and the reader's lines are in the pages' rows, so handing them over would be one region
        // holding two spaces. The export then estimates from the box, which is what it always did for a unit nobody
        // could read.
        val unitRead = unitDetected?.takeIf { it.lines.isNotEmpty() }
        val unitLines = unitRead?.lines
        val unitGlyphPx = unitRead?.fontSizePx
        // The unit's own box goes with the job, once the box exists: the page's cache entry is keyed by its items' boxes,
        // and the unit rides that request as its last item - without the box the entry cannot hold the unit's line.
        val picture = seamBitmap
        // The picture is what a picture engine is asked for, and it exists whether or not the app read a line for the unit:
        // the box is what the page's cache entry needs, and it goes along when there is one.
        if (picture != null) {
            seamJob = SeamJob(unitId.orEmpty(), picture, region = unitRegion)
        }
        // The units this page carries for pages the run has already passed. Each is one more item in this request,
        // marked with its own line and its own box, and each is stored under the page that hosts it - never under this
        // one. The line is read here, by the same reader every bubble goes through, so a carried unit costs the request
        // its tokens and costs the run no call of its own.
        // The same floor the host page would have applied, answered where its own balloons were: a short line no balloon
        // holds is not a unit, a line of no letters is not one in a balloon either, and a carried unit is not a way
        // around either rule.
        val carriedLines = carry.mapNotNull { c ->
            exposure.record(SeamExposure.Kind.CARRIED, c.unitId, page.index)
            val line = readUnitText(c.crop, c.work, cfg)
            if (line == null) {
                // A crop with nothing legible in it has no line to carry, and it will not have one on the next page
                // either: left in the book it would be read again on every page of the chapter and never answered.
                RunLog.add("seam: carried unit ${c.unitId} has no legible text: it leaves the book")
                carriedRefused += c.hostPlace
                dropCarriedUnit(c)
                return@mapNotNull null
            }
            val letters = SeamAmbiguity.lettersIn(line)
            val floor = if (c.held) SEAM_MIN_LETTERS_IN_A_BALLOON else SEAM_MIN_LETTERS_OUTSIDE_BALLOON
            if (letters < floor) {
                RunLog.add("seam: carried unit ${c.unitId} reads $letters letter(s) under a floor of $floor: left on its page")
                carriedRefused += c.hostPlace
                dropCarriedUnit(c)
                return@mapNotNull null
            }
            c to line
        }
        // A carried unit is the same line the host page could not answer, so it is asked with the same region: the shape,
        // the kind and the lines its host page kept on the layer, not a box with a default kind. A region built here with
        // nothing but a box is the unit asked as something the page never contains, on whichever page pays for it.
        val carriedRegions = carriedLines.map { (c, line) ->
            val layer = runCatching { SeamLayers(repo.files).read(c.hostPage.file) }.getOrNull()
                ?.firstOrNull { it.id == c.unitId }
            TextRegion(
                bbox = layer?.let { boxOf(it) }
                    ?: IntRect(c.work.tight.left, c.work.tight.top, c.work.tight.right, c.work.tight.bottom),
                kind = layer?.let { runCatching { RegionKind.valueOf(it.kind) }.getOrDefault(RegionKind.ENCLOSED) }
                    ?: RegionKind.ENCLOSED,
                text = line, seam = true,
                lines = layer?.lines.orEmpty(),
                bgColor = layer?.fillColor?.takeIf { ((it ushr 24) and 0xFF) > 0 } ?: 0xFFFFFFFF.toInt(),
            )
        }
        // A page with nothing to translate and no unit is answered as it came. A page that carries a unit still asks,
        // because the unit is a line of the chapter that no other page will read.
        if (bubbles.isEmpty() && seamJob == null && unitRegion == null && carriedRegions.isEmpty()) {
            val saved = repo.saveChapterTranslationStep(page.id, StudioStage.TRANSLATED, emptyList())
            val context = contextOf(saved).ifEmpty { prior }
            // A unit already stored is still this page's last line: a page with nothing else to translate does not take
            // the join out of the chapter's continuity.
            val pair = stored?.let { ContextPair(it.source.ifBlank { SEAM_SOURCE_UNKNOWN }, it.target) }
            // A unit whose crop had no legible text, on a page with nothing else: there is no line to carry, and a page
            // with no line at the join is finished as it is rather than unfinished for it.
            val empty = unit != null && !refusedShort && stored == null && unitRegion == null
            return PageResult(
                withSeamPair(context, pair, context.size), fromCache = false, unitMissing = false, unitEmpty = empty,
                // A page with nothing of its own still carries the units of the pages before it, and one refused here is
                // refused for the chapter: left out, the unit stays in the book and is read again on every empty page.
                carriedRefused = carriedRefused,
            )
        }
        val loaded = loadPage(repo.files.file(page.file), cfg.pagePixelBudget)
            ?: throw EngineException(EngineFailure.Unavailable(cfg.engineId, UNREADABLE_PAGE))
        // Whether the cache answered instead of the engine. Read inside the block: the translation itself does not
        // outlive it, so the flag is kept here.
        var fromCache = false
        // What the unit's own line came back as: from the page's call, from a call of its own, or not at all.
        var unitReading: Reading? = null
        // The engine answered for the unit and had no line for it: a finished unit that carries nothing, not a failure.
        var unitEmpty = false
        // The carried units this request answered, and the ones its reply came back without.
        val carriedAnswered = HashSet<Int>()
        val carriedMissed = HashSet<Int>()
        // What the carried units' lines say, in the chapter's order: they belong to pages this run has already passed,
        // so they come before this page's own lines and the page after this one reads them as continuity. Without them
        // the line a join carried was stored and then invisible to everything that reads the chapter in order.
        val carriedPairs = ArrayList<ContextPair>()
        val updated = try {
            val input = bubbles.map { bubble ->
                if (!cfg.readsCrops && bubble.region?.let { it.unread || bubble.sourceFromCrop } == true) {
                    ocrRegion(bubble, loaded, cfg)
                } else bubble
            }
            val regions = input.map { RegionScale.scale(regionOf(it), loaded.scale) }
            // The unit's line rides the same request as the page's lines and is nothing else: it is not filed as one of
            // the page's bubbles, not cleaned with them, and not one of their positions. Last in the list, so a page's
            // own answers keep their indices.
            val asked = regions + listOfNotNull(unitRegion) + carriedRegions
            // Where each unit's answer sits in the reply, by its own item: never "the last one", which stops being the
            // unit's the moment a carried unit rides behind it.
            val ownIndex = if (unitRegion != null) regions.size else -1
            val carriedIndex = HashMap<Int, Int>(carriedRegions.size)
            for (i in carriedRegions.indices) carriedIndex[i] = regions.size + (if (ownIndex >= 0) 1 else 0) + i
            val out = if (seamJob == null) {
                stages.translate(loaded.bitmap, asked, cfg, prior, chapterId = page.chapterId)
            } else {
                stages.translateWithSeam(loaded.bitmap, asked, cfg, prior, page.chapterId, seamJob)
            }
            fromCache = out.fromCache
            // The page's own entry is its lines and never the unit's, so a page the cache answered leaves the unit it
            // carries unread, and an engine may drop an optional item. Either way the line at the join would be a hole:
            // the unit is sent on its own here, once, with the page's pixels still in hand.
            val job = seamJob
            if (job != null) {
                // The pipeline answers the unit's own deferred when the page's call returns - with null when the page
                // came from the cache and no call was made - so waiting here is never a wait for a call that is not
                // coming.
                // A picture's answer, if the page's call made one. There is no call of the unit's own here: a unit is
                // asked only by the requests its pages make, and one that comes back without a line rides the next page
                // this run still asks. A call of its own is his to start, from the unit's row.
                val answer = withTimeoutOrNull(SEAM_WAIT_MS) { job.result.await() }
                // A reply that came back without the line is the engine's finished answer: the unit is dropped and the
                // page is finished with it. Only a call that never answered - a failure, a refusal, this wait timing out -
                // leaves the unit unfinished, and the two are kept apart from here on.
                if (answer === SeamJob.EMPTY) unitEmpty = true else unitReading = answer
            }
            if (ownIndex >= 0) {
                val translated = out.translations.getOrNull(ownIndex)?.takeIf { it.isNotBlank() }
                // The source is the OCR's own text, wrong or right: the engine never saw the picture, so nothing else
                // can say what the line was, and the review screen edits it from here.
                unitReading = translated?.let { Reading(text = it, source = unitLine.orEmpty()) }
            }
            // The carried units' answers, each by its own item: a line is stored on the page that hosts it and on that
            // page's own boundary, never on the page that carried it. A reply that came back parsed and without the
            // unit spends one of its chances; a reply that never came spends none.
            for ((i, pair) in carriedLines.withIndex()) {
                val (c, line) = pair
                val translated = out.translations.getOrNull(carriedIndex.getValue(i))?.takeIf { it.isNotBlank() }
                if (translated != null) {
                    carriedAnswered += c.hostPlace
                    runCatching {
                        repo.saveSeam(c.hostPage, c.belowPage, SeamLayer(
                            id = c.unitId,
                            box = listOf(
                                c.work.unit.line.left, c.work.unit.line.top,
                                c.work.unit.line.right, c.work.unit.line.bottom,
                            ),
                            bandWidth = c.work.band.width, bandRows = c.work.band.rows,
                            seamRow = c.work.band.seamRowInBand, abovePageHeight = c.work.band.abovePageHeight,
                            source = line, target = translated,
                            fillColor = fillColourInArgb(
                                c.crop, c.work.tight.width,
                                IntRect(0, 0, c.work.tight.width, c.work.tight.height),
                            ),
                            crop = cropOf(c.work),
                            balloon = balloonOf(c.work),
                            glyphPx = glyphOf(c.work),
                            lines = linesOf(c.work),
                            tgt = cfg.tgt.code,
                        ))
                    }.onFailure {
                        RunLog.add("seam: the unit of page ${c.hostPage.index} could not be stored (${it.javaClass.simpleName})")
                    }
                    carriedPairs += ContextPair(line, translated)
                    RunLog.add("seam: the unit of page ${c.hostPage.index} answered by page ${page.index}")
                } else if (!fromCache) {
                    carriedMissed += c.hostPlace
                }
            }
            input.mapIndexed { i, bubble -> bubbles[i] to applied(bubble, out, i, loaded.scale) }
        } finally {
            loaded.bitmap.recycle()
        }
        // The unit's line, read once by the engine and never by the page: it joins this page's context at its end, which
        // is where the line sits in the chapter, so the next page reads it as continuity. A seam that came back with
        // nothing legible adds nothing, and the page's own text is unaffected either way.
        val seamPair = if (stored != null) {
            // Already answered and already stored: this page's line at the join is the one the export draws.
            ContextPair(stored.source.ifBlank { SEAM_SOURCE_UNKNOWN }, stored.target)
        } else {
            unitReading?.let { reading ->
                // Kept beside the page's own layers: the export draws the unit from here, and deleting the page takes
                // the unit with it. A unit is written once, under its own id, so a re-run replaces it.
                val below = nextPage
                if (unit != null && below != null) {
                    runCatching {
                        // The layer first, then its row: the repository owns that order, and a crash between the two
                        // leaves a file the chapter's next open picks up rather than a unit that comes back as a failure.
                        repo.saveSeam(page, below, SeamLayer(
                            id = unitId.orEmpty(),
                            box = listOf(unit.unit.line.left, unit.unit.line.top, unit.unit.line.right, unit.unit.line.bottom),
                            bandWidth = unit.band.width,
                            bandRows = unit.band.rows,
                            seamRow = unit.band.seamRowInBand,
                            abovePageHeight = unit.band.abovePageHeight,
                            // What the engine read, or the line the app read for it: a picture engine returns the
                            // translation alone, and a layer with no source is a unit nobody can tell the line of.
                            source = reading.source?.takeIf { it.isNotBlank() } ?: unitSource.orEmpty(),
                            target = reading.text,
                            fillColor = seamFill,
                            kind = (work?.extent?.aboveRegion?.kind ?: RegionKind.ENCLOSED).name,
                            crop = cropOf(work),
                            balloon = balloonOf(work),
                            glyphPx = unitGlyphPx,
                            lines = unitLines,
                            tgt = cfg.tgt.code,
                        ))
                    }.onFailure { RunLog.add("seam: the unit on page ${page.index} could not be stored (${it.javaClass.simpleName})") }
                }
                ContextPair(reading.source.orEmpty().ifBlank { SEAM_SOURCE_UNKNOWN }, reading.text)
            }.also { pair -> if (pair == null && unit != null) RunLog.add("seam: no answer for the unit on page ${page.index}") }
        }
        // Only after the unit's own answer is in: a call that was still encoding its crop would be handed a recycled
        // bitmap. A bitmap that was never answered is left to the collector rather than risk that.
        if (seamJob?.result?.isCompleted == true) seamBitmap?.recycle()
        val saved = repo.saveChapterTranslationStep(page.id, StudioStage.TRANSLATED, updated)
        // An answer that came back without a line finishes the unit; a call that never answered does not.
        val empty = unit != null && seamPair == null && unitEmpty
        // A unit refused for its own reason is not a page that failed: it has no line by the rule that was asked of it,
        // and recording it as missing would hold the whole chapter open for a join nothing was owed on. It leaves the
        // chapter finished and says why in the run's log.
        val missing = unit != null && !answeredUnit && !refusedShort && seamPair == null && !unitEmpty
        // After the save, never before: saving a page's translation clears its failure, so a failure recorded first would
        // be wiped by the very save that says the page is translated. The page keeps its lines and stops claiming to be
        // finished, which is what puts it in the unfinished pages.
        val notJudged = work != null && work.ambiguous && seams?.plan?.judgedCut(place) == null
        val record = if (work != null && work.ambiguous) seams?.plan?.judgedRecord(place).orEmpty() else ""
        if (missing) {
            recordUnitMissing(page, cfg, unit, unitId.orEmpty(), unitLine.orEmpty(), nextPage, notJudged, record, held)
        }
        // The unit's layer, on the page that hosts it. A unit the chapter is still owed a line for keeps the geometry of
        // its canvas - the columns it was cut at, the balloon its line is lettered inside, the element's own rows - and
        // the clean pass adds the half the export draws over the source lettering. This pass is the only place that ever
        // holds any of it: the scan that plans a unit runs before the pages are read, and the element's rows are only
        // known once both pages are, so a press on the unit's row has no plan of its own to ask. The layer's line stays
        // blank, so nothing is drawn from it ([PageComposer] skips a layer with no target), and the row is untouched, so
        // the unit stays unfinished.
        //
        // A unit that is not owed a line - the engine answered with nothing, or its line was under the floor - leaves no
        // layer at all: the page below would draw the rest of a line the page above never drew, and a layer from an
        // earlier run would keep drawing a line that is not there.
        if (unit != null && unitReading == null && stored == null) {
            val id = unitId
            val geometry = if (missing) work?.let { w -> cropOf(w)?.let { crop -> Triple(crop, balloonOf(w), w) } } else null
            runCatching {
                val layers = SeamLayers(repo.files)
                if (id == null || geometry == null) {
                    val gone = id.orEmpty()
                    layers.remove(page.file, gone)
                    nextPage?.let { layers.remove(it.file, gone) }
                } else {
                    val (crop, balloon, w) = geometry
                    layers.write(page.file, SeamLayer(
                        id = id,
                        box = listOf(unit.unit.line.left, unit.unit.line.top, unit.unit.line.right, unit.unit.line.bottom),
                        bandWidth = unit.band.width, bandRows = unit.band.rows,
                        seamRow = unit.band.seamRowInBand, abovePageHeight = unit.band.abovePageHeight,
                        // The line the app read off the crop, when it read one: what the cleaner is handed to know there
                        // is lettering to erase, and the source a press on the row stores beside its own line.
                        source = unitLine.orEmpty(), target = "",
                        kind = (w.extent?.aboveRegion?.kind ?: RegionKind.ENCLOSED).name,
                        crop = crop, balloon = balloon, glyphPx = unitGlyphPx,
                        lines = unitLines, tgt = cfg.tgt.code,
                    ))
                }
            }.onFailure {
                RunLog.add("seam: the unit on page ${page.index} left no geometry (${it.javaClass.simpleName})")
            }
            seamBitmap?.recycle()
        }
        val context = contextOf(saved).ifEmpty { prior }
        val carriedFirst = if (carriedPairs.isEmpty()) context else carriedPairs + context
        return PageResult(
            withSeamPair(carriedFirst, seamPair, carriedFirst.size), fromCache, unitMissing = missing,
            carriedAnswered = carriedAnswered, carriedMissed = carriedMissed, carriedRefused = carriedRefused,
            unitEmpty = empty,
        )
    }

    /**
     * The unit [page] hosts, ready to ride a later page's request: its own id, its box, and the crop the scan cut.
     *
     * Null when the page hosts no unit, when its box was dropped for a merge on the page below, or when there is no page
     * below it - there is nothing to carry then, and the chapter's own record already says what became of it.
     */
    /**
     * The unit's crop cut from its own canvas: the element's rows on both pages, joined at the join.
     *
     * The scan's crop is two slices of the pages' edges, which is right for a unit whose element is the strip and wrong
     * for one the join cut out of the middle of a page: that one is cropped from its own rows, read with a region decoder
     * here, where the answer that produced the extent is already in hand.
     *
     * Null when the unit has no extent - it keeps the strip crop - or when its rows cannot be read, which is said out
     * loud: a crop that silently changed size is a unit nobody can explain from the log.
     */
    /**
     * The columns a unit's canvas is cut at: the balloon both halves share, with a margin, or null for the whole width.
     *
     * [SeamAmbiguity.Detected.space] is the balloon when the reader found one and the text box otherwise, so the crop is
     * the space the line was drawn in on both pages. Only when the two pages are the same width: the canvas joins them
     * column for column, and two widths would put one half at a different column than the other.
     */
    /** The crop a layer keeps: the canvas's columns in the band's coordinates, and its rows as the canvas has them. */
    private fun cropOf(work: SeamPageWork): List<Int>? {
        val columns = cropColumns(work) ?: return null
        val extent = work.extent ?: return null
        val aboveTop = minOf(extent.above.top, extent.aboveRegion?.space?.top ?: extent.above.top).coerceAtLeast(0)
        val belowBottom = maxOf(extent.below.bottom, extent.belowRegion?.space?.bottom ?: extent.below.bottom)
        return listOf(columns.first, 0, columns.last + 1, (extent.above.bottom - aboveTop) + (belowBottom - extent.below.top))
    }

    /**
     * The reader's own lines for the element, from the two regions the join cut: what a page's bubble keeps.
     *
     * The unit is lettered by the same numbers a page bubble is, so the lines travel with it and the export hands them
     * to the renderer as they are. Null when neither page's region kept its lines, and the export then falls back to the
     * size the layer kept, or to the box.
     */
    private fun linesOf(work: SeamPageWork): List<TextLine>? {
        val extent = work.extent ?: return null
        val above = extent.aboveRegion?.lines.orEmpty()
        val below = extent.belowRegion?.lines.orEmpty()
        if (above.isEmpty() && below.isEmpty()) return null
        // A line the seam cuts through is one line: its upper half ends on the page above and its lower half starts on the
        // page below, in the same columns. Counted as two, it was two entries in a list whose average is the size the unit
        // is lettered at, and two halves are shorter than the line they make - so the unit came out smaller than a page
        // bubble of the same balloon. The halves are joined by their columns, and their heights add up to the line's.
        val joined = above.toMutableList()
        val rest = mutableListOf<TextLine>()
        for (line in below) {
            val cut = joined.indexOfFirst { a -> a.bbox.left < line.bbox.right && line.bbox.left < a.bbox.right }
            if (cut < 0) {
                rest += line
                continue
            }
            val a = joined[cut]
            joined[cut] = a.copy(
                bbox = IntRect(
                    minOf(a.bbox.left, line.bbox.left), a.bbox.top,
                    maxOf(a.bbox.right, line.bbox.right), a.bbox.top + a.bbox.height + line.bbox.height,
                ),
                fontSizePx = listOfNotNull(a.fontSizePx, line.fontSizePx).maxOrNull() ?: a.fontSizePx,
            )
        }
        return (joined + rest).takeIf { it.isNotEmpty() }
    }

    /**
     * The size the source's own lines measured on the two pages: what the export letters the unit at.
     *
     * The reader gives every line it found a box, and the average of their heights is the size of one line of this
     * element's lettering - the number a page's own bubble is lettered at. The unit's box is not that number: a balloon
     * of three lines has one box for all three, and reading it as one glyph handed a short line a ceiling three times a
     * normal bubble's. Null when neither page's region kept its lines, and the export then estimates from the box.
     */
    private fun glyphOf(work: SeamPageWork): Float? {
        // The lines [linesOf] joined, not the halves: a cut line's two halves are each shorter than the line, and the
        // average of them is a size no page bubble of that balloon would be lettered at.
        val lines = linesOf(work) ?: return null
        val heights = lines.map { it.bbox.height.toFloat() }.filter { it > 0f }
        if (heights.isEmpty()) return null
        return heights.average().toFloat()
    }

    internal fun balloonOf(work: SeamPageWork): List<Int>? {
        val extent = work.extent ?: return null
        val above = extent.aboveRegion?.space ?: return null
        val below = extent.belowRegion?.space ?: return null
        // The canvas joins the two pages column for column, so one width is the only case where one range is both halves'.
        if (work.unit.above.width != work.unit.below.width) return null
        return listOf(minOf(above.left, below.left), maxOf(above.right, below.right))
    }

    internal fun cropColumns(work: SeamPageWork): IntRange? {
        val space = balloonOf(work) ?: return null
        val left = space[0]
        val right = space[1]
        if (right - left < 8) return null
        // The cleaner grows its mask past the lettering it found, so a crop flush with the balloon would eat its outline.
        // The margin is for the outline only: the line is lettered inside the balloon, not inside the margin.
        val margin = ((right - left) * CROP_MARGIN).roundToInt().coerceAtLeast(4)
        return (left - margin).coerceAtLeast(0)..(right + margin).coerceAtMost(work.unit.above.width)
    }

    private suspend fun canvasCrop(
        work: SeamPageWork, host: StudioPage, below: StudioPage?, place: Int, seams: ChapterSeams?,
    ): IntArray? {
        seams?.canvasCrops?.get(place)?.let { return it }
        val unit = unitCanvas(work) ?: return null
        // The crop is the page's own pixels and nothing else: it is what the reader is asked for the unit's line and what
        // a picture engine is sent to translate. Cleaning the same canvas is the clean pass's work, after this page's own
        // clean: a unit is cleaned as the page between its two pages, not while it is being translated.
        // The pages' own pixels, not their luminance: the reader is handed this crop and a picture engine is sent it, and
        // a balloon is not a grey picture. The rectangle is the tight box, the same one the clean pass measures.
        val cut = bandCrop(unit.canvas.pixels, unit.band, unit.tight)
        seams?.canvasCrops?.put(place, cut)
        seams?.canvasOrigins?.put(place, unit.left to unit.aboveTop)
        return cut
    }

    /**
     * A unit's canvas: the balloon the join cut, read from the two pages at full resolution.
     *
     * [left] is the canvas's first column in the band's own columns and [canvasTop] its first row there, which is what
     * turns a place on the canvas into a place on the page. [band] is the canvas's own geometry - not the page's band -
     * because every helper that cuts a canvas requires the pixels to be exactly the geometry it is handed.
     */
    private class UnitCanvas(
        val canvas: SeamCanvas,
        val left: Int,
        val canvasTop: Int,
        /** The page row the canvas's first row is, on the page above: what a page box is moved by to be a canvas box. */
        val aboveTop: Int,
        val band: SeamBandGeometry,
        val tight: IntRect,
    )

    /**
     * The unit's own region: what the detector finds on its canvas, by the same call a page's bubbles are found by.
     *
     * The canvas is the balloon the join cut, at the pages' own pixels, so the region the detector gives on it is the
     * balloon's - the region a page bubble of that balloon would carry, with its real lines and their sizes. It is moved
     * into the band the layer is drawn in: the columns shift by the crop's left, and the rows split at the seam, because
     * the canvas's upper half is the page above's and its lower half the page below's.
     *
     * The region that covers the unit's own box wins: a detector can find a neighbour in the crop's margin, and that one
     * is the page's, not the unit's. When the canvas cannot be cut, or the detector finds nothing that covers it, the
     * box the unit was planned with is used and the run says so: a unit that goes missing because a detector said
     * nothing is a hole at the join, and a silent one.
     */
    private suspend fun unitRegionOnCanvas(host: StudioPage, work: SeamPageWork, cfg: TranslateConfig): TextRegion {
        // The one place the unit does not take the page's path, and the run says when it happens: a unit that goes
        // missing because its canvas could not be cut is a hole at the join, and a silent one.
        fun box(why: String): TextRegion {
            RunLog.add("seam: page ${host.index} unit: $why, so the box it was planned with is used")
            val extent = work.extent
            // One space, and it is the band's. The box is the unit's planned box in the band's rows, while the container
            // and the lines the pass kept are in the pages' own rows and columns: moving them into the band is the canvas
            // and its crop offset, and there is none here. A region holding a band box and a page container is two spaces
            // in one region - a box drawn on the wrong rows - so it holds neither, and the export estimates the size from
            // the box the way it does for any unit nobody could read.
            return TextRegion(
                bbox = IntRect(work.tight.left, work.tight.top, work.tight.right, work.tight.bottom),
                kind = extent?.aboveRegion?.kind ?: RegionKind.ENCLOSED, text = "", seam = true,
                container = null,
                bgColor = extent?.aboveRegion?.bgColor ?: 0xFFFFFFFF.toInt(),
                fgColor = extent?.aboveRegion?.fgColor ?: 0xFF000000.toInt(),
                angle = extent?.aboveRegion?.angle ?: 0f, vertical = extent?.aboveRegion?.vertical ?: false,
                lines = emptyList(),
            )
        }
        val unit = unitCanvas(work) ?: return box("its canvas could not be cut")
        val bitmap = Bitmap.createBitmap(unit.canvas.width, unit.canvas.rows, Bitmap.Config.ARGB_8888)
        val regions = try {
            bitmap.setPixels(unit.canvas.pixels, 0, unit.canvas.width, 0, 0, unit.canvas.width, unit.canvas.rows)
            runCatching { stages.detect(bitmap, cfg) }.getOrElse { error ->
                RunLog.add(
                    "seam: page ${host.index} unit: detection on its canvas failed (${error.javaClass.simpleName})",
                )
                emptyList()
            }
        } finally {
            bitmap.recycle()
        }
        val tight = unit.tight
        fun shared(r: TextRegion): Int {
            val w = minOf(r.bbox.right, tight.right) - maxOf(r.bbox.left, tight.left)
            val h = minOf(r.bbox.bottom, tight.bottom) - maxOf(r.bbox.top, tight.top)
            return if (w <= 0 || h <= 0) 0 else w * h
        }
        val covering = regions.maxByOrNull { shared(it) }?.takeIf { shared(it) > 0 }
            ?: return box("the detector found nothing on its canvas")
        fun column(c: Int): Int = c + unit.left
        fun row(r: Int): Int =
            if (r < unit.canvas.seamRow) unit.canvasTop + r else work.band.seamRowInBand + (r - unit.canvas.seamRow)
        fun mapped(rect: IntRect) = IntRect(column(rect.left), row(rect.top), column(rect.right), row(rect.bottom))
        val region = covering.copy(
            bbox = mapped(covering.bbox),
            container = covering.container?.let { mapped(it) },
            lines = covering.lines.map { it.copy(bbox = mapped(it.bbox)) },
            seam = true,
        )
        RunLog.add(
            "seam: page ${host.index} unit detected on its canvas: ${regions.size} region(s), " +
                "took ${region.bbox.width}x${region.bbox.height} with ${region.lines.size} line(s)",
        )
        return region
    }

    private suspend fun unitCanvas(work: SeamPageWork): UnitCanvas? {
        val extent = work.extent ?: return null
        // The one place a unit does not go through the page's own path, and it cannot: a page is loaded once through
        // the pixel budget and may come back at half size, and [RegionScale] carries that scale for everything drawn on
        // it - but a unit spans two files, so there is no single load to scale. Its rows are read straight out of both
        // pages at their own pixels, which is also the only space the reader's boxes and the cleaner's are in.
        //
        // Everything after the crop is in page pixels and there is no second scale anywhere: the band is cut at page
        // columns, the unit is drawn at scale 1, and a box or a line that travels in page pixels stays in them. A unit
        // that starts scaling here is the unit drawn at a size the page does not have.
        //
        // The two halves come from two pages, so their coordinates do not share one origin and no single offset turns
        // them into page pixels: the columns are the crop's own (page columns, shifted by the crop's left), and the rows
        // are split at the seam - the rows above it belong to the page above, counted from its bottom edge, and the rows
        // below it to the page below, counted from its top. That split is what [canvasTop] and [UnitCanvas.aboveTop]
        // carry, and simplifying it into one offset is the unit drawn on the wrong rows.
        // The canvas is the balloon the join cut, not a band of the page: its columns are the two halves' balloons with
        // the margin the cleaner's own grow needs, and its rows are the balloon's own - not the extent's, which run from
        // the source line to the join and leave the top of the balloon outside the picture.
        val columns = cropColumns(work)
        val pageWidth = minOf(work.unit.above.width, work.unit.below.width)
        val left = columns?.first ?: 0
        // The range's last column is inclusive, and a balloon against the page's right edge would ask for one column past
        // it: the join is told the width of the bitmap it is handed, not the width the range named.
        val right = minOf(columns?.last?.plus(1) ?: pageWidth, pageWidth)
        val aboveTop = minOf(extent.above.top, extent.aboveRegion?.space?.top ?: extent.above.top).coerceAtLeast(0)
        val belowBottom = maxOf(extent.below.bottom, extent.belowRegion?.space?.bottom ?: extent.below.bottom)
        val aboveRows = (extent.above.bottom - aboveTop).coerceAtLeast(1)
        val belowRows = (belowBottom - extent.below.top).coerceAtLeast(1)
        val abovePixels = SeamCanvas.readRows(work.unit.above.file, left, aboveTop, right, extent.above.bottom)
        val belowPixels = SeamCanvas.readRows(work.unit.below.file, left, extent.below.top, right, belowBottom)
        val canvas = if (abovePixels != null && belowPixels != null) {
            SeamCanvas.join(abovePixels, right - left, aboveRows, belowPixels, right - left, belowRows)
        } else {
            null
        }
        if (canvas == null) {
            RunLog.add(
                "seam: page ${work.unit.above.label} crop falls back to the strips: its canvas " +
                    "(${extent.width}x${extent.rows}) could not be read",
            )
            return null
        }
        RunLog.add(
            "seam: page ${work.unit.above.label} crop from canvas ${canvas.width}x${canvas.rows} " +
                "seam=${canvas.seamRow} columns=$left..$right of ${work.unit.above.width}",
        )
        val canvasTop = aboveTop - extent.above.bottom + work.band.seamRowInBand
        return UnitCanvas(
            canvas = canvas,
            left = left,
            canvasTop = canvasTop,
            aboveTop = aboveTop,
            band = SeamBandGeometry(
                width = canvas.width,
                rows = canvas.rows,
                seamRowInBand = canvas.seamRow,
                abovePageHeight = work.band.abovePageHeight,
            ),
            tight = IntRect(
                work.tight.left - left,
                work.tight.top - canvasTop,
                work.tight.right - left,
                work.tight.bottom - canvasTop,
            ),
        )
    }

    /**
     * One half of a unit's cleaned canvas, written as a PNG beside that page's unit.
     *
     * The name comes from the unit's own id, so a re-run writes over its half; a half that cannot be written leaves the
     * layer without one, and the export falls back to the colour it always filled with.
     */
    private fun writeCleanHalf(pageFile: String?, unitId: String, role: SeamLayerRole, patch: SeamPatch) {
        if (pageFile == null || patch.width <= 0 || patch.height <= 0) return
        val target = repo.files.file(SeamLayers.cleanPathOf(pageFile, unitId, role))
        target.parentFile?.mkdirs()
        val bitmap = Bitmap.createBitmap(patch.width, patch.height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixels(patch.pixels, 0, patch.width, 0, 0, patch.width, patch.height)
            target.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        } catch (e: Exception) {
            RunLog.add("seam: the cleaned half of $unitId could not be written (${e.javaClass.simpleName})")
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * The canvas cleaned as the page it was cut from would be: the ordinary cleaner, on the one balloon it contains.
     *
     * The bubble is the canvas itself - the element the join cut - with the region the reader gave mapped into the
     * canvas's own rows, so the cleaner's colours, glyph size and balloon are the page's own. Null when the pass kept no
     * region for the element, and the canvas is then used as it was read: a unit cleaned by a guess is worse than one
     * drawn as it came off the pages.
     */
    /**
     * A unit cleaned where it belongs in the clean pass: after its host page's own clean, before the page below it.
     *
     * The unit is a page between its two pages, so its canvas is cleaned in the same queue as the pages and in the same
     * order - not during the translating pass, where it used to be cleaned before the engine had even answered and cost
     * a clean on a unit that came back with no line.
     *
     * The two halves are written here and the unit's layer is rewritten with them: the layer the translating pass stored
     * carries the line and no clean file, so a run that stops between the two passes leaves a page that exports exactly
     * as it was read.
     */
    internal suspend fun cleanSeamUnit(page: StudioPage, below: StudioPage?, place: Int, seams: ChapterSeams?): Boolean {
        if (seams == null || place < 0) return false
        val work = seams.plan.workFor(place).firstOrNull() ?: return false
        return cleanSeamWork(page, below, work, seamUnitId(page, work.tight))
    }

    /**
     * One unit's canvas cleaned and its two halves written, under the id its layer is stored as.
     *
     * The work and the id are the caller's, and the clean pass is the only caller: it names the unit its own plan built.
     * A page can host more than one unit, so the id is what keeps the half on the balloon it belongs to rather than on
     * whichever the plan listed first.
     */
    private suspend fun cleanSeamWork(page: StudioPage, below: StudioPage?, work: SeamPageWork, unitId: String): Boolean {
        val layer = SeamLayers(repo.files).read(page.file).firstOrNull { it.id == unitId } ?: return false
        // A unit with no line yet is cleaned here too, and this is the only place it can be: the reader's own regions
        // for the element are this pass's, not a file's, and the half a retry needs has to exist before he presses the
        // row - a retry has no plan, no regions and no canvas of its own. Nothing is drawn from a layer with no line:
        // the export skips it. The text the cleaner erases is the source's, so the source is what it is handed when the
        // line has not come: `cleansable` refuses a bubble whose text is blank, and a blank source means the reader found
        // no lettering to erase in the first place.
        val forCleaner = layer.target.ifBlank { layer.source }
        if (forCleaner.isBlank()) return false
        val unit = unitCanvas(work) ?: return false
        // The page row the canvas's first row is, not the band row: the region built inside is the reader's own box moved
        // into the canvas, and the reader's box is in the page's rows.
        val (cleaned, bubble) = cleanCanvas(work, unit.canvas, unit.aboveTop, unit.left, forCleaner) ?: return false
        val (abovePatch, belowPatch) = splitAtSeam(cleaned.pixels, unit.band, dilateRadiusPx = 0)
        // A half left by an earlier run is a clean of pixels this run never saw: it goes before this run's is written.
        repo.files.file(SeamLayers.cleanPathOf(page.file, unitId, SeamLayerRole.ABOVE)).delete()
        below?.let { repo.files.file(SeamLayers.cleanPathOf(it.file, unitId, SeamLayerRole.BELOW)).delete() }
        writeCleanHalf(page.file, unitId, SeamLayerRole.ABOVE, abovePatch)
        writeCleanHalf(below?.file, unitId, SeamLayerRole.BELOW, belowPatch)
        // The balloon's own colour, measured on the cleaned canvas inside the lettering's box: the same measurement the
        // page's own bubbles get, and what a dark balloon's line is lettered on.
        val fill = fillColourInArgb(cleaned.pixels, cleaned.width, unit.tight)
        if (below == null) return true
        val hostHalf = SeamLayers.cleanPathOf(page.file, unitId, SeamLayerRole.ABOVE)
            .takeIf { repo.files.file(it).isFile } ?: layer.cleanFile
        // The shape the line is lettered inside and the style it is lettered with are the pass's own answer, and they
        // are kept on the layer: the export used to rebuild the shape as the box's four corners, so a line fitted into
        // an oval was fitted into a rectangle, and the style came from whichever bubble of the page still covered the
        // unit - which a page that gave its bubble up cannot answer. Both are mapped the way every other box on the
        // layer is: the columns by the crop's left column, the rows split at the seam.
        fun bandRow(y: Float): Float =
            if (y < unit.canvas.seamRow) unit.canvasTop + y else work.band.seamRowInBand + (y - unit.canvas.seamRow)
        // The shape only when there is one: the bubble handed to the cleaner falls back to the canvas's own rectangle,
        // and that rectangle is the crop's margin, not the balloon - storing it would draw the unit inside the margin
        // this pass exists to keep the line out of. A unit with no outline keeps today's path and the export says so.
        val outline = bubble.polygon.takeIf { it.size >= 3 && !isBox(it) }
            ?.map { Pt(it.x + unit.left, bandRow(it.y)) }
        // The style is the page's own, and it is read here because here is where the balloon's columns are known: the
        // bubble this pass hands the cleaner carries no style of its own, so storing that one stored the default - and
        // the export prefers a stored style over the page's and over the readable floor, which cost a new unit both the
        // floor and any style he had set on the bubble. The same lookup the export used to do, done once, where the
        // numbers it needs are in hand.
        // A stored style is taken only when it reads on the paper under it: a layer from before the check existed kept
        // the page's own white lettering on a white balloon, and the export prefers a stored style over every other
        // answer - so it would letter the line in white on white for as long as that layer lived.
        val style = layer.style?.takeIf { styleReadsOn(it, fill) } ?: unitStyleOf(page, work, fill)
        RunLog.add(
            "seam: page ${page.index} unit $unitId keeps " +
                (if (outline != null) "its shape (${outline.size} point(s))" else "no shape: its canvas held no outline") +
                " and " + (if (style != null) "the style of the page's own bubble" else "no style: no bubble covers it"),
        )
        val updated = layer.copy(
            cleanFile = hostHalf, fillColor = fill, crop = cropOf(work), balloon = balloonOf(work),
            polygon = outline,
            style = style,
            // Both halves, named on the layer whichever page reads it: the export sets the line once over the whole
            // cleaned balloon and only then cuts it at the join, and a page holding one half is a page that letters the
            // whole line inside its own half.
            aboveHalf = SeamLayers.cleanPathOf(page.file, unitId, SeamLayerRole.ABOVE)
                .takeIf { repo.files.file(it).isFile },
            belowHalf = below?.let { SeamLayers.cleanPathOf(it.file, unitId, SeamLayerRole.BELOW) }
                ?.takeIf { path -> repo.files.file(path).isFile },
        )
        runCatching {
            // A unit whose line has come is answered by its layer: the row stops being unfinished, and the page below
            // gets its own half. A unit still waiting for its line is not answered by its geometry - the row has to stay
            // unfinished, or the press that would answer it has nothing to press - so its layer is written as a file and
            // the row is left exactly as the run recorded it.
            if (layer.target.isBlank()) SeamLayers(repo.files).write(page.file, updated)
            else repo.saveSeam(page, below, updated)
        }.onFailure {
            RunLog.add("seam: the unit on page ${page.index} could not be marked cleaned (${it.javaClass.simpleName})")
        }
        return true
    }

    /**
     * [target] is the unit's line, and it is what makes the cleaner clean at all: a bubble with no translated text is a
     * bubble the cleaner leaves alone ([PageCleaner.cleansable]), so a unit whose line was not handed over came back as
     * the page's own pixels - the source lettering still on it - and the export drew them under the Arabic.
     */
    private suspend fun cleanCanvas(
        work: SeamPageWork, canvas: SeamCanvas, aboveTop: Int, cropLeft: Int, target: String,
    ): Pair<SeamCanvas, Bubble>? {
        val extent = work.extent ?: return null
        val above = extent.aboveRegion
        val below = extent.belowRegion
        if (above == null || below == null) {
            // The canvas is drawn as it was read: a unit cleaned by a guess is worse than one drawn as it came off the
            // pages, and the log says which of the two happened.
            RunLog.add(
                "seam: page ${work.unit.above.label} canvas left as it was read: the pass kept no region for its element",
            )
            return null
        }
        // Inside the crop the unit is one balloon, and the cleaner is given its shape the way it is on a page
        // ([traceBalloons]): the paper flood-filled from the balloon's middle, its holes closed, traced round. The
        // canvas's rectangle is not the balloon - its corners are the art the crop's margin kept - and a clean over them
        // erases a neighbour that sits in the margin. A canvas with no balloon's paper in it (a caption on art, a dark
        // panel) keeps its box, which is what the page's own balloons do.
        val outline = BalloonFit.outline(canvas.pixels, canvas.width, canvas.rows)
            ?.map { (x, y) -> Pt(x, y) }
            ?.takeIf { it.size >= 3 && !isBox(it) }
        if (outline != null) {
            RunLog.add(
                "seam: page ${work.unit.above.label} canvas cleaned inside the balloon's outline " +
                    "(${outline.size} points of ${canvas.width}x${canvas.rows})",
            )
        } else {
            RunLog.add(
                "seam: page ${work.unit.above.label} canvas cleaned inside its box: no balloon's paper was found in it",
            )
        }
        val bubble = unitCanvasBubble(canvas, aboveTop, cropLeft, above, below, outline, target)
        val bitmap = Bitmap.createBitmap(canvas.width, canvas.rows, Bitmap.Config.ARGB_8888)
        // The same clean a page gets, timed the same way: the unit is a page between its two pages, so its numbers are
        // the page's numbers - the eraser's fills and the model's masks - and a unit that cleaned nothing is a number in
        // the run's log rather than a page that came out with its source lettering still on it.
        val timing = CleanTiming()
        return try {
            bitmap.setPixels(canvas.pixels, 0, canvas.width, 0, 0, canvas.width, canvas.rows)
            val cleaned = stages.clean(bitmap, listOf(bubble), emptyList(), timing)
            val pixels = IntArray(cleaned.width * cleaned.height)
            cleaned.getPixels(pixels, 0, cleaned.width, 0, 0, cleaned.width, cleaned.height)
            if (cleaned !== bitmap) cleaned.recycle()
            // The one number this path has never written: what the clean actually changed. Zero means the cleaner was
            // given nothing to clean - a bubble with no line, or a region it could not read - and the halves written
            // from it are the page's own pixels. Every report of "the source is still under the Arabic" was this
            // number, and nobody could see it.
            val changed = pixels.indices.count { pixels[it] != canvas.pixels[it] }
            RunLog.add(
                "seam: page ${work.unit.above.label} canvas clean changed $changed pixel(s) of ${pixels.size} " +
                    "pixels=${timing.pixelsMs}ms erase=${timing.eraseMs}ms lama=${timing.lamaMs}ms " +
                    "fill=${timing.fill} mask=${timing.mask} rejected=${timing.rejected} none=${timing.none}",
            )
            SeamCanvas(cleaned.width, cleaned.height, canvas.seamRow, pixels) to bubble
        } finally {
            bitmap.recycle()
        }
    }



    private suspend fun carryOf(page: StudioPage, below: StudioPage?, seams: ChapterSeams?, place: Int): SeamCarry? {
        if (seams == null || below == null || place < 0 || place in seams.dropped) return null
        // A boundary the pass answered as no cut carries nothing: the page kept its own line, and a unit ridden to the
        // next page would be a second copy of a line that was never split.
        if (seams.plan.judgedCut(place) == false) return null
        val work = seams.plan.workFor(place).firstOrNull() ?: return null
        // A unit he accepted is not carried: nothing is owed across that join, and the page below would pay for a line he
        // has already said he does not want drawn. Asked before the crop, not after it: cutting the crop cleans the
        // canvas and writes the two halves of the export layer, so an answered join asked here would have been cut and
        // cleaned for nothing - and the page it was cut from may be one this run could not read.
        // By the join, because the id carries the box and the box moves between reads.
        if (seamRowFor(page, below, work.tight)?.accepted == true) return null
        val crop = canvasCrop(work, page, below, place, seams) ?: seams.crops[place] ?: return null
        val id = "${SEAM_ITEM_ID}${page.id}:${work.tight.left},${work.tight.top},${work.tight.width}x${work.tight.height}"
        return SeamCarry(place, page, below, id, work, crop, held = judgedInABalloon(place, seams))
    }

    /**
     * A carried unit the reading page refuses: it leaves the book, and the page it came from stops being unfinished for it.
     *
     * The host recorded a unit with no line and the chapter was held open for it. Nothing legible came off the crop on the
     * page that carried it either, and it will not on the next page: the unit is one the chapter is owed nothing for, so
     * its row goes and the failure the host recorded goes with it. A unit he answered for by hand is not deleted - it is
     * his answer - and the host is finished either way, because the join is not work the chapter still owes.
     */
    private suspend fun dropCarriedUnit(c: SeamCarry) {
        runCatching {
            if (!repo.forgetSeamUnit(c.hostPage.id, c.belowPage.id, c.unitId, c.work.tight)) {
                RunLog.add("seam: carried unit ${c.unitId} was accepted, so its row stays")
            }
            // The unit's refusal answers the failure the unit itself left on its host, and nothing else. A host page can
            // fail for its own reason and still lend its unit on (:925 builds the carry right after the page's own
            // failure, and the run carries on): that failure is the page's, the next run has to read the page again, and
            // finishing it here would put it in the translated pages with a line nobody ever got.
            val reason = (repo.getPage(c.hostPage.id)?.failed?.let { decode(it) } as? EngineFailure.Unavailable)?.reason
            val missingUnit = reason != null && (reason.startsWith(SEAM_NOT_READ) || reason.startsWith(SEAM_NOT_JUDGED))
            if (missingUnit) repo.clearPageFailure(c.hostPage.id, StudioStage.TRANSLATED)
        }.onFailure { RunLog.add("seam: carried unit ${c.unitId} could not be dropped (${it.javaClass.simpleName})") }
    }


    /**
     * A unit this run planned and could not ask: the reason is on its row, and the chapter is not finished without it.
     *
     * A merge on either of its pages takes the box away from the unit - the page keeps the region, the unit carries
     * nothing - and a crop that could not be cut leaves nothing to send. Neither is a page failure: the page has its own
     * lines and is translated. What is missing is the line across the join, and that is what the row says.
     */
    internal suspend fun recordUnitNotAsked(
        pages: List<StudioPage>, place: Int, page: StudioPage, cfg: TranslateConfig, seams: ChapterSeams?,
    ) {
        if (seams == null) return
        // Nothing is owed for a boundary the pass answered as no cut: there is no unit to ask for, and a row saying one
        // could not be asked would hold the chapter open over a line the page kept.
        if (seams.plan.judgedCut(place) == false) return
        val work = seams.plan.workFor(place).firstOrNull() ?: return
        val below = pages.getOrNull(place + 1) ?: return
        val merged = place in seams.dropped
        val noCrop = seams.crops[place] == null
        if (!merged && !noCrop) return
        val id = "${SEAM_ITEM_ID}${page.id}:${work.tight.left},${work.tight.top},${work.tight.width}x${work.tight.height}"
        // A unit that is already answered is not this run's to fail. A row with a line, and a row he accepted, are both
        // answers: an accepted row keeps its old failure beside accepted = true, and writing a failure over it sets
        // accepted back to false - his own decision cancelled by a later run that never told him.
        val row = seamRowFor(page, below, work.tight)
        if (row != null && (row.accepted || row.failed == null)) return
        val reason = encode(EngineFailure.Unavailable(cfg.engineId, if (merged) SEAM_MERGED else SEAM_NO_CROP))
        // The line the read pass got off the crop, when it got one: a row that says a unit has no line and a row that
        // knows which line it was are different answers, and the second is the one a person can act on.
        val read = seams.unitSources[place]?.takeIf { it.isNotBlank() }
        // The geometry a press needs, written here because this is where the pass knows the unit could not be asked: a
        // unit whose row can never be answered is a row he can only ignore. The clean pass adds the halves after.
        runCatching {
            val crop = cropOf(work) ?: return@runCatching
            SeamLayers(repo.files).write(
                page.file,
                SeamLayer(
                    id = id,
                    box = listOf(work.tight.left, work.tight.top, work.tight.right, work.tight.bottom),
                    bandWidth = work.band.width, bandRows = work.band.rows,
                    seamRow = work.band.seamRowInBand, abovePageHeight = work.band.abovePageHeight,
                    source = read.orEmpty(), target = "", crop = crop, balloon = balloonOf(work),
                    kind = (work.extent?.aboveRegion?.kind ?: RegionKind.ENCLOSED).name,
                    glyphPx = glyphOf(work), lines = linesOf(work), tgt = cfg.tgt.code,
                ),
            )
        }.onFailure {
            RunLog.add("seam: the unit on page ${page.index} left no geometry (${it.javaClass.simpleName})")
        }
        runCatching {
            repo.recordSeamFailure(
                page, below, id, reason, read, work.tight,
                work.band.width, work.band.rows, work.band.seamRowInBand, work.band.abovePageHeight,
                // The same answer the pass read for this boundary: a retry holds the row's line to that floor, and the
                // default would call an art unit a balloon's and carry a line of one letter on his press.
                held = judgedInABalloon(place, seams),
            )
        }.onFailure { RunLog.add("seam: the unit on page ${page.index} could not be recorded (${it.javaClass.simpleName})") }
    }

    /**
     * One page's unit has no line, and that is what the page is unfinished for.
     *
     * The page keeps the lines it has and stops claiming to be finished, so it goes into the run's unfinished pages,
     * where retrying it asks for the unit again and accepting it leaves the page as it is.
     */
    private suspend fun recordUnitMissing(
        page: StudioPage, cfg: TranslateConfig, unit: SeamPageWork?, unitId: String, sourceText: String,
        below: StudioPage?,
        /** The boundary was never judged: this run did not read the page below it, so no verdict was asked. */
        notJudged: Boolean = false,
        /** Why the boundary was built, and on what numbers: the row carries the decision, not only its outcome. */
        record: String = "",
        /** Whether the crossing sits in a balloon: the floor a retry holds the unit's line to depends on it. */
        held: Boolean = true,
    ) {
        val base = if (notJudged) SEAM_NOT_JUDGED else SEAM_NOT_READ
        val why = if (record.isEmpty()) base else "$base ($record)"
        repo.recordPageFailure(page.id, encode(EngineFailure.Unavailable(cfg.engineId, why)))
        repo.getPage(page.id)?.let { latest -> repo.updatePage(latest.copy(stages = latest.stages - StudioStage.TRANSLATED)) }
        // The unit itself, where a list can read it: which two pages, which box, and the line it was meant to carry -
        // a unit with no layer has nowhere else to keep that.
        if (unit != null && below != null) {
            runCatching {
                repo.recordSeamFailure(
                    page, below, unitId, encode(EngineFailure.Unavailable(cfg.engineId, why)),
                    sourceText.takeIf { it.isNotBlank() },
                    unit.unit.line, unit.band.width, unit.band.rows, unit.band.seamRowInBand, unit.band.abovePageHeight,
                    held = held,
                )
            }.onFailure { RunLog.add("seam: the unit on page ${page.index} could not be recorded (${it.javaClass.simpleName})") }
        }
        RunLog.add("seam: the unit on page ${page.index} has no line; the page is in the unfinished pages")
    }

    /**
     * One unit, asked on its own: his answer to a row that has no line.
     *
     * This is the only path that makes a call for a unit alone, and his press is what starts it. The band is rebuilt from
     * the row itself - the bottom of the page above, the top of the page below, joined - so nothing has to be scanned
     * again, and the line is read off that band by the reader every bubble goes through. The answer goes onto the layer
     * the pass left for the unit: its own crop, its own balloon and its own cleaned half, untouched, under the unit's own
     * id, beside its host page. The row stops being unfinished.
     *
     * False when there is nothing to ask with: no page, no row, no engine, a band the crop no longer fits, or no layer
     * left to store the line on.
     */
    suspend fun retryUnit(hostPageId: Long, unitId: String): Boolean = one.withLock {
        // Every refusal on this path says which one it was, in one line: a press that answers nothing and leaves
        // nothing in the run's log is a press nobody can explain, and this path had four of those.
        fun refuse(why: String): Boolean {
            RunLog.add("seam: the unit $unitId of page $hostPageId was not asked: $why")
            return false
        }
        val host = repo.getPage(hostPageId) ?: return@withLock refuse("its page is gone")
        val row = repo.seamRow(hostPageId, unitId) ?: return@withLock refuse("no row says it is unfinished")
        val below = repo.getPage(row.belowPageId) ?: return@withLock refuse("the page below it is gone")
        // A chapter whose engine cannot be resolved has nothing to ask with, and that is not a crash on his press.
        val cfg = (runCatching { setup(host.chapterId) }.getOrNull() as? Setup.Ready)?.cfg
            ?: return@withLock refuse("the chapter's engine is not ready")
        val band = bandBitmap(host, below, row) ?: return@withLock refuse("the band the row describes could not be cut")
        exposure.retried(unitId, host.index)
        try {
            val box = IntRect(row.boxLeft, row.boxTop, row.boxRight, row.boxBottom).clamp(band.width, band.height)
            if (box.width <= 0 || box.height <= 0) return@withLock refuse("the row's box is outside the band")
            val line = stages.read(band, box, cfg, RegionKind.ENCLOSED).text.trim().ifBlank { null }
                ?: return@withLock refuse("the reader found no text in the box")
            // The same ladder the read pass holds a unit's line to, answered from the row: the pass decided whether this
            // crossing sits in a balloon when both pages' balloons were in hand, and a retry has neither of them to ask
            // again. No letters builds nothing anywhere, one to three only inside a balloon, four anywhere.
            val letters = SeamAmbiguity.lettersIn(line)
            val floor = if (row.held) SEAM_MIN_LETTERS_IN_A_BALLOON else SEAM_MIN_LETTERS_OUTSIDE_BALLOON
            if (letters < floor) {
                RunLog.add("seam: the unit of page ${host.index} reads $letters letter(s) under a floor of $floor: not asked")
                return@withLock false
            }
            // The layer a retry saves has to be the layer a pass saves, and the pass is the only place that could ever
            // measure it: the columns the canvas was cut at, the balloon the line is lettered inside and the cleaned
            // half the export draws over the source lettering all come from the element's own rows on both pages, which
            // are known only after both pages are read. So the pass leaves them on disk for the unit it could not answer,
            // and this press only adds the line to that layer - nothing is recomputed, and the page it is drawn on is the
            // page the pass measured. A unit with no such layer (one recorded before the pass kept its geometry, or one
            // whose canvas could not be cleaned) refuses: a layer that looks right in the database and wrong on the page
            // is worse than an honest failure, and the refusal is one line in the run's log so a press that stored
            // nothing is never a press that did nothing.
            val kept = SeamLayers(repo.files).read(host.file).firstOrNull { it.id == unitId }
            // The geometry is what a press cannot do without - the columns the canvas was cut at, the balloon, the rows of
            // both pages - and it is what the pass leaves for a unit it could not ask. The cleaned half is not: a merged
            // unit's layer is written before any clean has run, so requiring one made his press answer "no geometry" on a
            // unit whose geometry was right there, and the only way it could ever work was a later clean pass that a
            // merged unit never gets. A line stored without a cleaned half is drawn over the layer's fill instead.
            if (kept == null || kept.crop == null) {
                RunLog.add(
                    "seam: the unit of page ${host.index} has a line but no geometry was left for it: not stored",
                )
                return@withLock false
            }
            if (kept.cleanFile == null) {
                RunLog.add(
                    "seam: the unit of page ${host.index} has no cleaned half yet: its line is drawn over its own fill",
                )
            }
            // The one thing a press does not do that [retranslateBubble] does: it does not clean. The clean needs the
            // unit's canvas, the canvas needs the plan the scan built (the element's rows on both pages, which only the
            // read pass holds), and a press has no plan - which is why the pass cleans and leaves the half in the first
            // place. So the pass's clean stands and this press adds the line to it. That is a decision, not an omission:
            // a press that rebuilt a canvas out of a layer would be a clean of pixels this run never read.
            //
            // The unit is a bubble of its page, so the rest of his press is the page's own retranslation: the
            // region the layer kept, the page's context before the join, and the answer applied the way a bubble's
            // answer is - not a request of its own with an empty context and the first string of the reply taken.
            val bubble = unitBubbleOf(kept, line)
            val out = stages.translate(
                band, listOf(regionOf(bubble)), cfg,
                contextOf(runCatching { repo.bubbleList(hostPageId) }.getOrDefault(emptyList()).filter { !it.ignored }),
                chapterId = host.chapterId,
            )
            val target = applied(bubble, out, 0, 1f).translatedText.takeIf { it.isNotBlank() }
                ?: return@withLock refuse("the engine answered with no line")
            val pixels = IntArray(band.width * band.height)
            band.getPixels(pixels, 0, band.width, 0, 0, band.width, band.height)
            repo.saveSeam(host, below, kept.copy(
                source = line, target = target, tgt = cfg.tgt.code,
                fillColor = fillColourInArgb(pixels, band.width, box),
            ))
            repo.clearSeamFailure(hostPageId, unitId)
            RunLog.add("seam: the unit of page ${host.index} was asked on its own and has a line")
            true
        } finally {
            band.recycle()
        }
    }

    /**
     * A box in the band's rows and columns as a box on the page above it.
     *
     * The band is the narrower page's columns centred in each page, so band column zero is page column
     * `bandLeftOn(pageWidth, bandWidth)`; its first row is the page's row `abovePageHeight - seamRow`. Every box the pass
     * reads in the band is turned into a page's rows by this, which is what lets a number in the run's log be compared
     * with the row it is about instead of with a second space.
     */
    internal fun bandToAbovePage(
        box: IntRect, bandWidth: Int, pageWidth: Int, seamRow: Int, abovePageHeight: Int,
    ): IntRect {
        val left = box.left + bandLeftOn(pageWidth, bandWidth)
        val top = abovePageHeight - seamRow + box.top
        return IntRect(left, top, left + box.width, top + box.height)
    }

    /** The band a row describes, cut from the two pages' own files: the bottom of the page above, the top of the below. */
    /**
     * The unit as the bubble its layer describes: the shape the pass traced, the kind the reader gave it, the lines it
     * found, and the line his press read.
     *
     * A press on a unit's row asks the same engine with the same region a page's bubble would be asked with, and the
     * page's own retranslation builds that from a [Bubble]. The layer holds everything such a bubble needs, so the press
     * builds one instead of a region of its own - a region with no lines, no shape and a default kind is the unit asked
     * as something the page never contains.
     */
    /**
     * The style of the page's own bubble that covers this unit's balloon, or null when no bubble of the page does.
     *
     * The unit is a bubble of its page, and a page's bubbles carry the style he set on them. The export used to look this
     * up on every draw, from the balloon the layer kept; the pass now looks it up once, where the balloon is measured,
     * and stores the answer - one lookup, and a unit whose page gave its bubble up says so in the log either way.
     */
    private suspend fun unitStyleOf(page: StudioPage, work: SeamPageWork, fill: Int): BubbleStyle? {
        val balloon = balloonOf(work) ?: return null
        val from = balloon.getOrNull(0) ?: return null
        val to = balloon.getOrNull(1) ?: return null
        // The balloon's own rows on this page, not only its columns: a sound effect drawn above the balloon shares its
        // columns, and taking its style lettered the unit white on white paper. The element's rows on the page above are
        // the rows the balloon occupies there, and the bubble has to be in them.
        val rows = work.extent?.aboveRegion?.space ?: return null
        return runCatching { repo.bubbleList(page.id) }.getOrDefault(emptyList())
            // A sound effect is drawn lettering, not a line of the story: its style is never the unit's.
            .filter { it.polygon.isNotEmpty() && it.kind != RegionKind.SFX }
            .map { b ->
                val xs = b.polygon.map { it.x }
                val ys = b.polygon.map { it.y }
                val across = minOf(xs.max(), to.toFloat()) - maxOf(xs.min(), from.toFloat())
                val down = minOf(ys.max(), rows.bottom.toFloat()) - maxOf(ys.min(), rows.top.toFloat())
                b to if (across > 0f && down > 0f) across * down else 0f
            }
            .filter { it.second > 0f }
            .maxByOrNull { it.second }?.first?.style
            // The ink of that style has to read on this balloon: a page bubble he set white lettering on is not the
            // style for a white balloon, and the unit came out invisible rather than lettered.
            ?.takeIf { styleReadsOn(it, fill) }
    }

    private fun unitBubbleOf(layer: SeamLayer, line: String): Bubble {
        val box = boxOf(layer)
        val kind = runCatching { RegionKind.valueOf(layer.kind) }.getOrDefault(RegionKind.ENCLOSED)
        return Bubble(
            pageId = 0, order = 0, kind = kind,
            polygon = layer.polygon?.takeIf { it.size >= 3 } ?: listOf(
                Pt(box.left.toFloat(), box.top.toFloat()), Pt(box.right.toFloat(), box.top.toFloat()),
                Pt(box.right.toFloat(), box.bottom.toFloat()), Pt(box.left.toFloat(), box.bottom.toFloat()),
            ),
            sourceText = line, translatedText = layer.target,
            region = TextRegion(
                bbox = box, kind = kind, text = line, lines = layer.lines.orEmpty(),
                // The colour the line sits on: the balloon's own when the pass measured one, and white otherwise - the
                // same default the region a page's bubble carries has.
                bgColor = layer.fillColor.takeIf { ((it ushr 24) and 0xFF) > 0 } ?: 0xFFFFFFFF.toInt(), seam = true,
            ),
        )
    }

    private fun bandBitmap(host: StudioPage, below: StudioPage, row: SeamRow): Bitmap? {
        val above = runCatching { BitmapFactory.decodeFile(repo.files.file(host.file).absolutePath) }.getOrNull() ?: return null
        val under = runCatching { BitmapFactory.decodeFile(repo.files.file(below.file).absolutePath) }.getOrNull()
        if (under == null) { above.recycle(); return null }
        try {
            val aboveRows = row.seamRow.coerceAtMost(above.height).coerceAtLeast(0)
            val belowRows = (row.bandRows - row.seamRow).coerceAtMost(under.height).coerceAtLeast(0)
            val width = minOf(row.bandWidth, above.width, under.width)
            if (width <= 0 || aboveRows + belowRows <= 0) return null
            val band = Bitmap.createBitmap(width, aboveRows + belowRows, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(band)
            canvas.drawBitmap(
                above, Rect(0, above.height - aboveRows, width, above.height), Rect(0, 0, width, aboveRows), null,
            )
            canvas.drawBitmap(
                under, Rect(0, 0, width, belowRows), Rect(0, aboveRows, width, aboveRows + belowRows), null,
            )
            return band
        } finally {
            above.recycle()
            under.recycle()
        }
    }

    /**
     * Whether this row is one of the joins a run plans: the same two pages, and mostly the same box.
     *
     * By overlap, not by the box to the pixel. A unit's id carries its box written into it, and an ordinary re-read moves
     * a box a pixel or two - matched by the id, a unit he had already answered came back as a unit nothing planned the
     * moment the reading shifted, and was forgotten with the line he gave it.
     */
    private fun SeamRow.joinsOne(planned: List<ChapterSeams.PlannedJoin>): Boolean =
        planned.any { join ->
            join.hostPageId == hostPageId && join.belowPageId == belowPageId &&
                sameJoin(IntRect(boxLeft, boxTop, boxRight, boxBottom), join.box)
        }

    /** The row the pass already has for this join, whatever box it was filed under. */
    private suspend fun seamRowFor(host: StudioPage, below: StudioPage?, tight: IntRect): SeamRow? =
        runCatching { repo.seamRows(host.id) }.getOrNull()?.firstOrNull { row ->
            (below == null || row.belowPageId == below.id) &&
                sameJoin(IntRect(row.boxLeft, row.boxTop, row.boxRight, row.boxBottom), tight)
        }

    /** A stored layer's box, in the band coordinates a unit's box is in. */
    private fun boxOf(layer: SeamLayer): IntRect =
        IntRect(layer.box.getOrElse(0) { 0 }, layer.box.getOrElse(1) { 0 }, layer.box.getOrElse(2) { 0 }, layer.box.getOrElse(3) { 0 })

    /** The id a unit's row and its layer are filed under: the page it is hosted on and the box of the crop it sends. */
    private fun seamUnitId(page: StudioPage, tight: IntRect): String =
        "${SEAM_ITEM_ID}${page.id}:${tight.left},${tight.top},${tight.width}x${tight.height}"

    /** What one page's reading found: what it kept, and every box it found before the unit's were taken out. */
    internal class ReadBoxes(val kept: List<TextRegion>, val all: List<TextRegion>) {
        /** The boxes a boundary's verdict is asked about, with the kind and the balloon the reader gave each. */
        fun detected(): List<SeamAmbiguity.Detected> = all.map { region ->
            // A region the engine reads from its crop carries a filler for its text, and the filler is a word: counting
            // it would make every unread region look like lettering worth carrying. Unread is no letters at all, and no
            // letters builds nothing - the region keeps its box and the boundary is not built for it.
            // Digits count and spaces and punctuation do not: a bubble of "42" says something, a bubble of "?!" does not.
            val unread = region.unread || region.unreadable
            val letters = if (unread) 0 else SeamAmbiguity.lettersIn(region.text)
            // The lettering and the colours go with the box: the unit's canvas is cleaned as one balloon, and the cleaner
            // masks the glyphs its region carries - a box alone is the rectangle over the balloon this pass removes.
            SeamAmbiguity.Detected(
                region.kind, region.bbox, region.container, letters,
                lines = region.lines, mask = region.mask, bgColor = region.bgColor, fgColor = region.fgColor,
                text = region.text, angle = region.angle, vertical = region.vertical, state = region.state,
            )
        }
    }

    /**
     * Puts a page's own boxes back after a boundary turned out not to be a cut.
     *
     * The page gave its half of the element up to the unit, and the unit is not carried: left as it is, that line would
     * be read by neither - the page no longer lists it and nothing else asks for it. The list is the one the reader
     * found, in its own order, so the page's context and its positions are what they would have been.
     */
    private suspend fun restoreBoxes(page: StudioPage?, read: ReadBoxes, cfg: TranslateConfig) {
        if (page == null || read.all == read.kept) return
        val latest = repo.getPage(page.id) ?: return
        repo.saveDetection(latest, bubblesOf(page.id, read.all, SfxRenderer.modeOf(cfg.sfxMode)))
    }

    /**
     * What a run says about an ambiguous boundary nothing answered.
     *
     * The verdict is asked about the balloons the reader found on both pages, so a page this run did not read leaves the
     * boundary unanswered. It keeps the behaviour it has today - no unit - and the run says so in its own log instead of
     * reporting the boundary as art: a silent verdict is one nobody can look at.
     */
    internal fun unjudgedSeamLines(plan: SeamChapterPlan, chapterPages: List<StudioPage>): List<String> =
        plan.unjudged().mapNotNull { place ->
            val host = chapterPages.getOrNull(place) ?: return@mapNotNull null
            val below = chapterPages.getOrNull(place + 1) ?: return@mapNotNull null
            "seam: boundary ${host.index}/${below.index} was not judged (page ${below.index} was not read this run); " +
                "the unit is built as it is today"
        }

    /**
     * The unit's line read by the app's own OCR, off the crop the scan cut across the join.
     *
     * The crop is the element the two pages share, tight to it, and the reader is the one every bubble already goes
     * through ([StudioStages.read], the on-device detector): a text engine gets the line as text, which is the only thing
     * it can translate. Nothing is returned when the crop holds no legible text, and the unit is then unfinished rather
     * than sent empty.
     */
    /**
     * Whether the crossing this page hosts sits in a balloon: the plan's own answer, asked once, after both pages were
     * read.
     *
     * The answer is the reason, not the verdict. A boundary is a cut for two different reasons - a balloon holds its
     * ink, or its line was long enough on its own - and only the first says anything about a balloon. Read as the
     * verdict, every long line on bare art would pass as ballooned and the short-line floor would never see the art it
     * exists for.
     *
     * A boundary the plan never judged is not refused here: an unanswered boundary is the run's business to report, not
     * this pass' to read as art, and refusing on a missing answer would refuse the balloon's own lettering.
     */
    private fun judgedInABalloon(place: Int, seams: StudioTranslator.ChapterSeams?): Boolean =
        when (seams?.plan?.judgedWhy(place)) {
            // A boundary the run never answered keeps the balloon's floor: a line carried at one letter is the cautious
            // side, and an unanswered boundary is one the run could not judge rather than one it judged as art.
            null, SeamAmbiguity.Why.CONTAINER_BOTH_SIDES -> true
            else -> false
        }

    private suspend fun readUnitText(crop: IntArray, work: SeamPageWork, cfg: TranslateConfig): String? {
        val width = work.tight.width
        val height = work.tight.height
        if (width <= 0 || height <= 0 || crop.size < width * height) return null
        val band = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        band.setPixels(crop, 0, width, 0, 0, width, height)
        return try {
            stages.read(band, IntRect(0, 0, width, height), cfg, RegionKind.ENCLOSED).text.trim().ifBlank { null }
        } finally {
            band.recycle()
        }
    }

    /**
     * The engine to name when the failure is not one an engine reported: the one the batch choice names. The Studio
     * translates with that choice and never with the reader's, so a message about a run names the engine the run used.
     */
    private suspend fun engineForMessage(): EngineId =
        runCatching { settings.current().batchEngineId }.getOrDefault(EngineId.GOOGLE)

    /**
     * An exception that is not an [EngineFailure], said as one so the card can show it instead of the app closing.
     * The reason is the exception's type, never its message: a raw exception string can carry a file path or a whole
     * reply from a server, and the UI's rule is that no bare exception string reaches it.
     */
    private fun unexpected(engine: EngineId, t: Throwable): EngineFailure = when {
        t is OutOfMemoryError -> EngineFailure.Unavailable(engine, OUT_OF_MEMORY)
        StorageSpace.isFull(t) -> EngineFailure.Unavailable(engine, STORAGE_FULL)
        else -> EngineFailure.Unavailable(engine, t.javaClass.simpleName.ifBlank { UNKNOWN_ERROR })
    }

    private fun set(run: ChapterRun) {
        when {
            run.phase == RunPhase.QUEUED -> cancelled -= run.chapterId
            run.phase != RunPhase.CANCELLED && run.chapterId in cancelled -> return
        }
        _runs.update { it + (run.chapterId to run) }
    }

    companion object {
        /** A re-read replaces the bubbles, so what was made from the old ones goes too. */
        private val CLEARED_BY_READING = setOf(StudioStage.DETECTED, StudioStage.READ, StudioStage.TRANSLATED, StudioStage.CLEANED, StudioStage.REVIEWED)
        const val BUBBLE_EDIT_CHANGED = "Bubble changed while translating"
        /** The id a seam item carries, so the engine sees an item that is not the page's and the reply cannot be mixed up. */
        private const val SEAM_ITEM_ID = "seam:"

        /**
         * How many chances one unit gets: its host page's request, and four more from later pages of the same run.
         *
         * One number, one place. A chance is a reply that arrived and was parsed - a request that failed, or a page the
         * cache answered, spends none - so five chances are five real answers that came back without the line. Nothing
         * is ever asked on its own: a call of the unit's own is his to start, from the unit's row.
         */
        const val SEAM_UNIT_CHANCES = 5

        /** How many decided boundaries the process keeps: a few chapters' worth, and then the oldest answer goes. */
        private const val SEAM_SCAN_CACHE_MAX = 4096

        /** How long a page waits for its unit's line before carrying on without it. The unit rides with the page's call. */
        private const val SEAM_WAIT_MS = 30_000L
        /** What a unit's context pair says when the engine read the lettering but did not say what it read. */
        private const val SEAM_SOURCE_UNKNOWN = "…"
        /** The margin the unit's crop keeps around the element, so a glyph's edge is not cut off. */
        private const val SEAM_CROP_MARGIN_PX = 8

        /**
         * The letters a line no balloon holds must have before it is worth a unit: the same floor the ownership pass
         * names, applied where the balloons are known.
         */
        private const val SEAM_MIN_LETTERS_OUTSIDE_BALLOON = SeamOwnership.MIN_UNIT_CHARS

        /**
         * The letters a balloon's line needs: one, because a balloon of one character is still a balloon.
         *
         * The step below it is zero, and zero carries nothing anywhere - a balloon with no letters in it is not a line,
         * and a crop nothing could read is a crop of no letters.
         */
        private const val SEAM_MIN_LETTERS_IN_A_BALLOON = 1


        const val CLEAN_INPUT_CHANGED = "Sound effect changed while cleaning"
        const val NO_BUBBLE_TRANSLATION = "No replacement translation returned"
        const val UNREADABLE_PAGE = "Unreadable page"

        /** The line at the join was not translated: the engine dropped the unit and the call that carried it alone failed. */
        const val SEAM_NOT_READ = "The line across the page join was not translated"

        /**
         * The same, and why nothing decided whether the line was one: the boundary's verdict needs the balloons of both
         * pages, and this run did not read the page below it. The unit was built anyway - an extra unit costs one item,
         * a wrong CLEAN loses the element - so the row says which of the two it was.
         */
        const val SEAM_NOT_JUDGED =
            "The line across the page join was not translated: this run did not read the page below it, so the boundary was not judged"

        /** The page beside the unit was read again and this run did not ask the unit, so its line is not this reading's. */
        const val SEAM_READ_AGAIN = "The page beside it was read again, so the line across the join is not in this reading"

        /** The line was merged with a neighbouring one by the detector, so the page keeps it and the join carries nothing. */
        const val SEAM_MERGED = "The line at the page join was read as part of a neighbouring line and stayed on its page"

        /** The join's crop could not be cut out of the two pages, so there was nothing to send. */
        const val SEAM_NO_CROP = "The join's own crop could not be cut out of its two pages"

        /**
         * Why a run refuses to start: its source and target are the same language. A reason the UI words
         * (core/ui's FailureText knows this exact sentence), so no screen ever shows the raw string.
         */
        const val SAME_LANGUAGE = "Same source and target language"

        /** A series whose language is not one of [Lang.sourceChoices]: there is no detector or recognizer for it. */
        const val UNREADABLE_LANGUAGE = "This app cannot read from this chapter's language"

        /** Reasons an unexpected failure is reported with; shown under the engine's name. */
        const val STORAGE_FULL = "Storage full"
        const val OUT_OF_MEMORY = "Out of memory"
        const val UNKNOWN_ERROR = "Unexpected error"
        const val CLEAN_WRITE_FAILED = "The clean layer could not be written"

        private const val TAG = "StudioTranslator"

        /** How many times a page is tried again after the connection went away under it before the run stops. */
        private const val NETWORK_RETRIES = 2

        /**
         * Pages that may fail one after another before the run stops.
         *
         * A reply the engine could not read or a page that took too long fails its page and the chapter carries on,
         * which is right for one page. An engine that has stopped working properly fails every page the same way, and
         * the chapter then pays for each of them, a repair call behind every one, and so does every chapter after it in
         * a batch. Three in a row is the point where the trouble is the engine and not the page: the run stops on a
         * failure [stopsTheRun] holds the batch on, so the rest of the series waits for the user instead.
         */
        const val PAGES_IN_A_ROW_BEFORE_STOP = 3

        /** The margin a unit's canvas keeps around its balloon, as a share of the balloon's width: 3% either side. */
        const val CROP_MARGIN = 0.03f

        /**
         * The failure a run stops on when page after page fails: said as a shared one, so the batch holds the chapters
         * behind this one rather than walking the rest of the series into the same wall.
         */
        private fun tooManyPagesFailed(engine: EngineId, pages: Int) =
            EngineFailure.Unavailable(engine, "$pages pages in a row could not be translated")

        /** The image id a summary item carries: it belongs to no page, and nothing reads it back. */
        const val SUMMARY_KEY = "summary"

        /** One thread at background priority for chapter runs (editor actions run on their caller's). */
        private val RUN_DISPATCHER = Executors.newSingleThreadExecutor { work ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }, "studio-run")
        }.asCoroutineDispatcher()

        private val json = Json { ignoreUnknownKeys = true }

        fun seriesKey(mangaId: Long) = GlossaryEntry.studioKey(mangaId)

        /**
         * A page needs reading when it never was, or when it was detected for an engine that reads the crops (no OCR
         * text) and the engine now needs the text.
         */
        fun needsReading(page: StudioPage, read: Boolean): Boolean =
            StudioStage.DETECTED !in page.stages || (read && StudioStage.READ !in page.stages)

        /**
         * Failures that would fail every page the same way stop the run at once: no key, no quota, no model, a missing
         * language pack, no network, an engine that cannot be used. A timeout or an unreadable reply is per page.
         */
        /** A failure's name for the run's log: its own kind, and for a network failure which kind of network it was. */
        fun failureName(f: EngineFailure): String =
            if (f is EngineFailure.Network) "Network(${f.kind})" else f.javaClass.simpleName

        fun stopsTheRun(f: EngineFailure): Boolean = when (f) {
            is EngineFailure.Malformed -> false
            // A rate limit and a busy provider are the page's own: the engine has already waited the provider's own
            // number out ([com.smnexstudio.panelglass.core.engine.EngineRetry]) before it says this, and a model that
            // asks to be waited for is not a model that has stopped working. One page that hit it is recorded and the
            // run carries on; three in a row still move the ladder, which is what a provider that means it looks like.
            is EngineFailure.RateLimited, is EngineFailure.Overloaded -> false
            // A call that timed out is this page's own, the way the watchdog's is: one slow reply on a flaky connection
            // used to end the whole run and hold the chapters behind it, though nothing about the engine was wrong.
            // Three in a row still stop it ([PAGES_IN_A_ROW_BEFORE_STOP]), which is what tells an engine that has
            // stopped answering apart from one slow page. No connection at all, and a TLS handshake that fails (a proxy
            // re-signing the connection), do fail every page behind them the same way.
            is EngineFailure.Network -> f.kind != NetworkKind.TIMEOUT
            // A page too large to hold is that page's failure, not the batch's: the next page may decode, and a series
            // is not worth stopping over one strip. Everything else an Unavailable says (no key, no model, no quota, no
            // network) fails every page behind it the same way, and that is what stopping the run is for.
            //
            // The phone's own room is not one of those. A full disk, a clean layer that could not be written and a page
            // too big to hold are this page's own failure: they are recorded as the page failure they are, and the batch
            // decides what to do about them - [outOfRoom] is the one that stops it, because space is not the engine's
            // fault and "the engine failed" is not what the row should say about it.
            is EngineFailure.Unavailable ->
                !f.reason.startsWith("Watchdog") && f.reason != UNREADABLE_PAGE && f.reason != OUT_OF_MEMORY &&
                    f.reason != STORAGE_FULL && f.reason != CLEAN_WRITE_FAILED &&
                    // A page that spent its request ceiling is that page's: the next page may answer on the first call.
                    f.reason != com.smnexstudio.panelglass.core.model.PAGE_REQUEST_CAP &&
                    // A shape the model could not hold is that page's answer, not the engine being gone: the custom
                    // engine's own refusals all say "contract:". One odd page must not stop a batch of chapters; a model
                    // that cannot hold any shape fails every page, and three in a row is what stops the run then.
                    !f.reason.startsWith("contract:")
            else -> true
        }

        /**
         * Whether the phone had no room left to write in.
         *
         * Every chapter behind this one would hit the same wall, so a batch stops on it - but not as a shared engine
         * failure, which names nothing he can do: it stops on a save failure whose reason is the space, and whose row
         * offers the folder picker, because another folder may be on a card that has room.
         */
        fun outOfRoom(f: EngineFailure): Boolean = f is EngineFailure.Unavailable && f.reason == STORAGE_FULL

        fun encode(f: EngineFailure): String = json.encodeToString(EngineFailure.serializer(), f)
        // Written on a failed page but never read back: the tile says "failed" and nothing names the reason yet.
        // Kept so the stored JSON can be read the day the tile says what went wrong.
        fun decode(s: String?): EngineFailure? = s?.let { runCatching { json.decodeFromString(EngineFailure.serializer(), it) }.getOrNull() }

        /** A detected region as a bubble: the balloon (else the text box) as a rectangle; no glyph mask is stored. */
        fun bubblesOf(pageId: Long, regions: List<TextRegion>, sfxMode: SfxEditMode = SfxEditMode.REPLACE): List<Bubble> = regions.mapIndexed { i, r ->
            val box = r.container ?: r.bbox
            val b = Bubble(
                pageId = pageId, order = i, kind = r.kind, polygon = rect(box),
                sourceText = if (r.unread) "" else r.text,
                region = r.copy(mask = null),
            )
            // A sound effect starts in the Settings' mode (Replace erases it at the clean stage).
            if (r.kind == RegionKind.SFX) b.copy(sfx = SfxRenderer.initial(b, sfxMode)) else b
        }

        fun rect(b: IntRect) = listOf(
            Pt(b.left.toFloat(), b.top.toFloat()), Pt(b.right.toFloat(), b.top.toFloat()),
            Pt(b.right.toFloat(), b.bottom.toFloat()), Pt(b.left.toFloat(), b.bottom.toFloat()),
        )

        /**
         * The region to translate for a bubble: its detected region with the source text as it is now (the user may
         * have corrected it); a bubble the user drew gets a region from its polygon.
         */
        fun regionOf(b: Bubble): TextRegion {
            val r = b.region
            if (r != null) return if (r.unread && b.sourceText.isBlank()) r else r.copy(text = b.sourceText)
                .let { if (it.unread) it.copy(state = com.smnexstudio.panelglass.core.model.ReadState.READ) else it }
            val xs = b.polygon.map { it.x }
            val ys = b.polygon.map { it.y }
            val box = IntRect(xs.min().roundToInt(), ys.min().roundToInt(), xs.max().roundToInt(), ys.max().roundToInt())
            return TextRegion(bbox = box, kind = b.kind, text = b.sourceText, container = box)
        }

        /** The last two lines of a page that has them: continuity context for the next page. */
        fun contextOf(bubbles: List<Bubble>): List<ContextPair> = bubbles
            .filter { !it.ignored && it.sourceText.isNotBlank() && it.translatedText.isNotBlank() }
            .map { ContextPair(it.sourceText, it.translatedText) }
            .takeLast(2)
    }


}

/** An axis-aligned rectangle: the detected box, not a shape someone drew or traced. */
internal fun isBox(p: List<Pt>): Boolean = p.size == 4 && p.all { a -> p.count { it.x == a.x } == 2 && p.count { it.y == a.y } == 2 }

internal fun mayTraceBalloon(bubble: Bubble): Boolean =
    bubble.kind == RegionKind.ENCLOSED && bubble.region?.preserveStudioPolygon == false && isBox(bubble.polygon)

/**
 * The bubble a unit's canvas is cleaned as: one balloon, its lettering moved into the canvas's own rows and columns.
 *
 * The region is built from the two halves the pass kept - each half's box, its container and its lettering, moved by
 * the rows and columns the canvas was cut at - because the cleaner masks the glyphs its region carries and fills the
 * shape it is given. A region with a box and no lines is filled as a box, which is the rectangle over the balloon that
 * the unit exists to remove. Pulled out of [cleanCanvas] so a test can drive it on a canvas it built itself: this is
 * the one path with no counters of its own in the run's log, and the one that has been wrong three times.
 */
internal fun unitCanvasBubble(
    canvas: SeamCanvas,
    aboveTop: Int,
    cropLeft: Int,
    above: SeamAmbiguity.Detected,
    below: SeamAmbiguity.Detected,
    outline: List<Pt>?,
    target: String,
): Bubble {
    val seamRow = canvas.seamRow
    fun mapped(box: IntRect, lower: Boolean): IntRect {
        val top = if (lower) box.top + seamRow else box.top - aboveTop
        val bottom = if (lower) box.bottom + seamRow else box.bottom - aboveTop
        // The columns are the crop's own too: the canvas's column zero is the crop's left column of the page.
        return IntRect(
            (box.left - cropLeft).coerceIn(0, canvas.width),
            top.coerceIn(0, canvas.rows),
            (box.right - cropLeft).coerceIn(0, canvas.width),
            bottom.coerceIn(0, canvas.rows),
        )
    }
    val textAbove = mapped(above.box, lower = false)
    val textBelow = mapped(below.box, lower = true)
    val box = textAbove.union(textBelow)
    val container = above.container?.let { mapped(it, lower = false) }
        ?.union(below.container?.let { mapped(it, lower = true) } ?: textBelow)
    // The lettering itself, in the canvas's own rows and columns: the cleaner masks the glyphs its region carries, and
    // a region with a box and no lines is filled as a box - the rectangle over the balloon that this work removes.
    // Each half's lines are the reader's own, moved by the rows it was cut at, and its glyph mask the same way.
    val lines = buildList {
        above.lines.forEach { add(it.copy(bbox = mapped(it.bbox, lower = false))) }
        below.lines.forEach { add(it.copy(bbox = mapped(it.bbox, lower = true))) }
    }
    val mask = if (above.mask != null || below.mask != null) {
        val merged = GlyphMask.empty(0, 0, canvas.width, canvas.rows)
        fun copyOf(source: GlyphMask?, lower: Boolean) {
            if (source == null) return
            for (y in 0 until source.height) for (x in 0 until source.width) {
                if (!source[x, y]) continue
                val cx = source.left + x - cropLeft
                val cy = if (lower) source.top + y + seamRow else source.top + y - aboveTop
                if (cx in 0 until canvas.width && cy in 0 until canvas.rows) merged.set(cx, cy, true)
            }
        }
        copyOf(above.mask, lower = false)
        copyOf(below.mask, lower = true)
        merged
    } else {
        null
    }
    val bubble = Bubble(
        id = 0,
        pageId = 0,
        order = 0,
        // The line the unit is lettered with, and the reason the cleaner touches it at all: `cleansable` refuses a
        // bubble whose translated text is blank, so without this the canvas came back exactly as it was read.
        translatedText = target,
        kind = above.kind,
        polygon = outline ?: listOf(
            Pt(0f, 0f), Pt(canvas.width.toFloat(), 0f),
            Pt(canvas.width.toFloat(), canvas.rows.toFloat()), Pt(0f, canvas.rows.toFloat()),
        ),
        // The above half's own region, with only what the canvas changes written over it: the box and the container
        // in the canvas's rows, the lettering moved into them, and the glyphs. Everything else - the kind, the text,
        // the angle, the state, the colours - is what the reader gave the page's own bubble, because the unit is one.
        region = TextRegion(
            bbox = box, kind = above.kind, text = above.text, container = container,
            lines = lines, mask = mask, bgColor = above.bgColor, fgColor = above.fgColor,
            angle = above.angle, vertical = above.vertical, state = above.state,
        ),
    )
    return bubble
}
