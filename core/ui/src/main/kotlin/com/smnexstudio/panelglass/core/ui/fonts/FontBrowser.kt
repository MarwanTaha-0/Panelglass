package com.smnexstudio.panelglass.core.ui.fonts

import com.smnexstudio.panelglass.core.ui.numberedPlural
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.verticalScrollbar
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.CatalogueFontDownload
import com.smnexstudio.panelglass.core.model.CatalogueFontState
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.render.FontEntry
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.uiName
import com.smnexstudio.panelglass.core.ui.westernFileSize
import com.smnexstudio.panelglass.core.ui.numberedString
import kotlinx.coroutines.flow.StateFlow
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * What the font browser needs from the screen: the favourites (ordered) and a way to star one, a key that changes when
 * the user's fonts change (so the lists are read again), and the way to the My fonts screen.
 */
class FontChoices(
    val favourites: List<String>,
    val userFontsKey: Any?,
    val onFavourite: (String) -> Unit,
    val onManage: () -> Unit,
)

/**
 * The app supplies one live repository to every picker, without a dependency from UI to data.
 *
 * [metered] and [wifiOnly] answer what a transfer started here would do: on mobile data with "download over Wi-Fi only"
 * on, it waits for Wi-Fi like a model or a language pack, so the row says what it is waiting for and offers [downloadNow]
 * instead of a button that looks dead. With the switch off a font goes over any connection, and the row says that before
 * the tap rather than after the bill. The picker cannot ask the network itself.
 */
class FontDownloads(
    val state: StateFlow<Map<String, CatalogueFontState>>,
    val download: (CatalogueFontDownload, String, String) -> Unit,
    val downloadNow: (CatalogueFontDownload, String, String) -> Unit,
    val delete: (CatalogueFontDownload) -> Unit,
    val metered: () -> Boolean = { false },
    val wifiOnly: () -> Boolean = { true },
)

val LocalFontDownloads = staticCompositionLocalOf<FontDownloads?> { null }

private enum class FontFilter { ALL, DIALOGUE, SFX, CAPTION, FAVOURITES, MINE }

/** A font's name in the UI: the phone's own fonts are named in the UI language. */
@Composable
fun fontName(f: FontEntry): String = when (f.id) {
    "${FontEntry.SYS}sans" -> stringResource(UiR.string.studio_font_sans)
    "${FontEntry.SYS}serif" -> stringResource(UiR.string.studio_font_serif)
    else -> f.name
}

@Composable
fun scriptName(script: String): String = stringResource(
    when (script) {
        "vietnamese" -> UiR.string.script_vietnamese
        "cyrillic" -> UiR.string.script_cyrillic
        "ja" -> UiR.string.script_ja
        "ko" -> UiR.string.script_ko
        "zh-hans" -> UiR.string.script_zh_hans
        "zh-hant" -> UiR.string.script_zh_hant
        "thai" -> UiR.string.script_thai
        "arabic" -> UiR.string.script_arabic
        "devanagari" -> UiR.string.script_devanagari
        else -> UiR.string.script_latin
    },
)

@Composable
fun roleName(r: FontRole): String = stringResource(
    when (r) {
        FontRole.DIALOGUE -> UiR.string.studio_role_dialogue
        FontRole.SFX -> UiR.string.studio_role_sfx
        FontRole.CAPTION -> UiR.string.studio_role_caption
    },
)

/** The font drawn as Compose text, following the same availability rules as page lettering. */
@Composable
fun fontFamilyOf(id: String?, tgt: Lang, role: FontRole = FontRole.DIALOGUE): FontFamily {
    val transfers = LocalFontDownloads.current?.state?.collectAsState()?.value
    val local by StudioFonts.userEntries.collectAsState()
    return remember(id, tgt, role, id?.let { transfers?.get(it) }, local) {
        runCatching { FontFamily(androidx.compose.ui.text.font.Typeface(StudioFonts.typeface(id, tgt, bold = false, italic = false, role = role))) }
            .getOrDefault(FontFamily.Default)
    }
}

/** The saved font, Auto, or a visible fallback notice when the saved face cannot be drawn. */
@Composable
fun FontField(fontId: String?, tgt: Lang, role: FontRole, onClick: () -> Unit) {
    val transfers = LocalFontDownloads.current?.state?.collectAsState()?.value
    val local by StudioFonts.userEntries.collectAsState()
    val entry = remember(fontId, tgt, role, fontId?.let { transfers?.get(it) }, local) {
        StudioFonts.entry(fontId)?.takeIf { StudioFonts.resolveFace(it.id, tgt, false, false, role).entry.id == it.id }
    }
    val default = StudioFonts.entryFor(null, tgt, role)
    val label = when {
        fontId == null -> stringResource(UiR.string.studio_color_auto) + " · " + (default?.let { fontName(it) } ?: "")
        entry == null -> stringResource(UiR.string.studio_font_removed, default?.let { fontName(it) } ?: "")
        else -> fontName(entry)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, Tokens.Border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label, fontFamily = fontFamilyOf(entry?.id, tgt, role), fontSize = 16.sp, color = if (fontId != null && entry == null) Tokens.Error else Tokens.Ink,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Filled.ArrowDropDown, null, tint = Tokens.InkSoft)
    }
}

/**
 * Every font, searchable (name, tags, role, script names; case and accents ignored), filtered by role, favourites or
 * the user's own, and by default only those that draw [tgt]'s script. Favourites come first, then the user's fonts,
 * then the core set by role, then the phone's own. Each row shows its name and a sample line in its face; the star
 * adds or removes a favourite, a long press shows the font's details. A tap applies it at once (the page shows it).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FontBrowser(
    fontId: String?, tgt: Lang, role: FontRole, choices: FontChoices,
    onFont: (String?) -> Unit, onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(if (role == FontRole.SFX) FontFilter.SFX else FontFilter.ALL) }
    var fitsOnly by remember { mutableStateOf(true) }
    var details by remember { mutableStateOf<FontEntry?>(null) }
    var findMore by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<FontEntry?>(null) }
    val library = LocalFontDownloads.current
    val states = library?.state?.collectAsState()?.value.orEmpty()
    val local by StudioFonts.userEntries.collectAsState()
    val context = LocalContext.current
    val downloadLabel = stringResource(UiR.string.action_download)
    val focus = remember { FocusRequester() }

    val roleNames = FontRole.entries.associateWith { roleName(it) }
    val scriptNames = StudioFonts.SCRIPTS.associateWith { scriptName(it) }
    val catalogue = StudioFonts.bundled
    val all = local + catalogue + StudioFonts.system
    val names = all.associate { it.id to fontName(it) }
    val localMatches = remember(catalogue, local) { StudioFonts.localMatches(catalogue, local) }
    val shown = all.filter { f ->
        (!fitsOnly || StudioFonts.fits(f, tgt)) &&
            when (filter) {
                FontFilter.ALL -> true
                // A family may suit two roles (Amiri letters captions and balloons), so the tabs ask what it suits
                // rather than what its one role is: a shared family appears under both, which is what the catalogue means.
                FontFilter.DIALOGUE -> f.suits(FontRole.DIALOGUE)
                FontFilter.SFX -> f.suits(FontRole.SFX)
                FontFilter.CAPTION -> f.suits(FontRole.CAPTION)
                FontFilter.FAVOURITES -> f.id in choices.favourites
                FontFilter.MINE -> f.isUser
            } &&
            StudioFonts.matches(query, names[f.id].orEmpty(), f.tags.joinToString(" "), roleNames.getValue(f.role), f.scripts.joinToString(" ") { scriptNames[it].orEmpty() })
    }.sortedWith(
        compareBy<FontEntry>(
            { if (it.id in choices.favourites) 0 else 1 },
            { if (it.id in choices.favourites) choices.favourites.indexOf(it.id) else 0 },
            { if (it.isUser) 0 else if (it.isSystem) 2 else 1 },
            { it.role.ordinal },
        ),
    )

    // Search, filters and Add stay put; only the list scrolls, a few fonts at a time (more on a wider screen), so a
    // long list never pushes "Add your own font" out of reach.
    val width = LocalConfiguration.current.screenWidthDp
    val visibleRows = when {
        width >= 840 -> 7
        width >= 600 -> 5
        else -> 4
    }
    // A whole number of rows, measured rather than assumed. A row that carries the family's own sample line and the
    // mobile-data line is taller than one that carries neither, and a viewport sized for the shorter row sliced the last
    // row in it through the middle. The tallest row drawn sets the height of every row, so the viewport is a whole number
    // of equal rows and the last one is never cut; the height only ever grows, so this settles in a pass or two.
    var rowPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val rowHeight = with(density) { maxOf(rowPx, FONT_ROW.roundToPx()).toDp() }
    val list = rememberLazyListState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(UiR.string.cd_back), tint = Tokens.Ink)
            }
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(50)).border(1.5.dp, Tokens.Ink, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null, tint = Tokens.InkSoft, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(UiR.string.studio_font_search), color = Tokens.MutedText, fontSize = 15.sp)
                    BasicTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        textStyle = TextStyle(color = Tokens.Ink, fontSize = 15.sp), cursorBrush = SolidColor(Tokens.Ink),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
            val labels = mapOf(
                FontFilter.ALL to stringResource(UiR.string.studio_font_filter_all),
                FontFilter.DIALOGUE to roleNames.getValue(FontRole.DIALOGUE),
                FontFilter.SFX to roleNames.getValue(FontRole.SFX),
                FontFilter.CAPTION to roleNames.getValue(FontRole.CAPTION),
                FontFilter.FAVOURITES to stringResource(UiR.string.studio_font_filter_favourites),
                FontFilter.MINE to stringResource(UiR.string.studio_my_fonts),
            )
            FontFilter.entries.forEach { f -> FilterChip(labels.getValue(f), filter == f) { filter = f } }
            // "Fits Japanese" is a switch, not one of the filters: it narrows whichever filter is on.
            FilterChip(stringResource(UiR.string.studio_font_fits, tgt.uiName()), fitsOnly, outlined = true) { fitsOnly = !fitsOnly }
        }
        Text(
            numberedPlural(UiR.plurals.studio_font_count, shown.size, shown.size), fontFamily = Jakarta, fontSize = 12.sp,
            color = Tokens.InkSoft, modifier = Modifier.padding(bottom = 4.dp),
        )
        LazyColumn(
            Modifier.fillMaxWidth().height(rowHeight * visibleRows).verticalScrollbar(list), state = list,
            // Room under the last row, so scrolling to the end never leaves a row tucked against the footer.
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            if (query.isEmpty() && filter == FontFilter.ALL) item(key = "auto") {
                FontRow(
                    stringResource(UiR.string.studio_color_auto), fontFamilyOf(null, tgt, role), StudioFonts.sample(tgt, role),
                    selected = fontId == null, fits = true, starred = null, onStar = {},
                    onClick = { onFont(null); onBack() }, onLong = null,
                    note = StudioFonts.entryFor(null, tgt, role)?.let { fontName(it) },
                    height = rowHeight, onHeight = { if (it > rowPx) rowPx = it },
                )
            }
            items(shown, key = { it.id }) { f ->
                val download = f.download
                val usable = StudioFonts.canLetter(f)
                val state = if (download == null) null else states[f.id]
                    ?: if (usable) CatalogueFontState.Ready else CatalogueFontState.Missing
                val existing = localMatches[f.id]?.takeIf { StudioFonts.canLetter(it) && !StudioFonts.isBroken(it.id) }
                val ready = existing ?: f.takeIf { usable && state !is CatalogueFontState.Downloading && !StudioFonts.isBroken(it.id) }
                val name = names.getValue(f.id)
                val start: () -> Unit = { if (download != null) library?.download?.invoke(download, name, downloadLabel) }
                val waiting = state == CatalogueFontState.WaitingForWifi
                val action: (() -> Unit)? = when (state) {
                    CatalogueFontState.Missing, CatalogueFontState.Failed -> if (library != null && existing == null) start else null
                    CatalogueFontState.Ready -> if (library != null) ({ deleting = f }) else null
                    // A waiting transfer has nothing to press on this side: the row's own line offers to start it now.
                    else -> null
                }
                val useMobileData: (() -> Unit)? =
                    if (waiting && download != null && library != null) ({ library.downloadNow(download, name, downloadLabel) }) else null
                val rowClick: (() -> Unit)? = when {
                    ready != null -> ({
                        // Recheck what's actually drawn: a delete or a build failure cannot select a fallback by accident.
                        if (StudioFonts.resolveFace(ready.id, tgt, false, false, role).entry.id == ready.id) {
                            onFont(ready.id); onBack()
                        } else if (download != null && !StudioFonts.canLetter(f)) start()
                    })
                    state == CatalogueFontState.Missing || state == CatalogueFontState.Failed -> if (library != null) start else null
                    else -> null
                }
                val preview = remember(f.id, role) { StudioFonts.previewFace(f.id, role) }
                val family = if (ready != null) fontFamilyOf(ready.id, tgt, role) else
                    preview?.let { FontFamily(androidx.compose.ui.text.font.Typeface(it)) } ?: Jakarta
                val progress = (state as? CatalogueFontState.Downloading)?.takeIf { ready == null }
                val missing = ready == null && state == CatalogueFontState.Missing && download != null
                val sample = when {
                    // The model row uses the same on-device status. The font name has its own line here so longer
                    // family names and their status remain readable on narrow phones.
                    missing && download != null -> stringResource(UiR.string.model_missing, "", westernFileSize(context, download.size)).trim(' ', '·')
                    ready != null -> StudioFonts.sample(tgt, role)
                    progress != null -> if (progress.bytes > 0 && progress.total > 0) numberedString(
                        UiR.string.set_engine_local_downloading, ((100 * progress.bytes / progress.total).coerceIn(0, 100)).toInt(),
                    ) else stringResource(UiR.string.pack_downloading)
                    state == CatalogueFontState.Failed -> stringResource(UiR.string.download_failed)
                    waiting -> stringResource(UiR.string.download_waiting_wifi)
                    !usable || StudioFonts.isBroken(f.id) -> stringResource(UiR.string.studio_font_unusable)
                    else -> roleNames.getValue(f.role)
                }
                val fits = StudioFonts.fits(ready ?: f, tgt)
                // A download this row offers, on a connection that is his data: said before the tap, not after the bill.
                // Only when the Wi-Fi-only switch lets it use that connection; with the switch on the row waits instead,
                // and a row that waits is not a row that spends his data.
                val usesData = download != null && ready == null &&
                    (state == CatalogueFontState.Missing || state == CatalogueFontState.Failed) &&
                    library?.metered?.invoke() == true && library?.wifiOnly?.invoke() == false
                FontRow(
                    name, if (ready != null) family else Jakarta, sample, selected = (ready?.id ?: f.id) == StudioFonts.find(fontId)?.id,
                    fits = fits, starred = f.id in choices.favourites, onStar = { choices.onFavourite(f.id) },
                    onClick = rowClick, onLong = { details = f },
                    note = when {
                        existing != null -> stringResource(UiR.string.studio_font_already_local)
                        ready == null -> null
                        fits -> roleNames.getValue(f.role)
                        else -> stringResource(UiR.string.studio_font_no_script, scriptName(StudioFonts.scriptOf(tgt)))
                    },
                    progress = progress, action = action, actionState = state,
                    preview = if (ready == null && preview != null) StudioFonts.sample(tgt, role) to family else null,
                    usesData = usesData, onUseMobileData = useMobileData,
                    height = rowHeight, onHeight = { if (it > rowPx) rowPx = it },
                )
            }
            if (shown.isEmpty()) item(key = "none") {
                Text(
                    stringResource(UiR.string.studio_font_no_match), color = Tokens.InkSoft, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 10.dp),
                )
            }
        }
        Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).dashedBorder(Tokens.YellowDeep, 14.dp)
                    .clickable(onClick = choices.onManage).padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, null, tint = Tokens.Ink, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(UiR.string.studio_add_own_font), fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 14.sp,
                    color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp)) {
                TextAction(stringResource(UiR.string.studio_find_more_fonts), onClick = { findMore = true })
            }
        }
    }
    deleting?.let { f ->
        StickerDialog(onDismiss = { deleting = null }) {
            Text(stringResource(UiR.string.studio_font_delete_title, fontName(f)), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            Row {
                TextAction(stringResource(UiR.string.action_cancel), onClick = { deleting = null })
                TextAction(stringResource(UiR.string.action_delete), onClick = {
                    f.download?.let { library?.delete?.invoke(it) }
                    deleting = null
                })
            }
        }
    }
    details?.let { f -> FontDetails(f, onDismiss = { details = null }) }
    if (findMore) FindMoreFontsSheet(query, tgt, onDismiss = { findMore = false })
}

/** Phones open the font browser as a sheet with room for the list; wider screens show it in the tool panel. */
@Composable
fun fontBrowserInSheet(): Boolean = LocalConfiguration.current.screenWidthDp < 600

/** The font browser in a bottom sheet (phones): the page stays in view above it and shows each font as it is tapped. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FontBrowserSheet(
    fontId: String?, tgt: Lang, role: FontRole, choices: FontChoices, onFont: (String?) -> Unit, onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Tokens.Card, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
            FontBrowser(fontId, tgt, role, choices, onFont, onBack = onDismiss)
        }
    }
}

/**
 * The height a row needs before anything is measured: a name line, the sample line, and - for a family that is not on
 * the phone - the family's own sample drawn in its preview face. A row may need more than this, which is why the list
 * measures the tallest row it draws instead of trusting this number.
 */
private val FONT_ROW = 78.dp

@Composable
private fun FilterChip(text: String, on: Boolean, outlined: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        text, fontFamily = Jakarta, fontWeight = FontWeight.W600, fontSize = 13.sp, color = if (on) Tokens.Card else Tokens.Ink,
        modifier = Modifier.padding(end = 6.dp).clip(shape)
            .background(if (on) Tokens.Ink else if (outlined) Color.Transparent else Tokens.Ink.copy(alpha = 0.06f))
            .then(if (outlined && !on) Modifier.border(1.dp, Tokens.Border, shape) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** A dashed rounded outline, like the "add" rows elsewhere in the app. */
private fun Modifier.dashedBorder(color: Color, radius: Dp): Modifier = drawBehind {
    val r = radius.toPx()
    drawRoundRect(
        color, cornerRadius = CornerRadius(r, r),
        style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FontRow(
    name: String, family: FontFamily, sample: String, selected: Boolean, fits: Boolean, starred: Boolean?,
    onStar: () -> Unit, onClick: (() -> Unit)?, onLong: (() -> Unit)?, note: String?,
    progress: CatalogueFontState.Downloading? = null, action: (() -> Unit)? = null,
    actionState: CatalogueFontState? = null, preview: Pair<String, FontFamily>? = null,
    usesData: Boolean = false, onUseMobileData: (() -> Unit)? = null,
    height: Dp = FONT_ROW, onHeight: (Int) -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = height).onSizeChanged { onHeight(it.height) }.clip(RoundedCornerShape(10.dp))
            .background(if (selected) Tokens.Yellow.copy(alpha = 0.35f) else Color.Transparent)
            .then(if (onClick != null || onLong != null) Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLong) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontFamily = family, fontSize = 17.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                note?.let {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        it, fontFamily = Jakarta, fontSize = 11.sp, color = if (fits) Tokens.MutedText else Tokens.ErrorText,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.6f, fill = false),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    sample, fontFamily = if (progress == null) family else Jakarta, fontSize = 14.sp, color = Tokens.InkSoft,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                // A transfer held for Wi-Fi offers the way past it on the same line as the wait: the row keeps the height the
                // list assumes for it, and the wait is stated where the tap is instead of a button that does nothing.
                onUseMobileData?.let { useNow ->
                    Text(" · ", fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.MutedText)
                    Text(
                        stringResource(UiR.string.font_download_now), fontFamily = Jakarta, fontWeight = FontWeight.W700,
                        fontSize = 12.sp, color = Tokens.AccentText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = useNow).padding(horizontal = 2.dp),
                    )
                }
            }
            preview?.let { (line, face) ->
                Text(
                    line, fontFamily = face, fontSize = 14.sp, color = Tokens.InkSoft,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
                )
            }
            if (usesData) {
                Text(
                    stringResource(UiR.string.font_download_uses_data), fontFamily = Jakarta, fontSize = 11.sp,
                    color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
                )
            }
            if (progress != null) {
                val fraction = if (progress.total > 0) (progress.bytes.toFloat() / progress.total).coerceIn(0f, 1f) else 0f
                if (fraction > 0f) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(0.75f).height(3.dp))
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(0.75f).height(3.dp))
            }
        }
        if (action != null) IconButton(onClick = action, modifier = Modifier.size(44.dp)) {
            // The family's name is part of what the button says: a screen reader on this list would otherwise hear the
            // same "Download" on every row, with nothing to say which font it belongs to.
            Icon(
                when (actionState) {
                    CatalogueFontState.Ready -> Icons.Filled.DeleteOutline
                    CatalogueFontState.Failed -> Icons.Filled.Refresh
                    else -> Icons.Filled.Download
                },
                stringResource(
                    if (actionState == CatalogueFontState.Ready) UiR.string.cd_font_delete else UiR.string.cd_font_download,
                    name,
                ),
                tint = Tokens.InkSoft,
            )
        }
        if (starred != null) IconButton(onClick = onStar, modifier = Modifier.size(40.dp)) {
            Icon(
                if (starred) Icons.Filled.Star else Icons.Outlined.StarOutline,
                stringResource(if (starred) UiR.string.studio_font_unfavourite else UiR.string.studio_font_favourite),
                tint = if (starred) Tokens.YellowDeep else Tokens.InkSoft,
            )
        }
    }
}

/** A font's scripts, role, licence and, for the user's own, that it lives only on this phone. */
@Composable
private fun FontDetails(f: FontEntry, onDismiss: () -> Unit) {
    val scriptNames = StudioFonts.SCRIPTS.associateWith { scriptName(it) }
    StickerDialog(onDismiss) {
        Text(fontName(f), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
        Spacer(Modifier.height(8.dp))
        val lines = listOfNotNull(
            stringResource(UiR.string.studio_font_category_line, roleName(f.role)),
            stringResource(UiR.string.studio_font_scripts_line, f.scripts.sortedBy { StudioFonts.SCRIPTS.indexOf(it) }.joinToString(", ") { scriptNames[it].orEmpty() }),
            f.licence.takeIf { it.isNotEmpty() }?.let { stringResource(UiR.string.studio_font_licence_line, it) },
            if (f.isUser) stringResource(UiR.string.studio_font_user_note) else null,
        )
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft, modifier = Modifier.padding(vertical = 2.dp)) }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
            TextAction(stringResource(UiR.string.studio_done), onClick = onDismiss)
        }
    }
}

/**
 * Free fonts worth adding, filtered by [query] and by [tgt]'s script: a tap opens the font's page in the browser,
 * where the user downloads it; they then add it with Add font. The app downloads nothing itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindMoreFontsSheet(query: String, tgt: Lang?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val roleNames = FontRole.entries.associateWith { roleName(it) }
    val scriptNames = StudioFonts.SCRIPTS.associateWith { scriptName(it) }
    val script = tgt?.let { StudioFonts.scriptOf(it) }
    var list = StudioFonts.suggestions.filter { script == null || script in it.scripts }
    list.filter { StudioFonts.matches(query, it.name, it.tags.joinToString(" "), roleNames.getValue(it.role), it.scripts.joinToString(" ") { s -> scriptNames[s].orEmpty() }) }
        .takeIf { it.isNotEmpty() }?.let { list = it }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Tokens.Card) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(UiR.string.studio_find_more_fonts), style = MaterialTheme.typography.titleLarge, color = Tokens.Ink)
            Text(stringResource(UiR.string.studio_find_more_note), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(vertical = 8.dp))
            list.forEach { s ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }.padding(vertical = 10.dp, horizontal = 4.dp),
                ) {
                    Text(s.name, fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 15.sp, color = Tokens.Ink)
                    Text(
                        roleNames.getValue(s.role) + " · " + s.scripts.sortedBy { StudioFonts.SCRIPTS.indexOf(it) }.joinToString(", ") { scriptNames[it].orEmpty() } + " · " + s.licence,
                        fontFamily = Jakarta, fontSize = 12.sp, color = Tokens.InkSoft,
                    )
                }
            }
            Text(stringResource(UiR.string.studio_find_more_commercial), style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft, modifier = Modifier.padding(top = 10.dp))
        }
    }
}
