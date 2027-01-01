package com.smnexstudio.panelglass.feature.studio.export

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.FormatClear
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.ui.westernFileSize
import com.smnexstudio.panelglass.core.data.db.ChapterSummary
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.ui.CheckDisc
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.feature.studio.Badge
import com.smnexstudio.panelglass.feature.studio.PageThumb
import com.smnexstudio.panelglass.feature.studio.ProgressBar
import com.smnexstudio.panelglass.feature.studio.StorageSpace
import com.smnexstudio.panelglass.feature.studio.StudioTopBar
import com.smnexstudio.panelglass.feature.studio.chapterName
import com.smnexstudio.panelglass.feature.studio.noSpaceText
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * A chapter in the export list, with what decides whether it starts ticked and how big it is.
 *
 * [held] is a chapter a batch that is still going is working through: it stays in the list so the reader can see it,
 * and it cannot be ticked, because the export and the batch would write the same chapter at the same time.
 */
data class ExportChapter(
    val summary: ChapterSummary, val translated: Int, val pngBytes: Long, val jpegBytes: Long, val held: Boolean = false,
) {
    val id: Long get() = summary.chapter.id
    fun bytes(q: PageQuality) = if (q == PageQuality.JPEG) jpegBytes else pngBytes
}

/** The pop-ups over the chapter list, in order: what the pages show, the format, then the folder. */
enum class ExportStep { CHOOSE, CONTENT, FORMAT, CONFIRM }

/** Where this manga exports: the default folder (Settings › Studio), Downloads for it alone, or a folder picked for it. */
enum class ExportDestination { DEFAULT, DOWNLOADS, FOLDER }

/**
 * The export flow (route `studio/export/{id}?chapter=`): tick the chapters, pick the format and page quality in a
 * pop-up, confirm the folder in another, then follow the export and see what it wrote. The export itself runs in the
 * app-scoped [StudioExporter], so leaving the screen does not stop it; coming back while it runs shows its progress.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExportViewModel @Inject constructor(
    private val repo: StudioRepository,
    private val exporter: StudioExporter,
    handle: SavedStateHandle,
) : ViewModel() {
    val mangaId: Long = handle.get<String>("id")?.toLongOrNull() ?: 0L
    private val preselect: Long? = handle.get<String>("chapter")?.toLongOrNull()

    val manga: StateFlow<Manga?> = repo.manga(mangaId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val chapters: StateFlow<List<ExportChapter>?> = repo.chapters(mangaId).mapLatest { list ->
        // Read here rather than once at the start: the list is rebuilt whenever the library changes, which is also when
        // a batch that began or finished is worth asking about again.
        val held = exporter.heldChapters()
        list.map { s ->
            val pages = repo.pageList(s.chapter.id)
            ExportChapter(
                s, pages.count { StudioStage.TRANSLATED in it.stages },
                exporter.estimate(pages, PageQuality.PNG), exporter.estimate(pages, PageQuality.JPEG),
                held = s.chapter.id in held,
            )
        }.also { if (selected.value == null) selected.value = defaultSelection(it) }
    // Every page list and every size estimate below is read on IO: the list is rebuilt on each change to the library,
    // and the reads are Room queries and byte estimates the frame drawing the list would otherwise wait for.
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Ticked chapters; null until the list has loaded. */
    val selected = MutableStateFlow<Set<Long>?>(null)
    val step = MutableStateFlow(ExportStep.CHOOSE)
    val content = MutableStateFlow(ExportContent.TRANSLATED)
    val format = MutableStateFlow(ExportFormat.CBZ)
    val quality = MutableStateFlow(PageQuality.PNG)
    /** The destination's name; [destination] says how it was chosen. */
    val folder = MutableStateFlow("")
    val destination = MutableStateFlow(ExportDestination.DEFAULT)
    /** A folder picked for this manga (not the default, not Downloads). */
    val custom: StateFlow<Boolean> = destination.map { it == ExportDestination.FOLDER }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** The default folder's name (Settings › Studio), offered as the alternative to this manga's own. */
    val defaultFolder = MutableStateFlow("")
    /** Downloads is the default too: no separate choice for it is offered. */
    val defaultIsDownloads = MutableStateFlow(true)
    /** `Download/Panelglass`, as the destination sheet names it. */
    val downloadsFolder: String get() = labelOf(null)
    val plan = MutableStateFlow<ExportPlan?>(null)
    /** The folder could not be read, so there is no plan to show: the answer is another folder, not a longer wait. */
    val planFailed = MutableStateFlow(false)
    /** The picked folder could not be kept. */
    val refused = MutableStateFlow(false)
    /** No app could open the folder. */
    val noFolderApp = MutableStateFlow(false)
    /** No app could pick a folder: the tap has to say so, or it reads as a control that does nothing. */
    val noPicker = MutableStateFlow(false)
    private var uri: String? = null

    /** The export of this manga, running or finished and not yet dismissed. */
    val run: StateFlow<ExportRun?> = exporter.run.map { it?.takeIf { r -> r.mangaId == mangaId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        // A finished export of an earlier visit is not shown again: this visit starts fresh.
        if (exporter.run.value?.active != true) exporter.dismiss()
        viewModelScope.launch {
            content.value = exporter.content()
            format.value = exporter.format()
            quality.value = exporter.quality()
            // Reading the folder can fail - its grant taken back, its card pulled - and a failure here is a folder this
            // export cannot use, not a reason for the app to stop.
            runCatching { loadFolder() }
        }
    }

    private suspend fun loadFolder() {
        uri = exporter.folderFor(mangaId)
        destination.value = when (exporter.ownFolder(mangaId)) {
            null -> ExportDestination.DEFAULT
            StudioExporter.DOWNLOADS -> ExportDestination.DOWNLOADS
            else -> ExportDestination.FOLDER
        }
        folder.value = labelOf(uri)
        val default = exporter.defaultFolder()
        defaultFolder.value = labelOf(default)
        defaultIsDownloads.value = default == null
    }

    private fun labelOf(uri: String?): String =
        exporter.folderLabel(uri) ?: uri?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':') }.orEmpty()

    /**
     * The one chapter the screen was opened for; else every chapter with something translated.
     *
     * A chapter a running batch holds is left out even when the screen was opened for it: it is in the list to be seen,
     * not to be exported, and a tick that Start would refuse is worse than no tick.
     */
    private fun defaultSelection(list: List<ExportChapter>): Set<Long> =
        preselect?.takeIf { id -> list.any { it.id == id && !it.held } }?.let { setOf(it) }
            ?: list.filter { it.translated > 0 && it.summary.pageCount > 0 && !it.held }.map { it.id }.toSet()

    /** Ticking is refused for a held chapter: the row is not a control for it (see [ExportChapter.held]). */
    fun toggle(id: Long) {
        if (chapters.value.orEmpty().any { it.id == id && it.held }) return
        selected.value = (selected.value ?: emptySet()).let { if (id in it) it - id else it + id }
    }

    fun toggleAll() {
        val all = chapters.value.orEmpty().filter { it.summary.pageCount > 0 && !it.held }.map { it.id }.toSet()
        selected.value = if (all.isNotEmpty() && selected.value.orEmpty().containsAll(all)) emptySet() else all
    }

    /** The ticked chapters in the manga's order, without empty ones and without any a batch is working through. */
    private fun ids(): List<Long> {
        val sel = selected.value ?: return emptyList()
        return chapters.value.orEmpty().filter { it.id in sel && it.summary.pageCount > 0 && !it.held }.map { it.id }
    }

    fun next() {
        if (ids().isNotEmpty()) step.value = ExportStep.CONTENT
    }

    /** From what the pages show to the format. */
    fun toFormat() { step.value = ExportStep.FORMAT }

    fun toConfirm() {
        step.value = ExportStep.CONFIRM
        replan()
    }

    fun back() {
        step.value = when (step.value) {
            ExportStep.CONFIRM -> ExportStep.FORMAT
            ExportStep.FORMAT -> ExportStep.CONTENT
            else -> ExportStep.CHOOSE
        }
    }

    fun close() { step.value = ExportStep.CHOOSE }

    private fun replan() = viewModelScope.launch {
        plan.value = null
        planFailed.value = false
        // The plan walks the destination to count what is already there, and a folder that has gone away throws out of
        // that walk. Thrown from here it left the view model's scope and took the app with it, on the step whose whole
        // job is to show the user where the export is going.
        val read = runCatching { exporter.plan(mangaId, ids(), uri, format.value, quality.value, content.value) }
        plan.value = read.getOrNull()
        planFailed.value = read.isFailure
    }

    fun setContent(c: ExportContent) { content.value = c }
    fun setFormat(f: ExportFormat) { format.value = f }
    fun setQuality(q: PageQuality) { quality.value = q }

    /** Back to the default folder (Settings › Studio; Downloads unless the user picked another). */
    fun useDefault() = use(null)

    /**
     * `Download/Panelglass` for this manga, whatever the default: the way out when the default folder is gone (its
     * permission taken back, its SD card removed). When Downloads is the default, this is the same as [useDefault].
     */
    fun useDownloads() = use(if (defaultIsDownloads.value) null else StudioExporter.DOWNLOADS)

    private fun use(choice: String?) = viewModelScope.launch {
        exporter.choose(mangaId, choice)
        refused.value = false
        loadFolder()
        replan()
    }

    /** The folder picker's answer: null when the user backed out. */
    fun picked(tree: Uri?) {
        if (tree == null) return
        viewModelScope.launch {
            refused.value = !exporter.choose(mangaId, tree.toString())
            loadFolder()
            replan()
        }
    }

    fun export() = viewModelScope.launch {
        val ids = ids()
        if (ids.isEmpty()) return@launch
        exporter.setContent(content.value)
        exporter.setFormat(format.value)
        exporter.setQuality(quality.value)
        step.value = ExportStep.CHOOSE
        exporter.start(mangaId, ids, uri, format.value, quality.value, content.value)
    }

    fun cancel() = exporter.cancel()

    /**
     * The answer to a blocked export: write beside the files it found, or over them.
     *
     * The run is started again with the answer rather than resumed, because nothing was written the first time: the
     * export stopped before it touched the destination, so the whole thing is safe to repeat.
     */
    fun chooseForeign(choice: ForeignChoice) = viewModelScope.launch {
        val ids = ids()
        if (ids.isEmpty()) return@launch
        exporter.start(mangaId, ids, uri, format.value, quality.value, content.value, foreign = choice)
    }

    /** The third answer: keep the files, and go back to pick another destination. */
    fun dismissForeign() = exporter.dismiss()

    /** Returning to the destination step keeps the chapter, format and content choices. */
    val chooseAnotherDestination = MutableStateFlow(false)

    fun changeBlockedDestination() {
        chooseAnotherDestination.value = true
        toConfirm()
        exporter.dismiss()
    }

    /** Back to the chapter list for another export. */
    fun again() {
        exporter.dismiss()
        step.value = ExportStep.CHOOSE
    }

    fun done() = exporter.dismiss()

    fun openFolder(context: Context) = viewModelScope.launch {
        val opened = exporter.openIntents(mangaId, uri).any { intent ->
            try {
                context.startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
        noFolderApp.value = !opened
    }

    fun file(rel: String): File = repo.files.file(rel)
}

@Composable
fun ExportScreen(onBack: () -> Unit, vm: ExportViewModel = hiltViewModel()) {
    val manga by vm.manga.collectAsStateWithLifecycle()
    val run by vm.run.collectAsStateWithLifecycle()
    val m = manga ?: return
    // On a tablet or a laptop the steps sit in a centred column: a chapter list as wide as the screen reads badly.
    Box(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 820.dp).fillMaxSize()) {
            val r = run
            when {
                r == null -> ChooseChapters(vm, m, onBack)
                r.phase == ExportPhase.BLOCKED -> Blocked(vm, r, onBack)
                r.active -> Progress(vm, r, onBack)
                else -> Finished(vm, r, onDone = { vm.done(); onBack() })
            }
        }
    }
}

/**
 * What an export stopped on: page files in the folders it would write into that the app cannot show it wrote. Nothing
 * has been written, and nothing will be until the user answers. The answer that loses nothing is the one offered first.
 */
@Composable
private fun Blocked(vm: ExportViewModel, r: ExportRun, onBack: () -> Unit) {
    StickerDialog(onDismiss = { vm.dismissForeign(); onBack() }) {
        Text(
            stringResource(UiR.string.studio_export_blocked_title),
            fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 17.sp, color = Tokens.Ink,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(UiR.string.studio_export_blocked_body),
            fontFamily = Jakarta, fontSize = 13.sp, lineHeight = 18.sp, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(12.dp))
        for (f in r.foreign) {
            Text(f.folder, fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, color = Tokens.Ink)
            Text(f.files.joinToString(", "), fontFamily = Jakarta, fontSize = 12.sp, lineHeight = 16.sp, color = Tokens.InkSoft)
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(6.dp))
        PrimaryPill(
            stringResource(UiR.string.studio_export_blocked_subfolder).uppercase(),
            letterSpaced = true,
            onClick = { vm.chooseForeign(ForeignChoice.SUBFOLDER) },
        )
        Spacer(Modifier.height(6.dp))
        TextAction(stringResource(UiR.string.studio_export_blocked_replace), Tokens.InkSoft) { vm.chooseForeign(ForeignChoice.REPLACE) }
        TextAction(stringResource(UiR.string.studio_export_blocked_cancel), Tokens.InkSoft, vm::changeBlockedDestination)
    }
}

// ---- step 1: chapters -----------------------------------------------------------------------------

@Composable
private fun ChooseChapters(vm: ExportViewModel, m: Manga, onBack: () -> Unit) {
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val step by vm.step.collectAsStateWithLifecycle()
    val quality by vm.quality.collectAsStateWithLifecycle()
    val list = chapters ?: return
    val sel = selected.orEmpty()
    val exportable = list.filter { it.summary.pageCount > 0 }
    val selectable = exportable.filterNot { it.held }
    val picked = selectable.filter { it.id in sel }

    StudioTopBar(stringResource(UiR.string.studio_export), onBack, subtitle = m.title)
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(UiR.string.studio_export_which), fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 19.sp, color = Tokens.Ink)
                        Text(stringResource(UiR.string.studio_export_which_note), fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft)
                    }
                    if (selectable.size > 1) TextAction(
                        stringResource(if (picked.size == selectable.size) UiR.string.studio_select_none else UiR.string.studio_select_all),
                        onClick = vm::toggleAll,
                    )
                }
            }
            if (exportable.isEmpty()) item {
                Text(stringResource(UiR.string.studio_no_chapters), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
            }
            items(list, key = { it.id }) { c -> ChapterChoice(c, c.id in sel, vm::file) { vm.toggle(c.id) } }
        }
        // The running total and Next, pinned under the list.
        Row(
            Modifier.fillMaxWidth().background(Tokens.Card).padding(horizontal = 16.dp, vertical = 12.dp).navigationBarsPadding(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                val pages = picked.sumOf { it.summary.pageCount }
                Text(
                    numberedPlural(UiR.plurals.studio_chapters, picked.size, picked.size) + " · " + numberedPlural(UiR.plurals.studio_pages, pages, pages),
                    fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink,
                )
                Text(
                    stringResource(UiR.string.studio_export_about, bytes(picked.sumOf { it.bytes(quality) })),
                    fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft,
                )
            }
            NextPill(stringResource(UiR.string.studio_next), enabled = picked.isNotEmpty(), onClick = vm::next)
        }
    }
    when (step) {
        ExportStep.CONTENT -> ContentDialog(vm, picked.size, picked.sumOf { it.summary.pageCount })
        ExportStep.FORMAT -> FormatDialog(vm, picked.size, picked.sumOf { it.summary.pageCount })
        ExportStep.CONFIRM -> ConfirmStep(vm)
        ExportStep.CHOOSE -> Unit
    }
}

@Composable
private fun ChapterChoice(c: ExportChapter, on: Boolean, file: (String) -> File, onToggle: () -> Unit) {
    val s = c.summary
    // A chapter a batch is translating cannot be exported at the same time, so it is shown and not offered.
    val enabled = s.pageCount > 0 && !c.held
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Tokens.Card)
            .border(if (on) 2.dp else 1.dp, if (on) Tokens.Ink else Tokens.Border, shape)
            .toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckDisc(on)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(width = 36.dp, height = 50.dp).clip(RoundedCornerShape(6.dp)).background(Tokens.Border)) {
            s.coverFile?.let { PageThumb(file(it), Modifier.matchParentSize(), targetDp = 50) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(chapterName(s.chapter), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = if (enabled) Tokens.Ink else Tokens.InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                numberedPlural(UiR.plurals.studio_pages, s.pageCount, s.pageCount) + " · " + numberedString(UiR.string.studio_reviewed, s.reviewedCount, s.pageCount),
                fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            c.held -> Text(
                stringResource(UiR.string.studio_export_chapter_running), fontFamily = Jakarta, fontWeight = FontWeight.W700,
                fontSize = 11.sp, color = Tokens.ErrorText, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            s.pageCount == 0 -> Unit
            s.reviewedCount == s.pageCount -> Box(Modifier.size(22.dp).clip(CircleShape).background(Tokens.YellowTint), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Check, contentDescription = stringResource(UiR.string.studio_stat_reviewed), tint = Tokens.Ink, modifier = Modifier.size(14.dp))
            }
            c.translated == 0 -> Badge(stringResource(UiR.string.studio_export_untranslated))
            else -> Badge(stringResource(UiR.string.studio_export_check), strong = true)
        }
    }
}

// ---- step 2: what the pages show (pop-up) --------------------------------------------------------

@Composable
private fun ContentDialog(vm: ExportViewModel, chapters: Int, pages: Int) {
    val content by vm.content.collectAsStateWithLifecycle()
    StickerDialog(onDismiss = vm::close) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            StepHeader(2, stringResource(UiR.string.studio_export_what), numberedPlural(UiR.plurals.studio_chapters, chapters, chapters) + " · " + numberedPlural(UiR.plurals.studio_pages, pages, pages))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceOption(
                    contentName(ExportContent.TRANSLATED), stringResource(UiR.string.studio_export_translated_note), Icons.Outlined.Translate,
                    content == ExportContent.TRANSLATED,
                ) { vm.setContent(ExportContent.TRANSLATED) }
                ChoiceOption(
                    contentName(ExportContent.CLEAN), stringResource(UiR.string.studio_export_clean_note), Icons.Outlined.FormatClear,
                    content == ExportContent.CLEAN,
                ) { vm.setContent(ExportContent.CLEAN) }
            }
            DialogButtons(stringResource(UiR.string.studio_back), vm::back) { NextPill(stringResource(UiR.string.studio_next), onClick = vm::toFormat) }
        }
    }
}

@Composable
private fun contentName(c: ExportContent): String = stringResource(
    when (c) {
        ExportContent.TRANSLATED -> UiR.string.studio_export_translated
        ExportContent.CLEAN -> UiR.string.studio_export_clean
    },
)

// ---- step 3: format (pop-up) ----------------------------------------------------------------------

@Composable
private fun FormatDialog(vm: ExportViewModel, chapters: Int, pages: Int) {
    val format by vm.format.collectAsStateWithLifecycle()
    val quality by vm.quality.collectAsStateWithLifecycle()
    StickerDialog(onDismiss = vm::close) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            StepHeader(3, stringResource(UiR.string.studio_export_as), numberedPlural(UiR.plurals.studio_chapters, chapters, chapters) + " · " + numberedPlural(UiR.plurals.studio_pages, pages, pages))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormatOption(ExportFormat.ZIP, Icons.Outlined.FolderZip, stringResource(UiR.string.studio_export_zip_note), format, vm::setFormat)
                FormatOption(ExportFormat.IMAGES, Icons.Outlined.Image, stringResource(UiR.string.studio_export_images_note), format, vm::setFormat)
                FormatOption(ExportFormat.CBZ, Icons.AutoMirrored.Outlined.MenuBook, stringResource(UiR.string.studio_export_cbz_note), format, vm::setFormat)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(UiR.string.studio_export_quality), fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 12.5.sp, color = Tokens.InkSoft)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Tokens.Ink.copy(alpha = 0.06f)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    QualityTab(stringResource(UiR.string.studio_export_best), quality == PageQuality.PNG, Modifier.weight(1f)) { vm.setQuality(PageQuality.PNG) }
                    QualityTab(stringResource(UiR.string.studio_export_smaller), quality == PageQuality.JPEG, Modifier.weight(1f)) { vm.setQuality(PageQuality.JPEG) }
                }
            }
            DialogButtons(stringResource(UiR.string.studio_back), vm::back) { NextPill(stringResource(UiR.string.studio_next), onClick = vm::toConfirm) }
        }
    }
}

@Composable
private fun formatName(f: ExportFormat): String = stringResource(
    when (f) {
        ExportFormat.IMAGES -> UiR.string.studio_export_images
        ExportFormat.CBZ -> UiR.string.studio_export_format_cbz
        ExportFormat.ZIP -> UiR.string.studio_export_format_zip
    },
)

@Composable
private fun FormatOption(f: ExportFormat, icon: ImageVector, note: String, current: ExportFormat, onPick: (ExportFormat) -> Unit) =
    ChoiceOption(formatName(f), note, icon, f == current) { onPick(f) }

/** One choice of a step's pop-up: an icon, a name, what it means, and a radio mark. */
@Composable
private fun ChoiceOption(title: String, note: String, icon: ImageVector, on: Boolean, onPick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (on) Tokens.YellowTint.copy(alpha = 0.45f) else Tokens.Card)
            .border(if (on) 2.dp else 1.5.dp, if (on) Tokens.Ink else Tokens.Border, shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onPick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Tokens.Yellow else Tokens.Ink.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Tokens.Ink, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 15.sp, color = Tokens.Ink)
            Text(note, fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkSoft)
        }
        Box(Modifier.size(22.dp).clip(CircleShape).border(if (on) 7.dp else 2.dp, if (on) Tokens.Ink else Tokens.InkFaint, CircleShape))
    }
}

@Composable
private fun QualityTab(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Tokens.Card else Tokens.Card.copy(alpha = 0f))
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 12.sp, color = if (on) Tokens.Ink else Tokens.InkSoft, maxLines = 1) }
}

// ---- step 4: confirm (pop-up) ---------------------------------------------------------------------

@Composable
private fun ConfirmStep(vm: ExportViewModel) {
    val plan by vm.plan.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val refused by vm.refused.collectAsStateWithLifecycle()
    val planFailed by vm.planFailed.collectAsStateWithLifecycle()
    val noPicker by vm.noPicker.collectAsStateWithLifecycle()
    val format by vm.format.collectAsStateWithLifecycle()
    val quality by vm.quality.collectAsStateWithLifecycle()
    val content by vm.content.collectAsStateWithLifecycle()
    val choosingDestination by vm.chooseAnotherDestination.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { vm.picked(it) }

    StickerDialog(onDismiss = vm::close) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            StepHeader(4, stringResource(UiR.string.studio_export_save_to), null)
            val p = plan
            val fits = p == null || StorageSpace.enough(p.bytes, p.freeBytes)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, Tokens.Border, RoundedCornerShape(16.dp))) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Tokens.Sky.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Folder, contentDescription = null, tint = Tokens.SkyDeep, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(folder, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        p?.freeBytes?.let { Text(stringResource(UiR.string.studio_export_free, bytes(it)), fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkSoft) }
                    }
                    TextAction(stringResource(UiR.string.studio_export_change), onClick = { vm.chooseAnotherDestination.value = true })
                }
                if (p != null) Box(Modifier.fillMaxWidth().background(Tokens.Ink.copy(alpha = 0.03f)).padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(tree(p), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 19.sp, color = Tokens.Ink)
                }
            }
            if (refused) Text(stringResource(UiR.string.studio_export_folder_refused), style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText)
            if (noPicker) Text(stringResource(UiR.string.studio_export_no_picker), style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText)
            // A folder that could not be read is not a folder about to be read: the spinner would promise a plan that is
            // not coming, and the way out is the same line every other refusal on this sheet uses.
            if (planFailed) Text(
                stringResource(UiR.string.studio_export_folder_refused),
                style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText,
            )
            if (p == null && !planFailed) Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), color = Tokens.Ink, strokeWidth = 2.dp)
            } else if (p != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SummaryRow(stringResource(UiR.string.studio_stat_chapters), numberedPlural(UiR.plurals.studio_chapters, p.files.size, p.files.size) + " · " + numberedPlural(UiR.plurals.studio_pages, p.pages, p.pages))
                    SummaryRow(stringResource(UiR.string.studio_export_row_content), contentName(content))
                    SummaryRow(stringResource(UiR.string.studio_export_row_format), formatName(format) + " · " + quality.name)
                    SummaryRow(stringResource(UiR.string.studio_export_row_size), stringResource(UiR.string.studio_export_about, bytes(p.bytes)))
                }
                val warnings = buildList {
                    if (p.unreviewed > 0) add(numberedPlural(UiR.plurals.studio_export_unreviewed, p.unreviewed, p.unreviewed))
                    if (p.existing.isNotEmpty()) add(numberedPlural(UiR.plurals.studio_export_overwrite, p.existing.size, p.existing.size))
                    if (!fits) add(noSpaceText(p.bytes, p.freeBytes ?: 0))
                }
                if (warnings.isNotEmpty()) Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (fits) Tokens.YellowTint else Tokens.Error.copy(alpha = 0.1f)).padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = if (fits) Tokens.Ink else Tokens.Error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(warnings.joinToString(" "), fontFamily = Jakarta, fontSize = 12.sp, lineHeight = 17.sp, color = if (fits) Tokens.Ink else Tokens.Error)
                }
            }
            DialogButtons(stringResource(UiR.string.studio_back), vm::back) {
                PrimaryPill(stringResource(UiR.string.studio_export).uppercase(), enabled = p != null && fits, letterSpaced = true, onClick = { vm.export() })
            }
        }
    }
    if (choosingDestination) {
        val defaultName by vm.defaultFolder.collectAsStateWithLifecycle()
        val defaultIsDownloads by vm.defaultIsDownloads.collectAsStateWithLifecycle()
        val destination by vm.destination.collectAsStateWithLifecycle()
        val default = numberedString(UiR.string.studio_export_default_named, defaultName)
        val pick = stringResource(UiR.string.studio_export_choose_folder)
        // Downloads gets its own line only when the default is another folder: the way back when that one is gone.
        val choices = if (defaultIsDownloads) listOf(ExportDestination.DEFAULT, ExportDestination.FOLDER) else ExportDestination.entries
        ChoiceSheet(
            stringResource(UiR.string.studio_export_change_folder), choices, destination,
            render = {
                when (it) {
                    ExportDestination.DEFAULT -> default
                    ExportDestination.DOWNLOADS -> vm.downloadsFolder
                    ExportDestination.FOLDER -> pick
                }
            },
            onPick = {
                when (it) {
                    ExportDestination.DEFAULT -> vm.useDefault()
                    ExportDestination.DOWNLOADS -> vm.useDownloads()
                    // A phone with nothing that can choose a folder: the failure is said on the sheet instead of being
                    // dropped, which is what a swallowed one looked like - a row that does nothing when it is tapped.
                    ExportDestination.FOLDER -> runCatching { picker.launch(null) }
                        .onFailure { vm.noPicker.value = true }
                }
            },
            onDismiss = { vm.chooseAnotherDestination.value = false },
        )
    }
}

/** `Manga/` and the files it will hold, as a little tree; long lists end in "+ N more". */
@Composable
private fun tree(p: ExportPlan): String {
    val shown = if (p.files.size > MAX_TREE) p.files.take(MAX_TREE - 1) else p.files
    val more = p.files.size - shown.size
    val lines = shown.map { it } + if (more > 0) listOf(numberedPlural(UiR.plurals.studio_export_more, more, more)) else emptyList()
    return p.mangaFolder + "/\n" + lines.mapIndexed { i, l -> (if (i == lines.lastIndex) "└─ " else "├─ ") + l }.joinToString("\n")
}

private const val MAX_TREE = 6

/** Steps of the flow: chapters, what the pages show, format, folder. */
private const val STEPS = 4

/**
 * "About 3:20 left", counted on its own.
 *
 * The tick lived in [Progress], so once a second it recomposed the progress ring and every chapter row in the list
 * below it - rows that only change when the export reaches another chapter, not when a second passes.
 */
@Composable
private fun TimeLeft(run: ExportRun) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    val left = run.remainingMs(now) ?: return
    Text(
        stringResource(UiR.string.studio_export_time_left, DateUtils.formatElapsedTime(maxOf(1, left / 1000))),
        fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft,
    )
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft, modifier = Modifier.weight(1f))
        Text(value, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 13.sp, color = Tokens.Ink)
    }
}

@Composable
private fun StepHeader(n: Int, title: String, subtitle: String?) {
    Column {
        Text(numberedString(UiR.string.studio_export_step, n, STEPS).uppercase(), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 12.sp, letterSpacing = 1.4.sp, color = Tokens.MutedText)
        Text(
            title, fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 21.sp, color = Tokens.Ink,
            modifier = Modifier.padding(top = 4.dp).semantics { heading() },
        )
        subtitle?.let { Text(it, fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft, modifier = Modifier.padding(top = 4.dp)) }
    }
}

@Composable
private fun DialogButtons(back: String, onBack: () -> Unit, primary: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { TextAction(back, Tokens.InkSoft, onBack) }
        primary()
    }
}

@Composable
private fun NextPill(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.height(48.dp).clip(shape).background(if (enabled) Tokens.Yellow else Tokens.Border).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text.uppercase(), fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 14.sp, letterSpacing = 1.4.sp, color = if (enabled) Tokens.Ink else Tokens.InkFaint)
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = if (enabled) Tokens.Ink else Tokens.InkFaint, modifier = Modifier.size(16.dp))
    }
}

// ---- progress -------------------------------------------------------------------------------------

@Composable
private fun ColumnScope.Progress(vm: ExportViewModel, run: ExportRun, onBack: () -> Unit) {
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    // Remembered: [run] changes once per page written, and this map covers every chapter in the library.
    val byId = remember(chapters) { chapters.orEmpty().associateBy { it.id } }
    val fraction = if (run.total == 0) 0f else run.written.toFloat() / run.total

    StudioTopBar(stringResource(UiR.string.studio_exporting), onBack)
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { fraction }, modifier = Modifier.size(150.dp), color = Tokens.YellowDeep,
                        trackColor = Tokens.Ink.copy(alpha = 0.08f), strokeWidth = 12.dp,
                    )
                    Text(numberedString(UiR.string.studio_export_percent, (fraction * 100).toInt()), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 32.sp, color = Tokens.Ink)
                }
                Spacer(Modifier.height(14.dp))
                Text(numberedString(UiR.string.studio_export_pages_of, run.written, run.total), fontFamily = headingFont(), fontWeight = FontWeight.W700, fontSize = 16.sp, color = Tokens.Ink)
                val current = run.chapterIds.getOrNull(run.chapter)?.let(byId::get)
                if (current != null) Text(
                    numberedString(UiR.string.studio_export_chapter_of, run.chapter + 1, run.chapterIds.size) + " · " + chapterName(current.summary.chapter),
                    fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                TimeLeft(run)
            }
        }
        items(run.chapterIds.withIndex().toList(), key = { it.value }) { (i, id) ->
            val c = byId[id] ?: return@items
            val done = run.files.firstOrNull { it.chapterId == id }
            TokenCard {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(chapterName(c.summary.chapter), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val status = when {
                            done != null -> bytes(done.bytes)
                            i == run.chapter -> numberedString(UiR.string.studio_export_working, minOf(run.page + 1, run.pages), run.pages)
                            else -> stringResource(UiR.string.studio_export_waiting)
                        }
                        Text(status, fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkSoft)
                        if (done == null && i == run.chapter && run.pages > 0) ProgressBar(run.page.toFloat() / run.pages, Modifier.padding(top = 6.dp))
                    }
                    if (done != null) Box(Modifier.size(22.dp).clip(CircleShape).background(Tokens.Yellow), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = Tokens.Ink, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        item {
            Text(stringResource(UiR.string.studio_export_leave_note), style = MaterialTheme.typography.bodySmall, color = Tokens.MutedText, modifier = Modifier.padding(vertical = 8.dp))
        }
    }
    Row(Modifier.fillMaxWidth().background(Tokens.Card).padding(horizontal = 16.dp, vertical = 12.dp).navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { TextAction(stringResource(UiR.string.action_cancel), Tokens.Error, vm::cancel) }
        PrimaryPill(stringResource(UiR.string.studio_export_keep_background), onClick = onBack)
    }
}

// ---- done -----------------------------------------------------------------------------------------

@Composable
private fun ColumnScope.Finished(vm: ExportViewModel, run: ExportRun, onDone: () -> Unit) {
    val context = LocalContext.current
    val plan by vm.plan.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val noApp by vm.noFolderApp.collectAsStateWithLifecycle()
    BackHandler(onBack = onDone)
    val ok = run.phase == ExportPhase.DONE
    val plannedSeriesFolder = plan?.let { "$folder/${it.mangaFolder}" }
    val where = if (ok && run.where.isNotBlank()) run.where else plannedSeriesFolder ?: run.where

    StudioTopBar(stringResource(UiR.string.studio_export), onDone)
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(72.dp).clip(CircleShape).background(if (ok) Tokens.Yellow else Tokens.Error.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(if (ok) Icons.Filled.Check else Icons.Outlined.Info, contentDescription = null, tint = if (ok) Tokens.Ink else Tokens.Error, modifier = Modifier.size(36.dp)) }
                Spacer(Modifier.height(12.dp))
                Text(
                    when (run.phase) {
                        ExportPhase.DONE -> numberedPlural(UiR.plurals.studio_export_done_title, run.files.size, run.files.size)
                        ExportPhase.CANCELLED -> stringResource(UiR.string.studio_export_cancelled)
                        else -> stringResource(UiR.string.studio_export_stopped)
                    },
                    fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 21.sp, color = Tokens.Ink,
                    // This screen replaces the progress one, and a screen reader stays on the node it was on: without a
                    // live region the end of an export is a silence, whether it finished or failed.
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                val pages = run.files.sumOf { it.pages }
                val took = DateUtils.formatElapsedTime(maxOf(0, (run.finishedAt - run.startedAt) / 1000))
                Text(
                    numberedPlural(UiR.plurals.studio_pages, pages, pages) + " · " + bytes(run.bytes) + " · " + took,
                    fontFamily = Jakarta, fontSize = 13.sp, color = Tokens.InkSoft, modifier = Modifier.padding(top = 4.dp),
                )
                if (run.phase == ExportPhase.FAILED) Text(
                    when (run.error) {
                        ExportError.FOLDER_GONE -> stringResource(UiR.string.studio_export_error_folder)
                        ExportError.PAGE_UNREADABLE -> stringResource(UiR.string.studio_export_error_page)
                        ExportError.NO_SPACE -> if (run.needBytes > 0) noSpaceText(run.needBytes, run.freeBytes) else stringResource(UiR.string.studio_storage_full)
                        // An export refused because a batch is working through these chapters: this sentence names the
                        // batch, the way past it (let it finish or stop it) and the export that comes after.
                        ExportError.BATCH_RUNNING -> stringResource(UiR.string.studio_export_batch_running)
                        // Refused because a join in the chapter has no line yet: it says which answer is missing and
                        // where it is given, so the refusal is a step rather than a wall.
                        ExportError.UNITS_UNFINISHED -> stringResource(UiR.string.studio_export_units_unfinished)
                        ExportError.OUT_OF_MEMORY -> stringResource(UiR.string.reason_out_of_memory)
                        else -> stringResource(UiR.string.studio_export_error_write)
                    },
                    style = MaterialTheme.typography.bodyMedium, color = Tokens.ErrorText,
                    modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (run.files.isNotEmpty()) item {
            TokenCard {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Folder, contentDescription = null, tint = Tokens.SkyDeep, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(where, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, color = Tokens.Ink, modifier = Modifier.weight(1f))
                }
            }
        }
        items(run.files, key = { it.chapterId }) { f ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(f.name, fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.5.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(bytes(f.bytes), fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft)
            }
        }
        if (noApp) item {
            Text(numberedString(UiR.string.studio_export_no_app, where), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 8.dp))
        }
    }
    Column(Modifier.fillMaxWidth().background(Tokens.Card).padding(horizontal = 16.dp, vertical = 12.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (run.files.isNotEmpty()) PrimaryPill(stringResource(UiR.string.studio_export_open_folder).uppercase(), letterSpaced = true, modifier = Modifier.fillMaxWidth(), onClick = { vm.openFolder(context) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextAction(stringResource(UiR.string.studio_export_again), onClick = vm::again)
            TextAction(stringResource(UiR.string.studio_done), Tokens.Ink, onDone)
        }
    }
}

@Composable
private fun bytes(n: Long): String = westernFileSize(LocalContext.current, n)
