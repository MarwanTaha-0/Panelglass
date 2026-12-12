package com.smnexstudio.panelglass.feature.studio

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
// Unused today (every colour on this screen comes from Tokens). Kept rather than deleted.
import androidx.compose.ui.graphics.Color
// Unused today (numberedPlural reads the page counts). Kept rather than deleted.
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.ToggleCardRow
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.ValueRow
import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.westernDigits
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.core.ui.uiName
import com.smnexstudio.panelglass.core.ui.widthClass
import com.smnexstudio.panelglass.feature.studio.importer.ImportRefused
import com.smnexstudio.panelglass.feature.studio.importer.ImportSource
import com.smnexstudio.panelglass.feature.studio.importer.SkipReason
import com.smnexstudio.panelglass.feature.studio.importer.StagedPage

private val IMAGE_TYPES = arrayOf("image/png", "image/jpeg", "image/webp", "image/avif", "image/gif", "image/*")
private val PDF_TYPES = arrayOf("application/pdf")
/**
 * File managers label comic archives inconsistently; the importer decides by the file's first bytes, so the picker
 * offers every type they turn up as. RAR types are offered too, so a `.cbr` gets its own explanation instead of
 * being greyed out.
 */
private val ARCHIVE_TYPES = arrayOf(
    "application/vnd.comicbook+zip", "application/x-cbz", "application/zip", "application/x-zip-compressed",
    "application/x-cb7", "application/x-7z-compressed",
    "application/vnd.comicbook-rar", "application/x-cbr", "application/vnd.rar", "application/x-rar-compressed",
    "application/octet-stream",
)

/** The arrow is visibly disabled during the protected part of a save. System Back is unchanged. */
@Composable
internal fun ImportTopBar(title: String, saving: Boolean, slow: Boolean, onBack: () -> Unit) {
    StudioTopBar(title, onBack, backEnabled = !saving || slow)
}

/** What the system back does on the import screen, as one answer the screen and its test both read. */
internal enum class ImportBack {
    /** A read is going and nothing is written yet: stop it and leave. */
    CANCEL_READ_AND_LEAVE,

    /** A save is going: the press is swallowed, however long it runs. */
    HOLD,

    /** Nothing is being written: leave. */
    LEAVE,
}

/**
 * The system back's answer for [ui].
 *
 * A save is held for its whole length and not only while it is inside its patience window: leaving clears the view
 * model, which cancels the write and deletes every staged page whose rows are not in the database yet. The window's own
 * line offers the top bar's back as the way out, and that press is the deliberate one. [ImportUi.Saving] is the only
 * state that holds; a read is cancelled and left, and every other state leaves as it always did.
 */
internal fun importBackFor(ui: ImportUi): ImportBack = when (ui) {
    is ImportUi.Reading -> ImportBack.CANCEL_READ_AND_LEAVE
    ImportUi.Saving -> ImportBack.HOLD
    ImportUi.Picking, ImportUi.Review, is ImportUi.Done, is ImportUi.Failed -> ImportBack.LEAVE
}

@Composable
fun ImportScreen(
    onBack: () -> Unit,
    onDone: (chapterId: Long) -> Unit,
    vm: ImportViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val slow by vm.saveSlow.collectAsStateWithLifecycle()
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) onBack() else vm.onPicked(uris)
    }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) onBack() else vm.onPicked(listOf(uri))
    }
    LaunchedEffect(Unit) {
        if (!vm.pickerLaunched) {
            vm.pickerLaunched = true
            when (vm.source) {
                ImportSource.IMAGES -> many.launch(IMAGE_TYPES)
                ImportSource.PDF -> one.launch(PDF_TYPES)
                ImportSource.ARCHIVE -> one.launch(ARCHIVE_TYPES)
            }
        }
    }
    LaunchedEffect(ui) { (ui as? ImportUi.Done)?.let { onDone(it.chapterId) } }
    // Back cancels a read and leaves, because a read that is stopped leaves nothing behind. A save is the opposite: it
    // writes rows for pages that are already on disk, it takes seconds, and leaving in the middle of it clears the view
    // model, which cancels the write and deletes the pages it had not written yet - an import he asked for, half done.
    // So the press is caught for the whole save, however long it runs: the handler used to stand down once the save ran
    // past its patience window, and the next press popped the screen out from under a save that was still going. The
    // way out of a save that will not end is the top bar's own back, which the line on the screen names once the window
    // has passed; that one is a deliberate press and says what leaving costs.
    val back = importBackFor(ui)
    BackHandler(back != ImportBack.LEAVE) {
        when (back) {
            ImportBack.CANCEL_READ_AND_LEAVE -> { vm.cancelReading(); onBack() }
            ImportBack.HOLD, ImportBack.LEAVE -> Unit
        }
    }

    Column(Modifier.fillMaxSize().themeBackground(LocalAppTheme.current)) {
        ImportTopBar(numberedString(UiR.string.studio_import_title, sourceName(vm.source)), ui == ImportUi.Saving, slow) {
            vm.cancelReading()
            onBack()
        }
        when (val s = ui) {
            ImportUi.Picking, is ImportUi.Done -> Unit
            is ImportUi.Reading -> Reading(s) { vm.cancelReading(); onBack() }
            ImportUi.Review, ImportUi.Saving -> Review(vm, saving = s == ImportUi.Saving, slow = slow)
            is ImportUi.Failed -> Failed(s.reason, s.needed, s.free, onBack)
        }
    }
}

@Composable
private fun Reading(s: ImportUi.Reading, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        if (s.total > 0) {
            LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth(), color = Tokens.Ink, trackColor = Tokens.Border)
            Spacer(Modifier.height(12.dp))
            Text(numberedString(UiR.string.studio_import_reading, s.done, s.total), color = Tokens.InkSoft, style = MaterialTheme.typography.bodyMedium)
        } else {
            CircularProgressIndicator(color = Tokens.Ink)
            Spacer(Modifier.height(12.dp))
            Text(numberedString(UiR.string.studio_import_reading_count, s.done), color = Tokens.InkSoft, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(20.dp))
        TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onCancel)
    }
}

@Composable
private fun Failed(reason: ImportRefused.Reason, needed: Long, free: Long, onBack: () -> Unit) {
    val limits = remember { com.smnexstudio.panelglass.feature.studio.importer.ImportLimits() }
    val msg = when (reason) {
        ImportRefused.Reason.NOT_AN_ARCHIVE -> stringResource(UiR.string.studio_error_not_archive)
        ImportRefused.Reason.RAR -> stringResource(UiR.string.studio_error_rar)
        ImportRefused.Reason.ENCRYPTED_ARCHIVE -> stringResource(UiR.string.studio_error_encrypted_archive)
        ImportRefused.Reason.UNSUPPORTED_COMPRESSION -> stringResource(UiR.string.studio_error_unsupported_compression)
        ImportRefused.Reason.ENCRYPTED_PDF -> stringResource(UiR.string.studio_error_encrypted_pdf)
        ImportRefused.Reason.NOT_A_PDF -> stringResource(UiR.string.studio_error_not_pdf)
        ImportRefused.Reason.TOO_LARGE -> stringResource(UiR.string.studio_error_too_large)
        ImportRefused.Reason.TOO_MANY_ENTRIES -> stringResource(UiR.string.studio_error_too_many_entries)
        ImportRefused.Reason.TOO_MANY_PAGES -> numberedString(UiR.string.studio_error_too_many_pages, limits.maxPages)
        ImportRefused.Reason.NO_PAGES -> stringResource(UiR.string.studio_error_no_pages)
        ImportRefused.Reason.UNREADABLE -> stringResource(UiR.string.studio_error_unreadable)
        ImportRefused.Reason.NO_SPACE -> noSpaceText(needed, free)
    }
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        Text(msg, color = Tokens.Ink, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        PrimaryPill(stringResource(UiR.string.studio_ok).uppercase(), letterSpaced = true, onClick = onBack)
    }
}

@Composable
private fun skipReason(r: SkipReason): String = stringResource(
    when (r) {
        SkipReason.NOT_AN_IMAGE -> UiR.string.studio_skip_not_image
        SkipReason.TOO_LARGE -> UiR.string.studio_skip_too_large
        SkipReason.TOO_MANY_PIXELS -> UiR.string.studio_skip_too_many_pixels
        SkipReason.UNREADABLE -> UiR.string.studio_skip_unreadable
        SkipReason.UNSUPPORTED_FORMAT -> UiR.string.studio_skip_unsupported_format
        SkipReason.UNSUPPORTED_COMPRESSION -> UiR.string.studio_skip_unsupported_compression
        SkipReason.NESTED_ARCHIVE -> UiR.string.studio_skip_nested_archive
    },
)

@Composable
private fun Review(vm: ImportViewModel, saving: Boolean, slow: Boolean) {
    val pages by vm.pages.collectAsStateWithLifecycle()
    val skipped by vm.skipped.collectAsStateWithLifecycle()
    val dest by vm.destManga.collectAsStateWithLifecycle()
    val mangas by vm.mangas.collectAsStateWithLifecycle()
    val newManga by vm.newManga.collectAsStateWithLifecycle()
    val draft by vm.chapter.collectAsStateWithLifecycle()
    val appendChapter by vm.appendChapter.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val split by vm.split.collectAsStateWithLifecycle()
    val series by vm.series.collectAsStateWithLifecycle()
    val perSeries by vm.perSeries.collectAsStateWithLifecycle()
    // Each series becomes its own manga, titled from the archive: only the languages are chosen here.
    val bySeries = series.size > 1 && perSeries
    var pickDest by remember { mutableStateOf(false) }
    var pickSrc by remember { mutableStateOf(false) }
    var pickTgt by remember { mutableStateOf(false) }

    val grid = rememberLazyGridState()
    // A drag may take a page and nothing else: the grid's one other item is the destination form, keyed "dest". The
    // keys here are the staged pages' own file paths, the same strings vm.move matches on, so the test is "not the
    // form": the old "pages/" prefix never matched a path, and the grid could not be reordered at all while the hint
    // above it told him to hold a page and drag.
    val reorder = rememberGridReorder(
        grid, keys = remember(pages) { pages.map { it.page.file } },
        movable = { it is String && it != "dest" && !saving },
        onMove = vm::move, onDrop = {},
    )

    // Where the pages go and the chapter's number: above the pages on a phone, in a column beside them on a wide screen.
    val wide = widthClass().wide
    val form: @Composable () -> Unit = {
        Column {
            val append = appendChapter
            if (vm.appendTo != null) {
                if (append != null) Text(numberedString(UiR.string.studio_import_append_to, chapterName(append)), color = Tokens.Ink, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 8.dp))
            } else {
                SectionLabel(stringResource(UiR.string.studio_import_destination), inset = 0.dp)
                TokenCard {
                    if (!bySeries) ValueRow(stringResource(UiR.string.studio_field_manga), dest?.title ?: stringResource(UiR.string.studio_import_new_manga), onClick = { pickDest = true })
                    if (dest == null || bySeries) {
                        if (!bySeries) CardDivider()
                        ValueRow(stringResource(UiR.string.lang_translate_from), newManga.srcLang.uiName(), onClick = { pickSrc = true })
                        CardDivider()
                        ValueRow(stringResource(UiR.string.lang_translate_to), newManga.tgtLang.uiName(), onClick = { pickTgt = true })
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (series.size > 1) SeriesSplit(series, perSeries) { vm.perSeries.value = it }
                if (!bySeries) {
                    if (dest == null) {
                        StudioField(newManga.title, { vm.newManga.value = newManga.copy(title = it) }, stringResource(UiR.string.studio_field_manga_title))
                        Spacer(Modifier.height(8.dp))
                    }
                    if (folders.size > 1) FolderSplit(folders, split) { vm.split.value = it }
                    if (folders.size < 2 || !split) ChapterNumberFields(draft) { vm.chapter.value = it }
                }
            }
            SectionLabel(numberedPlural(UiR.plurals.studio_pages, pages.size, pages.size), inset = 0.dp)
            if (pages.size > 1) Text(stringResource(UiR.string.studio_import_order_hint), style = MaterialTheme.typography.bodySmall, color = Tokens.MutedText)
            if (skipped.isNotEmpty()) {
                val reasons = SkipReason.entries.associateWith { skipReason(it) }
                Spacer(Modifier.height(4.dp))
                // The count leads: a list of names on its own leaves him counting them to know how much of the pick
                // is missing, and what was left out has to be as countable as what came in.
                Text(
                    stringResource(
                        UiR.string.studio_import_skipped,
                        westernDigits(skipped.size.toString()) + " · " +
                            skipped.joinToString(", ") { (n, r) -> n.substringAfterLast('/') + " (" + reasons.getValue(r) + ")" },
                    ),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText,
                    // What a pick left out arrives while this screen is already open, so it has to be announced: a
                    // reader who cannot see the red line would go on to save a chapter that is missing pages.
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            if (wide) Column(
                Modifier.width(380.dp).fillMaxHeight().verticalScroll(rememberScrollState()).imePadding().padding(start = 16.dp, bottom = 96.dp),
            ) { form() }
            LazyVerticalGrid(
                GridCells.Adaptive(if (wide) 132.dp else 96.dp), state = grid, modifier = Modifier.weight(1f).fillMaxHeight().reorderable(reorder).imePadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = if (wide) 16.dp else 0.dp, bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!wide) item(key = "dest", span = { GridItemSpan(maxLineSpan) }) { form() }
                // The number is the grid's own index. indexOf inside the item searched the whole list once per tile,
                // and an import may hold ImportLimits.maxPages of them, re-measured on every frame of a drag.
                itemsIndexed(pages, key = { _, p -> p.page.file }) { index, p ->
                    Box(reorder.itemModifier(p.page.file)) { StagedTile(p, vm, index + 1, enabled = !saving) }
                }
            }
        }
        // The page count and Save, always in reach under the pages.
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Tokens.Card).navigationBarsPadding()) {
            // A save that has taken too long says so where the save button was, and back works from then on: a spinner
            // with no way out was the one state this screen could get stuck in.
            if (saving && slow) {
                Text(
                    stringResource(UiR.string.studio_import_saving_slow),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Tokens.Border))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    numberedPlural(UiR.plurals.studio_pages, pages.size, pages.size), fontFamily = Jakarta, fontWeight = FontWeight.W700,
                    fontSize = 14.sp, color = Tokens.Ink, modifier = Modifier.weight(1f),
                )
                if (saving) CircularProgressIndicator(color = Tokens.Ink, modifier = Modifier.size(32.dp))
                else PrimaryPill(
                    stringResource(if (vm.appendTo != null) UiR.string.studio_add_pages else UiR.string.studio_save_chapter).uppercase(), letterSpaced = true,
                    enabled = vm.canSave(dest, draft, newManga), onClick = vm::save,
                )
            }
        }
    }

    if (pickDest) {
        val newLabel = stringResource(UiR.string.studio_import_new_manga)
        ChoiceSheet<Manga?>(
            stringResource(UiR.string.studio_import_destination), listOf<Manga?>(null) + mangas, dest,
            render = { it?.title ?: newLabel }, onPick = vm::pickDestination, onDismiss = { pickDest = false },
        )
    }
    if (pickSrc) ChoiceSheet(stringResource(UiR.string.lang_source), Lang.sourceChoices, newManga.srcLang, { it.uiName() }, onPick = { vm.newManga.value = newManga.copy(srcLang = it) }, onDismiss = { pickSrc = false })
    if (pickTgt) ChoiceSheet(stringResource(UiR.string.lang_target), Lang.targetChoices, newManga.tgtLang, { it.uiName() }, onPick = { vm.newManga.value = newManga.copy(tgtLang = it) }, onDismiss = { pickTgt = false })
}

@Composable
private fun StagedTile(p: StagedPage, vm: ImportViewModel, number: Int, enabled: Boolean) {
    Column {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).border(1.dp, Tokens.Border, RoundedCornerShape(10.dp))) {
            PageThumb(vm.file(p), Modifier.matchParentSize())
            Text(
                number.toString(), fontFamily = Jakarta, fontWeight = FontWeight.W800, fontSize = 11.sp, color = Tokens.Card,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Tokens.Ink).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            // The circle stays 28 dp so it does not cover the page it sits on; the target around it is 48 dp.
            if (enabled) Box(
                Modifier.align(Alignment.TopEnd).size(48.dp).clickable { vm.remove(p) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(Tokens.Card.copy(alpha = 0.92f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(UiR.string.cd_remove), tint = Tokens.Ink, modifier = Modifier.size(15.dp))
                }
            }
        }
        Text(
            p.name.substringAfterLast('/'), style = MaterialTheme.typography.labelSmall, color = Tokens.MutedText, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        )
    }
}

/** A pack of several series: the switch, and the manga it will make with their chapter and page counts. */
@Composable
private fun SeriesSplit(series: List<SeriesGroup>, on: Boolean, onChange: (Boolean) -> Unit) {
    TokenCard {
        ToggleCardRow(stringResource(UiR.string.studio_import_series), on, secondary = numberedString(UiR.string.studio_import_series_note, series.size), onChange = onChange)
        if (on) series.forEach { s ->
            CardDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.title, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink, modifier = Modifier.weight(1f))
                Text(
                    numberedPlural(UiR.plurals.studio_chapters, s.chapters.size, s.chapters.size) + " · " +
                        numberedPlural(UiR.plurals.studio_pages, s.pages, s.pages),
                    fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft,
                )
            }
        }
    }
    Spacer(Modifier.height(10.dp))
}

/** An archive with one folder per chapter: the switch, and the chapters it will make. */
@Composable
private fun FolderSplit(folders: List<FolderChapter>, split: Boolean, onSplit: (Boolean) -> Unit) {
    TokenCard {
        ToggleCardRow(stringResource(UiR.string.studio_import_split), split, secondary = numberedString(UiR.string.studio_import_split_note, folders.size), onChange = onSplit)
        if (split) folders.forEach { f ->
            CardDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    f.number.takeIf { it.isNotEmpty() }?.let { stringResource(UiR.string.studio_chapter_label, it) + (if (f.title.isNotEmpty()) " · " + f.title else "") }
                        ?: f.folder.substringAfterLast('/'),
                    fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp, color = Tokens.Ink, modifier = Modifier.weight(1f),
                )
                Text(numberedPlural(UiR.plurals.studio_pages, f.pages, f.pages), fontFamily = Jakarta, fontSize = 12.5.sp, color = Tokens.InkSoft)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
}
