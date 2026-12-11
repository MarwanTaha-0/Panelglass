package com.smnexstudio.panelglass.feature.studio

import com.smnexstudio.panelglass.core.ui.languagePair
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
// Unused today (the counts come from numberedPlural). Kept rather than deleted.
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.db.MangaSummary
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.AppLocale
import com.smnexstudio.panelglass.core.ui.IconTile
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.SkeletonTile
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.R as UiR
import java.text.Collator
import java.util.Locale
import com.smnexstudio.panelglass.core.ui.SearchField
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.core.ui.uiName
import com.smnexstudio.panelglass.core.ui.widthClass
import com.smnexstudio.panelglass.feature.studio.cover.CoverSource
import com.smnexstudio.panelglass.feature.studio.cover.Covers
import com.smnexstudio.panelglass.feature.studio.importer.ImportSource
import com.smnexstudio.panelglass.feature.studio.source.MihonTile
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchRunner
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** How the library is ordered. */
enum class MangaSort { NEWEST, TITLE }

/** A chapter with pages still to review, and the first of them (0-based) to open the editor at. */
data class ContinueItem(val manga: Manga, val chapter: Chapter, val page: Int, val pages: Int, val reviewed: Int, val thumb: File)

/** A manga in the library grid: its summary and its cover (the custom one, else the first page; null when neither). */
data class MangaTile(
    val summary: MangaSummary,
    val cover: File?,
    /** Whether [cover] is the series' own cover rather than its first page. Written here; read by nothing yet. */
    val custom: Boolean,
    /** How far the batch running on this series has got, 0-1; null when no batch is running on it. */
    val progress: Float? = null,
)

@HiltViewModel
class StudioHomeViewModel @Inject constructor(
    private val repo: StudioRepository,
    private val covers: Covers,
    private val batch: StudioBatchRunner,
    settingsRepo: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val query = MutableStateFlow("")
    val sort = MutableStateFlow(MangaSort.NEWEST)

    /**
     * The language the app is drawn in, which is the one a title is sorted by. Read from the app's own locale rather
     * than the phone's: on Android 13+ a per-app language does not move `Locale.getDefault()`, so an Arabic app on an
     * English phone sorted its Arabic titles by the English alphabet.
     */
    private fun appLocale(): Locale = Locale.forLanguageTag(AppLocale.current(context))

    /**
     * The series a batch is on right now and how far through that batch it is, or null when nothing is running.
     *
     * Read from the batch's own queue rather than counted here: the card, the notification and the batch must never
     * disagree about how far it has got, and the queue is the one place that knows. The queue names chapters, so the
     * series is found through the chapter it is on.
     */
    private val running: Flow<Pair<Long, Float>?> = batch.queue.map { q: BatchQueue? ->
        val going = q?.takeIf { it.active } ?: return@map null
        val chapterId = going.items.getOrNull(going.current)?.chapterId ?: return@map null
        val mangaId = repo.getChapter(chapterId)?.mangaId ?: return@map null
        mangaId to going.percent() / 100f
    }.flowOn(Dispatchers.IO)

    /** Null while loading; the whole library is [all], what the search and order leave is [mangas]. */
    private val all: StateFlow<List<MangaTile>?> = combine(repo.mangas, covers.version, running) { list, _, on ->
        list.map { m ->
            val custom = covers.custom(m.manga.id)
            val mine = on?.takeIf { it.first == m.manga.id }?.second
            MangaTile(m, custom ?: m.coverFile?.let(repo.files::file), custom != null, mine)
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val total: StateFlow<Int?> = all.map { it?.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val mangas: StateFlow<List<MangaTile>?> = combine(all, query, sort) { list, q, s ->
        list?.let { sorted(filtered(it, q), s, appLocale()) }
        // Off the main thread: the sort itself is work on every title in the library, and reading the app's locale on
        // Android 12 is a preferences read.
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * "Continue reviewing" on wide screens: up to three chapters with something translated and a page not reviewed
     * yet, newest manga first, each with the first such page.
     *
     * Which chapters qualify comes from one pass over the pages ([StudioRepository.chapterProgress]). This used to walk
     * every chapter of every series and load its pages to find out - thousands of queries on a library where nothing is
     * half done, repeated after every page a batch saved. Only the chapters it actually shows are read for their pages.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val continueItems: StateFlow<List<ContinueItem>> = repo.mangas.mapLatest { list ->
        val order = list.sortedByDescending { it.manga.createdAt }
        val rank = HashMap<Long, Int>(order.size)
        order.forEachIndexed { i, m -> rank[m.manga.id] = i }
        val candidates = repo.chapterProgress()
            .filter { it.translatedCount > 0 && it.reviewedCount < it.pageCount }
            .sortedWith(compareBy({ rank[it.mangaId] ?: Int.MAX_VALUE }, { it.chapterSort }, { it.chapterId }))
        val out = ArrayList<ContinueItem>(3)
        for (progress in candidates) {
            if (out.size == 3) break
            val at = rank[progress.mangaId] ?: continue
            val chapter = repo.getChapter(progress.chapterId) ?: continue
            val pages = repo.pageList(chapter.id)
            val next = pages.indexOfFirst { !it.reviewed }
            if (next < 0) continue
            out += ContinueItem(order[at].manga, chapter, next, pages.size, pages.count { it.reviewed }, repo.files.file(pages[next].file))
        }
        out
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<Settings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    init {
        // Pages a killed import left behind; nothing can be importing before the Studio tab is first opened.
        viewModelScope.launch { repo.sweepOrphanFiles() }
        // A chapter a killed batch saved but did not get to delete: the save folder holds it, so the working copy goes
        // here, where nothing can be running yet. Chapters the record does not call done are left where they are.
        // The trash's own limits go with it, in the same pass and after it, so whatever the sweep above put there is
        // counted too. They used to be applied only from Settings › Storage and from the trash screen, so a phone that
        // opened neither kept every entry past both limits - fifteen days and the cap - and nothing said so.
        viewModelScope.launch {
            batch.sweepWorkingCopies()
            repo.sweepTrash()
        }
    }

    /** Creates the manga, saves the [cover] picked for it (when any), then opens it. */
    fun create(manga: Manga, cover: Uri?, then: (Long) -> Unit) = viewModelScope.launch {
        val id = repo.createManga(manga)
        cover?.let { covers.save(id, CoverSource.Picked(it), 0f, 0f) }
        then(id)
    }

    companion object {
        /** Title or alternative title containing [q], case-insensitive; everything for a blank query. */
        fun filtered(list: List<MangaTile>, q: String): List<MangaTile> {
            val t = q.trim()
            if (t.isEmpty()) return list
            return list.filter { it.summary.manga.title.contains(t, true) || it.summary.manga.altTitle.contains(t, true) }
        }

        /**
         * Titles in the reader's own alphabet: the phone's collation for the language it is in, at primary strength so
         * case and diacritics do not decide where a title lands. Code-point order put an Arabic title carrying a vowel
         * mark (مُحمد) far from the same name without one, and a hamza form (أحمد) past the end of the alphabet, so a
         * library of Arabic names came out in an order that looked random. Ties go to the plain text and then to the id,
         * so the same library opens in the same order every time.
         */
        fun sorted(list: List<MangaTile>, s: MangaSort, locale: Locale = Locale.getDefault()): List<MangaTile> = when (s) {
            MangaSort.NEWEST -> list.sortedByDescending { it.summary.manga.createdAt }
            MangaSort.TITLE -> list.sortedWith(titleOrder(locale))
        }

        /** The order [titleOrder] built last, and the language it was built for. */
        private var orderFor: Locale? = null
        private var order: Comparator<MangaTile>? = null

        /**
         * [sorted]'s title order: one collator per sort rather than one per comparison, and one per language rather
         * than one per keystroke. [Collator.getInstance] reads ICU's rules for the locale, and the list is re-sorted on
         * every character typed into the search field - on a mid-range phone that is the sort costing more than the
         * sort. Kept per language, so a change of app language is still read.
         */
        @Synchronized
        private fun titleOrder(locale: Locale): Comparator<MangaTile> {
            order?.let { if (orderFor == locale) return it }
            val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
            val byTitle = Comparator<MangaTile> { a, b -> collator.compare(a.summary.manga.title, b.summary.manga.title) }
            val built = byTitle
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.summary.manga.title }
                .thenBy { it.summary.manga.id }
            orderFor = locale
            order = built
            return built
        }
    }
}

@Composable
internal fun sourceName(s: ImportSource): String = stringResource(
    when (s) {
        ImportSource.IMAGES -> UiR.string.studio_source_images
        ImportSource.PDF -> UiR.string.studio_source_pdf
        ImportSource.ARCHIVE -> UiR.string.studio_source_archive
    },
)

@Composable
internal fun sourceNote(s: ImportSource): String = stringResource(
    when (s) {
        ImportSource.IMAGES -> UiR.string.studio_source_images_note
        ImportSource.PDF -> UiR.string.studio_source_pdf_note
        ImportSource.ARCHIVE -> UiR.string.studio_source_archive_note
    },
)

/** Picks what to import from. */
@Composable
internal fun ImportSourceSheet(onPick: (ImportSource) -> Unit, onDismiss: () -> Unit) {
    val names = ImportSource.entries.associateWith { sourceName(it) }
    val notes = ImportSource.entries.associateWith { sourceNote(it) }
    ChoiceSheet<ImportSource?>(
        stringResource(UiR.string.studio_import_from), ImportSource.entries, null,
        render = { it?.let(names::getValue).orEmpty() }, subtitle = { it?.let(notes::getValue) },
        onPick = { it?.let(onPick) }, onDismiss = onDismiss,
    )
}

@Composable
fun StudioHomeScreen(
    onOpenManga: (Long) -> Unit,
    onImport: (ImportSource) -> Unit,
    onOpenFonts: () -> Unit,
    /** The Mihon folder: the series it holds, read-only. */
    onOpenMihon: () -> Unit = {},
    /** The review editor at a chapter's page (0-based), from "Continue reviewing". */
    onReview: (chapterId: Long, page: Int) -> Unit = { _, _ -> },
    vm: StudioHomeViewModel = hiltViewModel(),
) {
    val wide = widthClass().wide
    // The strip is drawn only on a wide screen, so its scan runs only there: on a phone nothing reads it, and it would
    // still walk every series and every chapter's pages each time the library changed.
    val continueItems by remember(wide) {
        if (wide) vm.continueItems else flowOf(emptyList<ContinueItem>())
    }.collectAsStateWithLifecycle(emptyList())
    val mangas by vm.mangas.collectAsStateWithLifecycle()
    val total by vm.total.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(UiR.string.nav_studio), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 22.sp, color = Tokens.Ink)
                Text(stringResource(UiR.string.studio_subtitle), fontFamily = headingFont(), fontSize = 13.sp, color = Tokens.MutedText)
            }
            // A wide screen has room for the search in the title row.
            if (wide && (total ?: 0) > 0) {
                SearchField(query, { vm.query.value = it }, stringResource(UiR.string.studio_search_hint), onGo = {}, modifier = Modifier.width(380.dp))
                IconButton(onClick = { sorting = true }) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(UiR.string.studio_sort), tint = Tokens.Ink)
                }
            }
            IconButton(onClick = onOpenFonts) {
                Icon(Icons.Filled.TextFields, contentDescription = stringResource(UiR.string.studio_my_fonts), tint = Tokens.Ink)
            }
            PrimaryPill(stringResource(UiR.string.studio_import).uppercase(), letterSpaced = true, onClick = { choosing = true })
        }
        // Search and order as soon as the library has a manga.
        if (!wide && (total ?: 0) > 0) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchField(query, { vm.query.value = it }, stringResource(UiR.string.studio_search_hint), onGo = {}, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = { sorting = true }) {
                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(UiR.string.studio_sort), tint = Tokens.Ink)
            }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(if (wide) 150.dp else 100.dp), modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (wide && query.isBlank() && continueItems.isNotEmpty()) item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                ContinueStrip(continueItems, onReview)
            }
            if (query.isBlank()) item(key = "new") { NewMangaTile { creating = true } }
            if (query.isBlank()) item(key = "mihon") { MihonTile(onOpenMihon) }
            val list = mangas
            if (list != null && list.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (query.isBlank()) stringResource(UiR.string.studio_empty) else numberedString(UiR.string.studio_no_match, query.trim()),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            // A null list is the library still being read: the tiles' own shapes say so, and leave when it arrives.
            if (list == null) items(6, key = { "skeleton$it" }) { SkeletonTile() }
            items(list.orEmpty(), key = { it.summary.manga.id }) { m -> MangaCard(m) { onOpenManga(m.summary.manga.id) } }
        }
    }

    if (choosing) ImportSourceSheet(onPick = onImport, onDismiss = { choosing = false })
    if (sorting) {
        val names = mapOf(MangaSort.NEWEST to stringResource(UiR.string.studio_sort_newest), MangaSort.TITLE to stringResource(UiR.string.studio_sort_title))
        ChoiceSheet(stringResource(UiR.string.studio_sort), MangaSort.entries, sort, { names.getValue(it) }, onPick = { vm.sort.value = it }, onDismiss = { sorting = false })
    }
    if (creating) MangaSheet(
        initial = Manga(title = "", srcLang = settings.defaultSourceLang, tgtLang = settings.defaultTargetLang),
        title = stringResource(UiR.string.studio_new_manga),
        withCover = true,
        onDismiss = { creating = false },
        onSave = { m, cover -> creating = false; vm.create(m, cover, onOpenManga) },
    )
}

/**
 * The first tile of the grid: a dashed frame with a plus, exactly as tall as a manga card. The card's cover and text
 * block are laid out invisibly underneath, so the two match at any font size.
 */
@Composable
private fun NewMangaTile(onClick: () -> Unit) {
    val stroke = Tokens.YellowDeep
    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Tokens.YellowTint.copy(alpha = 0.5f)).clickable(onClick = onClick)) {
        Column(Modifier.alpha(0f)) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            CardText(" ", " ")
        }
        Canvas(Modifier.matchParentSize()) {
            val r = 10.dp.toPx()
            drawRoundRect(
                stroke, cornerRadius = CornerRadius(r, r),
                style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))),
            )
        }
        Column(Modifier.matchParentSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(Tokens.Yellow), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = Tokens.Ink)
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(UiR.string.studio_new_manga), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 12.5.sp, color = Tokens.Ink, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun MangaCard(t: MangaTile, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val m = t.summary
    val running = t.progress
    // A series with a batch running on it is drawn faded with a ring over the cover, and it stays tappable: opening it
    // to watch the chapters is what he asked for, so the veil says it is busy and the card must never be disabled.
    Column(modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Tokens.Border).border(1.dp, Tokens.Border, RoundedCornerShape(10.dp))) {
            if (t.cover != null) PageThumb(t.cover, Modifier.matchParentSize(), targetDp = 160)
            else Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { IconTile(m.manga.title, size = 40, radius = 10) }
            if (running != null) {
                Box(Modifier.matchParentSize().background(Tokens.Bg.copy(alpha = 0.62f)))
                BatchRing(running, Modifier.align(Alignment.Center))
            }
            // No cover-source badge on the list card: he approved a card of cover, name and chapter count, and a label
            // saying which picture the cover is does not belong on the screen whose job is to be recognised and opened.
        }
        // The card says what the series is - its name and how many chapters it holds - and nothing else. The review
        // count and the progress bar that used to sit here were the Studio's own bookkeeping on a card whose job is to
        // be recognised and opened; the numbers live one tap in, on the series screen.
        CardText(
            m.manga.title,
            numberedPlural(UiR.plurals.studio_chapters, m.chapterCount, m.chapterCount),
            faded = running != null,
        )
    }
}

/**
 * The batch's progress over a running series' cover: a disc the number sits on, a track behind it, and the filled part
 * in the app's own yellow. The number is the batch's real page progress, the same one the notification shows, so the
 * card cannot claim something the batch is not doing.
 */
@Composable
private fun BatchRing(progress: Float, modifier: Modifier = Modifier) {
    val filled = progress.coerceIn(0f, 1f)
    // The colours are read here, outside the drawing lambda: the tokens are composable values and a DrawScope is not.
    val disc = Tokens.Card
    val track = Tokens.Border
    val arc = Tokens.Yellow
    Box(modifier.size(56.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val stroke = 5.dp.toPx()
            val d = size.minDimension - stroke
            val corner = Offset((size.width - d) / 2f, (size.height - d) / 2f)
            drawCircle(disc, radius = d / 2f)
            drawArc(
                track, 0f, 360f, false,
                topLeft = corner, size = Size(d, d),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (filled > 0f) {
                drawArc(
                    arc, -90f, 360f * filled, false,
                    topLeft = corner, size = Size(d, d),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            numberedString(UiR.string.studio_batch_percent, (filled * 100).roundToInt()),
            fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 12.sp, color = Tokens.Ink,
        )
    }
}

/**
 * The text under a cover, always the same height so every tile in a row lines up: the title on two lines (a short one
 * keeps its second line empty) and the chapter count under it. The reviewed count and the progress bar that used to
 * sit here are one tap in, on the series screen (see [MangaCard]).
 */
@Composable
private fun CardText(title: String, chapters: String, faded: Boolean = false) {
    val ink = if (faded) Tokens.InkFaint else Tokens.Ink
    val soft = if (faded) Tokens.InkFaint else Tokens.InkSoft
    Spacer(Modifier.height(6.dp))
    Text(title, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp, lineHeight = 16.sp, color = ink, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(chapters, fontFamily = Jakarta, fontSize = 11.sp, lineHeight = 14.sp, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Tablets and laptops: the chapters waiting for review, each opening the editor at its next page. */
@Composable
private fun ContinueStrip(items: List<ContinueItem>, onReview: (Long, Int) -> Unit) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(
            stringResource(UiR.string.studio_continue_reviewing).uppercase(), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 11.sp,
            letterSpacing = 1.2.sp, color = Tokens.MutedText, modifier = Modifier.padding(bottom = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items.forEach { c ->
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Tokens.Card).border(1.dp, Tokens.Border, RoundedCornerShape(16.dp))
                        .clickable { onReview(c.chapter.id, c.page) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(width = 46.dp, height = 66.dp).clip(RoundedCornerShape(8.dp)).background(Tokens.Border)) {
                        PageThumb(c.thumb, Modifier.matchParentSize(), targetDp = 66)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.manga.title, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            chapterName(c.chapter) + " · " + numberedString(UiR.string.studio_continue_page, c.page + 1, c.pages),
                            fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (c.pages > 0) ProgressBar(c.reviewed.toFloat() / c.pages, Modifier.padding(top = 6.dp))
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Tokens.InkFaint)
                }
            }
            // Keep each card a third wide even when fewer than three chapters wait.
            repeat(3 - items.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** "Japanese → English" (the arrow follows the layout direction). */
@Composable
internal fun langPair(m: Manga): String = langPair(m.srcLang, m.tgtLang)

/** The same pair from two languages, for a screen that has no series in hand. */
@Composable
internal fun langPair(src: Lang, tgt: Lang): String = languagePair(src.uiName(), tgt.uiName())
