package com.smnexstudio.panelglass.feature.studio.review

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.BrushStroke
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.UserFont
import com.smnexstudio.panelglass.core.model.SfxEdit
import com.smnexstudio.panelglass.core.model.SfxEditMode
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.render.SfxRenderer
import com.smnexstudio.panelglass.core.ocr.LamaInpainter
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.feature.studio.fonts.UserFontStore
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StageRules
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TranslationOwner
import com.smnexstudio.panelglass.core.render.StudioRenderer
import com.smnexstudio.panelglass.feature.studio.translate.PauseReason
import com.smnexstudio.panelglass.feature.studio.translate.StrokeStore
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** The zoom each chapter was last reviewed at (relative to the fit), for this app session. */
@Singleton
class ReviewMemory @Inject constructor() {
    private val zooms = HashMap<Long, Float>()
    fun zoom(chapterId: Long): Float = zooms[chapterId] ?: 1f
    fun remember(chapterId: Long, zoom: Float) { zooms[chapterId] = zoom }
}

/** What the editor is waiting for, if anything: a bubble being translated again, one being added, a page clean. */
sealed interface ReviewBusy {
    data class Retranslating(val bubbleId: Long) : ReviewBusy
    data object Adding : ReviewBusy
}

/** Which version of the page the canvas shows (docs/STUDIO_PLAN.md › layer toggles, as in Koharu). */
enum class Layer { ORIGINAL, CLEAN, FINAL }

/**
 * The review editor of one chapter: its pages, the current page's layers and bubbles, the selection, and every edit.
 * Text edits are saved as the user types (debounced), so leaving the screen never loses work. Every edit is one step
 * of an undo / redo stack kept per page. An edit to what the clean layer is built from (a bubble's shape, a dismissed
 * or added bubble, a brush stroke) clears the page's [StudioStage.CLEANED] and rebuilds the layer in the background.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class ReviewViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: StudioRepository,
    private val translator: StudioTranslator,
    private val renderer: StudioRenderer,
    val memory: ReviewMemory,
    private val settings: SettingsRepository,
    private val glossary: GlossaryRepository,
    private val lama: LamaInpainter,
    userFontStore: UserFontStore,
    handle: SavedStateHandle,
) : ViewModel() {
    /** Favourite fonts (ordered) and the user's fonts, for the font browser. */
    val fontFavourites: StateFlow<List<String>> = settings.fontFavourites.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val userFonts: StateFlow<List<UserFont>> = userFontStore.fonts.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun toggleFavourite(id: String) = viewModelScope.launch { settings.toggleFontFavourite(id) }
    /** Whether cleanup over artwork uses LaMa (else the editor suggests installing it where it matters). */
    val lamaAvailable: Boolean get() = lama.available

    val chapterId: Long = handle.get<String>("chapterId")?.toLongOrNull() ?: 0L

    val chapter: StateFlow<Chapter?> = repo.chapter(chapterId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val manga: StateFlow<Manga?> = chapter.filterNotNull().flatMapLatest { repo.manga(it.mangaId) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val pages: StateFlow<List<StudioPage>> = repo.pages(chapterId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pageIndex = MutableStateFlow(handle.get<String>("page")?.toIntOrNull() ?: 0)

    val page: StateFlow<StudioPage?> = combine(pages, pageIndex) { list, i -> list.getOrNull(i.coerceIn(0, (list.size - 1).coerceAtLeast(0))) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val pageId = page.map { it?.id }.distinctUntilChanged()

    val bubbles: StateFlow<List<Bubble>> = pageId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repo.bubbles(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val selected = MutableStateFlow<Long?>(null)
    val busy = MutableStateFlow<ReviewBusy?>(null)

    /**
     * Why a chapter run in progress is waiting, or null when it is not waiting.
     *
     * The editor shares one model with a batch, so an edit made while the batch is paused waits on the same lock the
     * paused page holds. A spinner with no reason reads as a hang; the reason the run gives is the sentence to show.
     */
    val runPaused: StateFlow<PauseReason?> = translator.runs
        .map { runs -> runs.values.firstOrNull { it.active }?.paused }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The last failure of a single-bubble action, until the user sees it. */
    val failure = MutableStateFlow<EngineFailure?>(null)
    /**
     * An edit the database refused to write, until the user sees it. Its own state, not an [EngineFailure]: nothing
     * failed at an engine, and the message has to say a save did not happen rather than a translation did.
     */
    val saveFailure = MutableStateFlow(false)
    /** A brush stroke the storage refused to write, until the user sees it. */
    val brushWriteFailed = MutableStateFlow(false)
    private val brushLock = Mutex()

    /** Text typed but not saved yet (bubble id → text), so the fields never jump back while the database catches up. */
    val draftSource = MutableStateFlow<Map<Long, String>>(emptyMap())
    val draftTranslation = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val saves = HashMap<Long, Job>()
    /**
     * Saves and recycling that must finish after the screen is left, when [viewModelScope] is already cancelled.
     * Its job is kept apart from the scope so the scope can be closed once that last work is done: a scope nobody
     * closes would outlive the screen and keep this view model, its flows and its tiles alive with it.
     */
    private val flushJob = SupervisorJob()
    private val flushScope = CoroutineScope(flushJob + Dispatchers.IO)
    /**
     * Where the work a page turn or a screen leaving hands off runs. Production leaves it at [Dispatchers.IO]; a test
     * sets its own so it can hold that work back until the new page is on screen, which is the moment it used to write
     * into the wrong page.
     */
    internal var flushDispatcher: CoroutineDispatcher = Dispatchers.IO
    /**
     * A style being changed (slider dragged, colour picked) and a shape whose corner is being dragged, not saved yet:
     * the Final layer previews them at once, and a style is saved as one undo step when the changes pause.
     */
    val draftStyle = MutableStateFlow<Map<Long, BubbleStyle>>(emptyMap())
    val previewFill = MutableStateFlow<Pair<Long, Int>?>(null)
    val draftPolygon = MutableStateFlow<Map<Long, List<Pt>>>(emptyMap())
    private val styleSaves = HashMap<Long, Job>()
    /** A sound effect's mode, look or transform being changed, previewed and saved like a style. */
    val draftSfx = MutableStateFlow<Map<Long, SfxEdit>>(emptyMap())
    private val sfxSaves = HashMap<Long, Job>()

    // ---- layers --------------------------------------------------------------------------------

    val layer = MutableStateFlow(Layer.FINAL)
    /** The original page's pixels (downsampled base + zoom tiles), opened off the main thread. */
    val tiles = MutableStateFlow<PageTiles?>(null)
    /** The clean layer's, when the page has one. */
    val cleanTiles = MutableStateFlow<PageTiles?>(null)
    val currentClean = MutableStateFlow<Long?>(null)
    /** The lettered page, rendered from the clean layer's base as the bubbles change. */
    val finalTiles = MutableStateFlow<PageTiles?>(null)
    /** A clean layer is being rebuilt. */
    val cleaning = MutableStateFlow(false)
    private val tileBudget = PageTiles.budgetFor(context)
    private var cleanJob: Job? = null

    /** The language the page is lettered in. */
    val target: StateFlow<Lang> = combine(chapter, manga) { c, m -> c?.language ?: m?.tgtLang ?: Lang.EN }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Lang.EN)

    // ---- strokes and undo ----------------------------------------------------------------------

    val strokes = MutableStateFlow<List<BrushStroke>>(emptyList())
    data class PendingBrushStroke(val pageId: Long, val stroke: BrushStroke)
    data class BrushInk(val saved: List<BrushStroke> = emptyList(), val pending: List<PendingBrushStroke> = emptyList())
    val brushInk = MutableStateFlow(BrushInk())

    /**
     * One step of the page's history. [mergeKey] ties changes of one kind made in a row together (a slider dragged with
     * "every bubble" on), so they undo as the single gesture they were.
     */
    private class Edit(
        val undo: suspend () -> Unit, val redo: suspend () -> Unit, val mergeKey: Any? = null,
        val brushChange: Boolean = false,
    )
    private class PageHistory(val undo: ArrayDeque<Edit> = ArrayDeque(), val redo: ArrayDeque<Edit> = ArrayDeque())
    private val history = HashMap<Long, PageHistory>()
    private fun historyFor(pageId: Long): PageHistory = history.getOrPut(pageId) { PageHistory() }
    val canUndo = MutableStateFlow(false)
    val canRedo = MutableStateFlow(false)

    init {
        // A new page opens its own tiles, strokes and in-session history.
        viewModelScope.launch {
            // collectLatest: a page left before it finished loading is dropped, never applied late. The clean layer is
            // not touched here: the collector below owns it.
            page.map { it?.id to it?.file }.distinctUntilChanged().collectLatest { (id, file) ->
                val old = listOfNotNull(tiles.value, finalTiles.value)
                tiles.value = null; finalTiles.value = null
                // The previous page's strokes go with its tiles: a page with no strokes file of its own would otherwise
                // open wearing the ones he painted on the page before it.
                strokes.value = emptyList()
                brushInk.update { it.copy(saved = emptyList()) }
                brushWriteFailed.value = false
                selected.value = null
                flags(id)
                recycleLater(old)
                if (id != null && file != null) {
                    val opened = withContext(Dispatchers.IO) {
                        PageTiles.open(repo.files.file(file), tileBudget) to StrokeStore.read(repo.files.file(StudioFiles.layer(file, StudioFiles.STROKES)))
                    }
                    tiles.value = opened.first
                    strokes.value = opened.second
                    brushInk.update { it.copy(saved = opened.second) }
                }
            }
        }
        // The clean layer is (re)opened whenever the page gains Cleaned: a run or an edit just rebuilt it. While the
        // same page is being cleaned again its old layer stays on screen; another page never shows it.
        viewModelScope.launch {
            var shownFor: Long? = null
            page.map { p -> p?.let { Triple(it.id, it.file, StudioStage.CLEANED in it.stages) } }.distinctUntilChanged().collectLatest { key ->
                currentClean.value = null
                if (key != null && !key.third && key.first == shownFor) return@collectLatest
                val opened = if (key == null || !key.third) null else withContext(Dispatchers.IO) {
                    repo.files.file(StudioFiles.layer(key.second, StudioFiles.CLEAN)).takeIf { it.isFile }?.let { PageTiles.open(it, tileBudget) }
                }
                val old = cleanTiles.value
                cleanTiles.value = opened
                currentClean.value = key?.first?.takeIf { opened != null }
                shownFor = key?.first
                if (old != null && old !== opened) recycleLater(listOf(old))
            }
        }
        // A page without a clean layer (an edit cleared it, or it was never cleaned) gets one.
        viewModelScope.launch {
            page.collect { p ->
                if (p == null || StudioStage.DETECTED !in p.stages) return@collect
                // A page cleaned before balloons were traced (their shape still the detected rectangle) is cleaned again
                // once, which traces them: fill, border and text then follow each balloon.
                val untraced = repo.bubbleList(p.id).any { com.smnexstudio.panelglass.feature.studio.translate.mayTraceBalloon(it) }
                if (translator.needsCurrentClean(p) || untraced) scheduleClean(p.id)
            }
        }
        // The Final layer follows every change: bubbles, unsaved text, style and shape, the clean layer, the target language.
        viewModelScope.launch {
            val stylesWithFill = combine(draftStyle, previewFill, bubbles) { styles, fill, rows ->
                if (fill == null) styles else {
                    val (id, color) = fill
                    val base = styles[id] ?: rows.firstOrNull { it.id == id }?.style
                    if (base == null) styles else styles + (id to base.copy(fillColor = color))
                }
            }
            val previewed = combine(bubbles, draftTranslation, stylesWithFill, draftPolygon, draftSfx) { b, text, style, poly, sfx ->
                b.map { x ->
                    if (x.id !in text && x.id !in style && x.id !in poly && x.id !in sfx) x
                    else x.copy(
                        translatedText = text[x.id] ?: x.translatedText,
                        style = style[x.id] ?: x.style,
                        polygon = poly[x.id] ?: x.polygon,
                        sfx = sfx[x.id] ?: x.sfx,
                    )
                }
            }
            combine(previewed, cleanTiles, tiles, target) { b, c, t, tgt -> Render(b, c ?: t, tgt) }
                .debounce(RENDER_DEBOUNCE_MS)
                .collect { r -> renderFinal(r) }
        }
    }

    private class Render(val bubbles: List<Bubble>, val source: PageTiles?, val tgt: Lang)

    private suspend fun renderFinal(r: Render) {
        val src = r.source ?: return
        val shown = r.bubbles
        val out = withContext(Dispatchers.Default) {
            if (src.base.isRecycled) return@withContext null
            val scale = src.base.width.toFloat() / src.pageW
            runCatching { renderer.render(src.base, shown, r.tgt, scale) }.getOrNull()
        } ?: return
        val old = finalTiles.value
        finalTiles.value = PageTiles.ofBitmap(out, src.pageW, src.pageH)
        if (old != null) recycleLater(listOf(old))
    }

    /** A frame may still be drawing these: their bitmaps are recycled a little later. */
    private fun recycleLater(old: List<PageTiles>) {
        if (old.isNotEmpty()) flushScope.launch { delay(RECYCLE_DELAY_MS); old.forEach { it.close() } }
    }

    /** The pixels the canvas draws for [layer]: a missing clean layer shows the original until it is built. */
    fun tilesFor(layer: Layer, original: PageTiles?, clean: PageTiles?, final: PageTiles?): PageTiles? = when (reviewDrawnLayer(layer, hasClean = clean != null, hasFinal = final != null)) {
        Layer.ORIGINAL -> original
        Layer.CLEAN -> clean
        Layer.FINAL -> final
    }

    fun setLayer(l: Layer) { layer.value = l }

    private fun scheduleClean(pageId: Long) {
        cleanJob?.cancel()
        cleanJob = viewModelScope.launch {
            delay(CLEAN_DEBOUNCE_MS)
            cleaning.value = true
            try {
                translator.cleanPage(pageId)
            } finally {
                cleaning.value = false
            }
        }
    }

    // ---- selection and pages -------------------------------------------------------------------

    fun select(id: Long?) {
        selected.value = id
        remembered.value = null
    }

    /** The next (or previous) bubble in reading order, dismissed ones skipped; wraps nowhere. */
    fun step(delta: Int) {
        val list = bubbles.value.filter { !it.ignored }
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == selected.value }
        val next = if (i < 0) 0 else (i + delta).coerceIn(0, list.size - 1)
        selected.value = list[next].id
    }

    /** A page's original file, for the page strip's thumbnails. */
    fun pageFile(p: StudioPage): java.io.File = repo.files.file(p.file)

    fun goToPage(i: Int) {
        val n = pages.value.size
        if (n == 0) return
        flushAll()
        pageIndex.value = i.coerceIn(0, n - 1)
    }

    private enum class DraftKind { TEXT, STYLE, EFFECT }
    private data class PendingEdit(val kind: DraftKind, val id: Long)
    private val pendingOrder = linkedSetOf<PendingEdit>()

    private fun markPending(kind: DraftKind, id: Long) {
        val edit = PendingEdit(kind, id)
        pendingOrder.remove(edit)
        pendingOrder.add(edit)
    }

    private suspend fun flushPendingBeforeUndo(on: Long) {
        val ordered = pendingOrder.toList()
        for (edit in ordered) {
            when (edit.kind) {
                DraftKind.TEXT -> {
                    pendingOrder.remove(edit)
                    val job = saves.remove(edit.id)
                    job?.cancel()
                    if (job != null) save(edit.id, on = on)
                }
                DraftKind.STYLE -> if (edit.id in draftStyle.value) {
                    styleSaves.remove(edit.id)?.cancel()
                    saveStyle(edit.id)
                }
                DraftKind.EFFECT -> if (edit.id in draftSfx.value) {
                    sfxSaves.remove(edit.id)?.cancel()
                    saveSfx(edit.id)
                }
            }
            if (page.value?.id != on) return
        }
    }

    // ---- text ----------------------------------------------------------------------------------

    fun editSource(id: Long, text: String) {
        draftSource.update { it + (id to text) }
        scheduleSave(id)
    }

    fun editTranslation(id: Long, text: String) {
        draftTranslation.update { it + (id to text) }
        scheduleSave(id)
    }

    /**
     * Saves [id] after a pause in the typing, on the page the typing happened on: taken here, because by the time the
     * save runs the page on screen may be another one, and a page id read then is the wrong page's.
     */
    private fun scheduleSave(id: Long) {
        markPending(DraftKind.TEXT, id)
        val on = page.value?.id
        saves[id]?.cancel()
        saves[id] = viewModelScope.launch {
            delay(SAVE_DELAY_MS)
            saved { save(id, on = on) }
            pendingOrder.remove(PendingEdit(DraftKind.TEXT, id))
        }
    }

    /**
     * Writes a bubble's typed text; each pause in typing is one undo step. [on] is the page the text was typed on, and
     * not always the page on screen: a page turn flushes first and changes the page after, so the write could run with
     * the next page already up, look the bubble up there, find nothing and drop the text without a word.
     */
    private suspend fun save(id: Long, record: Boolean = true, on: Long? = page.value?.id) {
        val b = bubbleOn(id, on) ?: return
        val src = draftSource.value[id] ?: b.sourceText
        val tr = draftTranslation.value[id] ?: b.translatedText
        if (src == b.sourceText && tr == b.translatedText) return
        val after = b.copy(
            sourceText = src, translatedText = tr,
            sourceFromCrop = b.sourceFromCrop && src == b.sourceText,
            translationOwner = if (tr != b.translatedText) TranslationOwner.EDITED else b.translationOwner,
        )
        // The step is recorded before the row is written, not after it. Written first, there was a window in which the
        // page already showed the new text and the step for it did not exist yet: an undo arriving in that window found
        // the draft unchanged, recorded nothing, and took the previous step instead - on an added bubble, that undid the
        // addition and the bubble disappeared with its text. A step recorded first can only be one undo too early, and
        // its own undo writes the old text back whether or not the write it replaces ever landed.
        if (record) withContext(Dispatchers.Main.immediate) {
            record(b.pageId, Edit(undo = { putTexts(b) }, redo = { putTexts(after) }))
        }
        repo.updateBubble(after)
        if (b.replacesSfxArt != after.replacesSfxArt && page.value?.id == b.pageId) scheduleClean(b.pageId)
    }

    /**
     * Runs one save and keeps a failed write inside the coroutine that asked for it. An exception escaping here would
     * reach the thread's default handler, and on the phone that ends the process mid-edit: a full disk, a locked or
     * corrupt database and an I/O error all fail a write that way. The draft is left exactly where it is, so the next
     * edit writes again; nothing is retried behind the user's back, because a loop on a full disk only burns battery.
     */
    private suspend fun saved(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            saveFailure.value = true
        }
    }

    /** Read the committed row, never the renderer's potentially stale Room-flow snapshot. */
    private suspend fun bubbleOn(id: Long, on: Long?): Bubble? = repo.bubble(id)?.takeIf { on == null || it.pageId == on }

    /** Puts [b]'s texts back (undo / redo of a text edit), dropping any draft that would hide them. */
    private suspend fun putTexts(b: Bubble) {
        draftSource.update { it - b.id }
        draftTranslation.update { it - b.id }
        repo.bubble(b.id)?.let {
            repo.updateBubble(it.copy(sourceText = b.sourceText, translatedText = b.translatedText, translationOwner = b.translationOwner, sourceFromCrop = b.sourceFromCrop))
        }
    }

    /**
     * Saves every pending edit now (a page turn, leaving the screen). Runs on its own scope: when the screen is left,
     * [viewModelScope] is already cancelled.
     */
    private fun flushAll(keepHistory: Boolean = true) {
        val ids = saves.keys.toList()
        saves.values.forEach { it.cancel() }
        saves.clear()
        pendingOrder.clear()
        // Styles are taken now, with this page's id: by the time the flush runs, the page may have changed. They are
        // written after the text, onto the rows as saved, so neither overwrites the other.
        styleSaves.values.forEach { it.cancel() }
        styleSaves.clear()
        sfxSaves.values.forEach { it.cancel() }
        sfxSaves.clear()
        val styles = draftStyle.value
        val effects = draftSfx.value
        val pageId = page.value?.id
        draftStyle.value = emptyMap()
        draftSfx.value = emptyMap()
        draftPolygon.value = emptyMap()
        if (ids.isEmpty() && ((styles.isEmpty() && effects.isEmpty()) || pageId == null)) return
        flushScope.launch(flushDispatcher) {
            // The screen is already gone when this runs, so nobody is left to catch a failed write: it is caught here.
            saved { ids.forEach { save(it, record = keepHistory, on = pageId) } }
            if (pageId != null && (styles.isNotEmpty() || effects.isNotEmpty())) {
                var replaceChanged = false
                saved {
                    repo.bubbleList(pageId).forEach { b ->
                        val style = styles[b.id] ?: b.style
                        val sfx = effects[b.id] ?: b.sfx
                        if (style != b.style || sfx != b.sfx) {
                            val after = b.copy(style = style, sfx = sfx)
                            repo.updateBubble(after)
                            if (keepHistory) withContext(Dispatchers.Main.immediate) {
                                record(b.pageId, Edit(
                                    undo = { writeSavedLook(b) }, redo = { writeSavedLook(after) },
                                ))
                            }
                            if (replaces(b.sfx) != replaces(sfx)) replaceChanged = true
                        }
                    }
                }
                // The page left before its clean layer caught up with a Replace: it is cleaned the next time it opens.
                if (replaceChanged) {
                    saved { repo.getPage(pageId)?.let { p -> repo.updatePage(p.copy(stages = StageRules.afterCleanInputChange(p.stages))) } }
                }
            }
        }
    }

    private suspend fun writeSavedLook(snapshot: Bubble) {
        val latest = current(snapshot.id) ?: return
        repo.updateBubble(latest.copy(style = snapshot.style, sfx = snapshot.sfx))
        if (replaces(latest.sfx) != replaces(snapshot.sfx)) invalidateClean(snapshot.pageId)
    }

    // These reads are the base of database writes and undo snapshots, so the flow is only for display.
    private suspend fun current(id: Long): Bubble? = repo.bubble(id)

    // ---- bubble edits (each one undoable) ------------------------------------------------------

    /**
     * Writes [after] over the bubble, recording [before] for undo. [cleanInput]: the change affects the clean layer (a
     * shape, a dismissal), so the page loses Cleaned and is cleaned again.
     */
    private suspend fun change(before: Bubble, after: Bubble, cleanInput: Boolean) {
        repo.updateBubble(after)
        if (cleanInput) invalidateClean(after.pageId)
        record(after.pageId, Edit(
            undo = { current(before.id)?.let { repo.updateBubble(before) }; if (cleanInput) invalidateClean(before.pageId) },
            redo = { current(after.id)?.let { repo.updateBubble(after) }; if (cleanInput) invalidateClean(after.pageId) },
        ))
    }

    private suspend fun invalidateClean(pageId: Long) {
        val p = repo.getPage(pageId) ?: return
        val next = StageRules.afterCleanInputChange(p.stages)
        if (next != p.stages) repo.updatePage(p.copy(stages = next))
        if (page.value?.id == p.id) scheduleClean(p.id)
    }

    /** Dismisses or restores a bubble; it stays selected, so the same button brings it straight back. */
    fun setIgnored(id: Long, ignored: Boolean) = viewModelScope.launch {
        val b = current(id) ?: return@launch
        if (b.ignored != ignored) change(b, b.copy(ignored = ignored), cleanInput = true)
    }

    /**
     * Removes a bubble from the page: it is no longer drawn, cleaned or counted, and the next bubble is selected. Its
     * place is cleaned again from the original. Undo puts it back as it was (typing waiting to be saved included).
     */
    fun deleteBubble(id: Long) = viewModelScope.launch {
        saves.remove(id)?.cancel()
        save(id)
        // The Room flow can still hold the pre-save row; Undo must snapshot the committed edit.
        val b = repo.bubble(id) ?: return@launch
        val list = bubbles.value
        val at = list.indexOfFirst { it.id == id }
        val next = list.getOrNull(at + 1) ?: list.getOrNull(at - 1)
        repo.deleteBubble(b)
        draftTranslation.update { it - id }
        if (selected.value == id) selected.value = next?.id
        invalidateClean(b.pageId)
        record(b.pageId, Edit(
            undo = { repo.restoreBubble(b); if (page.value?.id == b.pageId) selected.value = b.id; invalidateClean(b.pageId) },
            redo = { repo.bubble(b.id)?.let { repo.deleteBubble(it) }; if (selected.value == b.id) selected.value = null; invalidateClean(b.pageId) },
        ))
    }

    // Unused: the screen reads draftStyle directly; kept as the one place a caller can ask for the style on screen.
    /** The style the editor shows for [b]: the one being changed, else the saved one. */
    fun styleOf(b: Bubble): BubbleStyle = draftStyle.value[b.id] ?: b.style

    /** Previews [style] on the Final layer at once; saved (one undo step) when the changes pause. */
    fun setStyle(id: Long, style: BubbleStyle) {
        markPending(DraftKind.STYLE, id)
        draftStyle.update { it + (id to style) }
        styleSaves[id]?.cancel()
        styleSaves[id] = viewModelScope.launch {
            delay(SAVE_DELAY_MS)
            styleSaves.remove(id)
            saved { saveStyle(id) }
        }
    }

    private suspend fun saveStyle(id: Long) {
        val style = draftStyle.value[id] ?: return
        val b = current(id)
        if (b != null && b.style != style) change(b, b.copy(style = style), cleanInput = false)
        // Dropped only if no newer change came in meanwhile.
        draftStyle.update { m -> if (m[id] == style) m - id else m }
        if (id !in draftStyle.value) pendingOrder.remove(PendingEdit(DraftKind.STYLE, id))
    }

    /** Saves every style still waiting (before undo, a page turn, a whole-page style). */
    private suspend fun saveStyles() {
        val ids = styleSaves.keys.toList()
        ids.forEach { styleSaves.remove(it)?.cancel() }
        draftStyle.value.keys.forEach { saveStyle(it) }
    }

    /** The edit the editor shows for sound effect [b]: the one being changed, else the saved one (or its default). */
    fun sfxOf(b: Bubble): SfxEdit = draftSfx.value[b.id] ?: SfxRenderer.editOf(b)

    /**
     * Previews [edit] at once and saves it (one undo step) when the changes pause. A change into or out of Replace
     * affects the clean layer (the original effect is erased or comes back), so the page is cleaned again.
     */
    fun setSfx(id: Long, edit: SfxEdit) {
        markPending(DraftKind.EFFECT, id)
        draftSfx.update { it + (id to edit) }
        sfxSaves[id]?.cancel()
        sfxSaves[id] = viewModelScope.launch {
            delay(SAVE_DELAY_MS)
            sfxSaves.remove(id)
            saved { saveSfx(id) }
        }
    }

    private suspend fun saveSfx(id: Long) {
        val edit = draftSfx.value[id] ?: return
        val b = current(id)
        if (b != null && b.sfx != edit) change(b, b.copy(sfx = edit), cleanInput = replaces(b.sfx) != replaces(edit))
        draftSfx.update { m -> if (m[id] == edit) m - id else m }
        if (id !in draftSfx.value) pendingOrder.remove(PendingEdit(DraftKind.EFFECT, id))
    }

    private fun replaces(e: SfxEdit?): Boolean = e?.mode == SfxEditMode.REPLACE

    /**
     * Remembers [b]'s effect for the whole manga: its source and replacement go into the manga's glossary, so the same
     * effect is translated the same way on every later page and chapter.
     */
    fun rememberEffect(b: Bubble) = viewModelScope.launch {
        val m = manga.value ?: return@launch
        // Capture the visible drafts before the Room read suspends. If an autosave clears one while it is suspended,
        // this tap must not fall back to a row read before that write landed.
        val sourceDraft = draftSource.value[b.id]
        val targetDraft = draftTranslation.value[b.id]
        val row = repo.bubble(b.id) ?: return@launch
        val source = (sourceDraft ?: row.sourceText).trim()
        val target = (targetDraft ?: row.translatedText).trim()
        if (source.isBlank() || target.isBlank()) return@launch
        glossary.upsert(GlossaryEntry(seriesKey = StudioTranslator.seriesKey(m.id), source = source, target = target))
        remembered.value = b.id
    }

    /** The effect just remembered (the panel says so until another bubble is picked). */
    val remembered = MutableStateFlow<Long?>(null)

    /** A shape being dragged (null: the drag ended or was abandoned), shown on the Final layer before it is saved. */
    fun previewPolygon(id: Long, polygon: List<Pt>?) {
        draftPolygon.update { if (polygon == null) it - id else it + (id to polygon) }
    }

    /** Bulk edits use one write path and preserve the other fields on each freshly read row. */
    fun setStyleForAll(
        includeEffects: Boolean = false, fillOnly: Boolean = false, mergeKey: Any? = STYLE_FOR_ALL,
        update: (BubbleStyle) -> BubbleStyle,
    ) = viewModelScope.launch {
        saveStyles()
        val pageId = page.value?.id ?: bubbles.value.firstOrNull()?.pageId ?: return@launch
        val before = repo.bubbleList(pageId).filter { !it.ignored }
        val pairs = before.mapNotNull { row ->
            val visibleText = draftTranslation.value[row.id] ?: row.translatedText
            val after = when {
                SfxRenderer.handles(row) -> {
                    val effect = row.sfx ?: return@mapNotNull null
                    if (!includeEffects || !row.copy(translatedText = visibleText).replacesSfxArt) return@mapNotNull null
                    row.copy(sfx = effect.copy(style = update(effect.style).copy(
                        fontId = effect.style.fontId, sizePx = effect.style.sizePx,
                    )))
                }
                fillOnly && !StudioRenderer.hasLettering(row, visibleText) -> return@mapNotNull null
                else -> row.copy(style = update(row.style))
            }
            if (after == row) null else row to after
        }
        if (pairs.isEmpty()) return@launch
        suspend fun applyStyles(rows: List<Bubble>) {
            rows.forEach { row ->
                val latest = current(row.id) ?: return@forEach
                val effect = latest.sfx
                repo.updateBubble(if (SfxRenderer.handles(row) && effect != null && row.sfx != null) {
                    latest.copy(sfx = effect.copy(style = row.sfx!!.style))
                } else latest.copy(style = row.style))
            }
        }
        val beforeRows = pairs.map { it.first }
        val afterRows = pairs.map { it.second }
        applyStyles(afterRows)
        record(pageId, Edit(undo = { applyStyles(beforeRows) }, redo = { applyStyles(afterRows) }, mergeKey = mergeKey))
    }

    fun setPolygon(id: Long, polygon: List<Pt>) = viewModelScope.launch {
        val b = current(id)
        if (b != null && polygon.size >= 3) {
            val edited = b.copy(polygon = polygon, region = b.region?.copy(preserveStudioPolygon = true))
            if (b != edited) change(b, edited, cleanInput = true)
        }
        draftPolygon.update { it - id }
    }

    fun addStroke(stroke: BrushStroke) = viewModelScope.launch {
        val on = page.value ?: return@launch
        val pending = PendingBrushStroke(on.id, stroke)
        brushInk.update { it.copy(pending = it.pending + pending) }
        try {
            brushLock.withLock {
                if (page.value?.id != on.id) return@withLock
                val before = strokes.value
                val after = before + stroke
                if (putStrokes(on, after, pending) && page.value?.id == on.id) {
                    record(on.id, Edit(
                        undo = { brushLock.withLock { checkBrushWrite(on, before) } },
                        redo = { brushLock.withLock { checkBrushWrite(on, after) } },
                        brushChange = true,
                    ))
                }
            }
        } finally {
            brushInk.update { it.copy(pending = it.pending.filterNot { stroke -> stroke === pending }) }
        }
    }

    /** The brush button acts on the saved stroke list, never on a later text or style undo step. */
    fun undoLastStroke() = viewModelScope.launch {
        val on = page.value ?: return@launch
        brushLock.withLock {
            if (page.value?.id != on.id) return@withLock
            val before = strokes.value
            if (before.isEmpty()) return@withLock
            val after = before.dropLast(1)
            if (!putStrokes(on, after) || page.value?.id != on.id) return@withLock
            // Brush steps store full lists. Old snapshots could bring this stroke back or undo a different one.
            historyFor(on.id).undo.removeAll { it.brushChange }
            record(on.id, Edit(
                undo = { brushLock.withLock { checkBrushWrite(on, before) } },
                redo = { brushLock.withLock { checkBrushWrite(on, after) } },
                brushChange = true,
            ))
        }
    }

    private class BrushWriteRefused : RuntimeException()

    private suspend fun checkBrushWrite(on: StudioPage, list: List<BrushStroke>) {
        if (!putStrokes(on, list)) throw BrushWriteRefused()
    }

    private suspend fun putStrokes(on: StudioPage, list: List<BrushStroke>, pending: PendingBrushStroke? = null): Boolean {
        if (page.value?.id != on.id) return false
        val written = withContext(Dispatchers.IO) {
            StrokeStore.write(repo.files.file(StudioFiles.layer(on.file, StudioFiles.STROKES)), list)
        }
        if (page.value?.id == on.id) {
            brushWriteFailed.value = !written
            if (written) {
                // Canvas observes one state, so no frame can draw the pending and saved copies together.
                brushInk.update { it.copy(saved = list, pending = it.pending.filterNot { stroke -> stroke === pending }) }
                strokes.value = list
            }
        }
        if (written) {
            val saved = repo.getPage(on.id)
            if (saved != null) {
                val next = StageRules.afterCleanInputChange(saved.stages)
                if (next != saved.stages) repo.updatePage(saved.copy(stages = next))
                if (page.value?.id == on.id) scheduleClean(on.id)
            }
        }
        return written
    }

    // ---- undo / redo ---------------------------------------------------------------------------

    private fun record(pageId: Long, e: Edit) {
        val (undoStack, redoStack) = historyFor(pageId).let { it.undo to it.redo }
        val last = undoStack.lastOrNull()
        if (e.mergeKey != null && last?.mergeKey == e.mergeKey) {
            // The same change again: the step keeps the state it started from and takes the newest one to redo.
            undoStack.removeLast()
            undoStack.addLast(Edit(last.undo, e.redo, e.mergeKey))
        } else {
            undoStack.addLast(e)
            while (undoStack.size > UNDO_LIMIT) undoStack.removeFirst()
        }
        redoStack.clear()
        flags()
    }

    private fun flags(pageId: Long? = page.value?.id) {
        val active = pageId?.let(history::get)
        canUndo.value = active?.undo?.isNotEmpty() == true
        canRedo.value = active?.redo?.isNotEmpty() == true
    }

    fun undo() = viewModelScope.launch {
        val on = page.value?.id ?: return@launch
        // Pending edits enter history in gesture order, not grouped by their kind.
        flushPendingBeforeUndo(on)
        if (page.value?.id != on) return@launch
        val active = historyFor(on)
        val e = active.undo.removeLastOrNull() ?: return@launch
        try {
            e.undo()
        } catch (_: BrushWriteRefused) {
            active.undo.addLast(e)
            flags()
            return@launch
        }
        active.redo.addLast(e)
        flags()
    }

    fun redo() = viewModelScope.launch {
        val on = page.value?.id ?: return@launch
        val active = historyFor(on)
        val e = active.redo.removeLastOrNull() ?: return@launch
        try {
            e.redo()
        } catch (_: BrushWriteRefused) {
            active.redo.addLast(e)
            flags()
            return@launch
        }
        active.undo.addLast(e)
        flags()
    }

    // ---- engine actions ------------------------------------------------------------------------

    /** Translates the bubble again from its source text as it is now (an edit waiting to be saved is saved first). */
    fun retranslate(id: Long) = viewModelScope.launch {
        val pageId = page.value?.id ?: return@launch
        saves.remove(id)?.cancel()
        save(id)
        if (current(id) == null) return@launch
        val requestSource = draftSource.value[id]
        val requestTarget = draftTranslation.value[id]
        fun unchanged() = draftSource.value[id] == requestSource && draftTranslation.value[id] == requestTarget
        busy.value = ReviewBusy.Retranslating(id)
        try {
            var applied: Pair<Bubble, Bubble>? = null
            val result = translator.retranslateBubble(id, pageId, stillWanted = ::unchanged) { before, after -> applied = before to after }
            failure.value = result
            val (before, after) = applied ?: return@launch
            if (!unchanged()) return@launch
            // A later draft always wins, even if it was typed just after the database committed the response.
            draftTranslation.update { if (it[id] == requestTarget) it - id else it }
            if (after.translatedText != before.translatedText) {
                record(before.pageId, Edit(undo = { putTexts(before) }, redo = { putTexts(after) }))
            }
        } finally {
            busy.value = null
        }
    }

    /**
     * A bubble (or, with [sfx], a sound effect) for the text inside [box] (page pixels), read and translated, then
     * selected. Undo deletes it.
     */
    fun addBubble(box: Box, sfx: Boolean = false) = viewModelScope.launch {
        val p = page.value ?: return@launch
        val rect = addBubbleRect(box, p.width, p.height) ?: return@launch
        busy.value = ReviewBusy.Adding
        try {
            val (id, f) = translator.addBubble(p.id, rect, if (sfx) RegionKind.SFX else RegionKind.ENCLOSED)
            failure.value = f
            if (id != null) {
                if (page.value?.id == p.id) selected.value = id
                invalidateClean(p.id)
                val added = repo.bubble(id) ?: return@launch
                record(p.id, Edit(
                    undo = { repo.bubble(added.id)?.let { repo.deleteBubble(it) }; if (selected.value == added.id) selected.value = null; invalidateClean(p.id) },
                    redo = { repo.restoreBubble(added); if (page.value?.id == p.id) selected.value = added.id; invalidateClean(p.id) },
                ))
            }
        } finally {
            busy.value = null
        }
    }

    /** Marks the page reviewed and moves to the next one (the last page stays). */
    fun markReviewedAndNext() = viewModelScope.launch {
        flushAll()
        val p = page.value?.id?.let { repo.getPage(it) } ?: return@launch
        if (!p.reviewed) repo.updatePage(p.copy(stages = p.stages + StudioStage.REVIEWED))
        if (pageIndex.value < pages.value.size - 1) goToPage(pageIndex.value + 1)
    }

    /** Dismisses whichever notice is up: a failed translation, a save that did not happen, or both. */
    fun clearFailure() {
        failure.value = null
        saveFailure.value = false
    }

    override fun onCleared() {
        flushAll(keepHistory = false)
        val all = listOfNotNull(tiles.value, cleanTiles.value, finalTiles.value)
        flushScope.launch { delay(RECYCLE_DELAY_MS); all.forEach { it.close() } }
        // The pending saves and the recycle above are the last work this view model will ever ask for, so once they
        // have run the scope is closed. Without that the scope stayed open for the life of the process, and a save
        // that finished after the screen was gone resumed into a screen that no longer existed.
        flushScope.launch {
            val self = coroutineContext[Job]
            flushJob.children.toList().forEach { if (it !== self) it.join() }
            flushJob.cancel()
        }
    }

    /** Whether everything this view model asked for after the screen was left has finished and the scope is closed. */
    internal val flushFinished: Boolean get() = flushJob.isCompleted

    companion object {
        const val SAVE_DELAY_MS = 400L
        const val RECYCLE_DELAY_MS = 300L
        const val RENDER_DEBOUNCE_MS = 150L
        /** A pause after a reshape or a stroke before the clean layer is rebuilt (more edits may follow). */
        const val CLEAN_DEBOUNCE_MS = 800L
        const val UNDO_LIMIT = 100
        /** Ties the "every bubble" style changes made in a row into one undo step (see [Edit.mergeKey]). */
        internal val STYLE_FOR_ALL = Any()
        /** A box smaller than this (page pixels) is a slip of the finger, not a bubble. */
        const val MIN_BOX = 12
    }
}

/** A box has to meet the minimum after clipping to actual page pixels. */
internal fun addBubbleRect(box: Box, width: Int, height: Int): IntRect? =
    IntRect(box.left.roundToInt(), box.top.roundToInt(), box.right.roundToInt(), box.bottom.roundToInt())
        .clamp(width, height)
        .takeIf { it.width >= ReviewViewModel.MIN_BOX && it.height >= ReviewViewModel.MIN_BOX }
