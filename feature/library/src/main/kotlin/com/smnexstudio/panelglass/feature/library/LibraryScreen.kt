package com.smnexstudio.panelglass.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.uiName
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.model.WebUrl
import com.smnexstudio.panelglass.core.ui.CardDivider
import com.smnexstudio.panelglass.core.ui.ChoiceSheet
import com.smnexstudio.panelglass.core.ui.DashedRow
import com.smnexstudio.panelglass.core.ui.IconTile
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.core.ui.headingFont
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.SearchField
import com.smnexstudio.panelglass.core.ui.SectionLabel
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.ToggleCardRow
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.ValueRow

import com.smnexstudio.panelglass.core.ui.LocalAppTheme
import com.smnexstudio.panelglass.core.ui.PrivateWindowSession
import com.smnexstudio.panelglass.core.ui.PrivateWindowStatus
import com.smnexstudio.panelglass.core.ui.PanelCard
import com.smnexstudio.panelglass.core.ui.SkeletonCard
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.core.ui.numberedString
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpen: (url: String) -> Unit,
    /** A saved site, after its languages were confirmed: the reader keeps that site's settings. */
    onOpenSite: (Site) -> Unit,
    /** The private window, opened from the field or its button: it keeps nothing and is dark on purpose. */
    onOpenPrivate: (url: String) -> Unit = {},
    /** Closing a parked session from here wipes it at once, with no question: the caller owns the wipe. */
    onClosePrivate: () -> Unit = {},
    vm: LibraryViewModel = hiltViewModel(),
) {
    val sites by vm.siteList.collectAsStateWithLifecycle()
    val loading by vm.loadingSites.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    // The private window is a reader route, so its progress comes from the one place both screens can see.
    val privatePhase by PrivateWindowStatus.phase.collectAsStateWithLifecycle()
    // A private session he stepped out of: it keeps its page, and this is the way back in until he closes it.
    val parkedPrivate by PrivateWindowSession.parkedUrl.collectAsStateWithLifecycle()
    val theme = LocalAppTheme.current
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var configuring by remember { mutableStateOf<Site?>(null) }
    var opening by remember { mutableStateOf<Site?>(null) }

    // A keyboard's own suggestion leaves a space behind the word, and a space was part of what the list was matched
    // against: the field showed a site the list below said did not exist. The space is not part of the search.
    val needle = query.trim()
    val filtered = if (needle.isEmpty()) sites else sites.filter { it.name.contains(needle, true) || it.host.contains(needle, true) }
    val pinned = filtered.filter { it.pinned }
    val rest = filtered.filter { !it.pinned }

    Column(Modifier.fillMaxSize().themeBackground(theme)) {
        when (theme.light) {
            com.smnexstudio.panelglass.core.model.AppTheme.PAPER_INK -> {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(com.smnexstudio.panelglass.core.ui.R.drawable.ic_panelglass_logo),
                        contentDescription = stringResource(UiR.string.cd_logo),
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            "Panelglass",
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                            fontWeight = FontWeight.W800,
                            fontSize = 26.sp,
                            color = Tokens.Ink,
                        )
                        Text(
                            stringResource(UiR.string.library_subtitle),
                            fontFamily = Jakarta,
                            fontSize = 13.sp,
                            color = Tokens.MutedText,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(com.smnexstudio.panelglass.core.ui.R.drawable.ic_panelglass_logo),
                        contentDescription = stringResource(UiR.string.cd_logo),
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Panelglass",
                        fontFamily = headingFont(),
                        fontWeight = FontWeight.W800,
                        fontSize = 22.sp,
                        color = Tokens.Ink,
                    )
                }
            }
        }
        // One private window at a time, whichever way it is opened. A session he stepped out of is the page the next
        // private window opens on - the field's button, the marker row and the keyboard's Go all make that same trip -
        // so nothing typed here can quietly start a second window over a page he is still holding. A fresh window
        // starts once the parked one is closed.
        val parked = parkedPrivate
        // A link opens as a link; anything else is a name, and a name is not an address, so it goes to a browser that
        // searches for it. Both end up in the private window.
        val openInPrivate = {
            when {
                parked != null -> onOpenPrivate(parked)
                query.isBlank() -> onOpenPrivate(SEARCH_HOME)
                looksLikeUrl(query) -> onOpenPrivate(query.trim())
                else -> onOpenPrivate(searchUrl(query))
            }
        }
        parked?.let { url -> PrivateReturnMarker(onClick = { onOpenPrivate(url) }, onClose = onClosePrivate) }
        SearchField(
            value = query, onValueChange = { query = it }, placeholder = stringResource(UiR.string.library_search),
            // A typed address goes to the reader, which is a window of its own and leaves a parked page alone.
            onGo = { if (looksLikeUrl(query)) onOpen(query) else openInPrivate() },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            trailing = { PrivateBrowsingButton(privatePhase, onClick = openInPrivate) },
        )
        if (query.isNotBlank() && !looksLikeUrl(query) && parked == null) Text(
            stringResource(UiR.string.library_search_private_go),
            style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            if (pinned.isNotEmpty()) {
                item { SectionLabel(stringResource(UiR.string.library_pinned), pinned = true) }
                items(pinned, key = { "p" + it.id }) { s ->
                    SiteCard(s, onOpen = { opening = s }, onConfig = { configuring = s }, onPin = { vm.togglePin(s) })
                }
            }
            item { SectionLabel(stringResource(UiR.string.library_all_sites)) }
            item { DashedRow(stringResource(UiR.string.library_add_site_row), onClick = { adding = true }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            items(rest, key = { "a" + it.id }) { s ->
                SiteCard(s, onOpen = { opening = s }, onConfig = { configuring = s }, onPin = { vm.togglePin(s) })
            }
            if (loading) items(4, key = { "skeleton$it" }) { SkeletonCard() }
            else if (sites.isEmpty()) item {
                Text(
                    stringResource(UiR.string.library_empty),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                    modifier = Modifier.padding(16.dp),
                )
            } else if (filtered.isEmpty()) item {
                // Sites are there, none of them matches what he typed. Saying nothing left a heading with an empty
                // list under it, and saying "add your first site" would be about a different screen than this one.
                Text(
                    numberedString(UiR.string.library_no_match, needle),
                    style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }

    if (adding) AddSiteDialog(
        initialUrl = if (looksLikeUrl(query)) query else "",
        defaultSrc = settings.defaultSourceLang,
        defaultTgt = settings.defaultTargetLang,
        onDismiss = { adding = false },
    ) { n, u, src, tgt ->
        // Only a pair that differs from Settings is pinned to the site; otherwise it follows Settings.
        vm.add(n, u, src.takeIf { it != settings.defaultSourceLang }, tgt.takeIf { it != settings.defaultTargetLang })
        adding = false
        // The list the new site lands in is the one the search filtered: a site whose name and host do not contain what
        // he typed was saved and then not shown, under a line saying no site matched. The search starts over.
        query = ""
    }

    opening?.let { site ->
        OpenSiteDialog(
            site = site,
            initialSrc = site.sourceLang ?: settings.defaultSourceLang,
            initialTgt = site.targetLang ?: settings.defaultTargetLang,
            onDismiss = { opening = null },
        ) { src, tgt ->
            opening = null
            vm.openWith(site, src, tgt) { onOpenSite(site) }
        }
    }

    configuring?.let { site ->
        ModalBottomSheet(onDismissRequest = { configuring = null }, containerColor = Tokens.Card) {
            SiteConfigSheet(
                site = site,
                defaultSrc = settings.defaultSourceLang,
                defaultTgt = settings.defaultTargetLang,
                onSave = { vm.update(it); configuring = null },
                onDelete = { vm.delete(site); configuring = null },
            )
        }
    }
}

/**
 * Whether [s] is an address this app can open: https, or something that upgrades to it, with a host in it.
 *
 * The host is the part everything else is built on - the name a new site is given, the host its glossary and its
 * standing "always allow" answer are filed under, and whether the reader can match a page to a saved site - so an
 * address without one (`https:///series`, pasted by accident) is not an address here. One rule, asked by the field, the
 * Go key and the site sheet alike.
 */
internal fun looksLikeUrl(s: String) = WebUrl.https(s)?.let { Site.hostOf(it).isNotEmpty() } == true

/** Where the private window opens when the field is empty: a search engine's front page, not a blank page. */
internal const val SEARCH_HOME = "https://www.google.com/"

/** A typed name, turned into the search that finds it. The name itself is never stored: the window keeps nothing. */
internal fun searchUrl(query: String) =
    SEARCH_HOME + "search?q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")

/** Theme-styled site row/card. */
@Composable
/**
 * One site, with the two things that can be done to it besides opening it.
 *
 * [onConfig] is on the card's own menu button and on a long press: the sheet behind it holds the site's languages, its
 * engine and the way to delete it, and a long press is not something a screen ever says out loud. The button is the
 * discoverable door to the same sheet; the long press stays, because it is already in the fingers of whoever found it.
 */
private fun SiteCard(site: Site, onOpen: () -> Unit, onConfig: () -> Unit, onPin: () -> Unit) {
    val theme = LocalAppTheme.current
    PanelCard(onClick = onOpen, onLongClick = onConfig) {
        IconTile(site.name, size = 44, radius = 12)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                site.name,
                fontFamily = if (theme.light == AppTheme.PAPER_INK) androidx.compose.ui.text.font.FontFamily.Serif else Jakarta,
                fontWeight = FontWeight.W700,
                fontSize = 15.sp,
                color = Tokens.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                site.host,
                fontFamily = Jakarta,
                fontWeight = FontWeight.W500,
                fontSize = 12.5.sp,
                color = Tokens.InkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (theme.light == com.smnexstudio.panelglass.core.model.AppTheme.PAPER_INK && site.pinned) {
            Box(
                Modifier
                    .padding(end = 4.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Tokens.Yellow),
            )
        }
        IconButton(onClick = onPin, modifier = Modifier.size(40.dp)) {
            Icon(
                if (site.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                contentDescription = stringResource(if (site.pinned) UiR.string.cd_unpin else UiR.string.cd_pin),
                modifier = Modifier.size(20.dp),
                tint = if (site.pinned) {
                    if (theme.light == AppTheme.PAPER_INK) Tokens.Yellow else Tokens.Orange
                } else Tokens.InkFaint,
            )
        }
        IconButton(onClick = onConfig, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(UiR.string.cd_site_settings), tint = Tokens.InkSoft)
        }
    }
}

/** Kept for History, which shows the host's initial next to each visit. */
@Composable
fun InitialsTile(name: String, size: Int = 36) = IconTile(name, size = size, radius = 10)

@Composable
private fun AddSiteDialog(
    initialUrl: String,
    defaultSrc: Lang,
    defaultTgt: Lang,
    onDismiss: () -> Unit,
    onAdd: (String, String, Lang, Lang) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(initialUrl) }
    var src by remember { mutableStateOf(defaultSrc) }
    var tgt by remember { mutableStateOf(defaultTgt) }
    var pickSrc by remember { mutableStateOf(false) }
    var pickTgt by remember { mutableStateOf(false) }

    StickerDialog(onDismiss) {
        Text(stringResource(UiR.string.site_add_title), fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink)
        Spacer(Modifier.height(14.dp))
        TokenField(url, { url = it }, stringResource(UiR.string.site_url))
        Spacer(Modifier.height(8.dp))
        TokenField(name, { name = it }, stringResource(UiR.string.site_name_optional))
        Spacer(Modifier.height(10.dp))
        SectionLabel(stringResource(UiR.string.section_translation), Modifier.padding(bottom = 4.dp), inset = 0.dp)
        TokenCard {
            ValueRow(stringResource(UiR.string.lang_translate_from), src.uiName(), onClick = { pickSrc = true })
            CardDivider()
            ValueRow(stringResource(UiR.string.lang_translate_to), tgt.uiName(), onClick = { pickTgt = true })
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
            Spacer(Modifier.width(8.dp))
            PrimaryPill(stringResource(UiR.string.action_add).uppercase(), enabled = looksLikeUrl(url), letterSpaced = true, onClick = { onAdd(name, url, src, tgt) })
        }
    }

    if (pickSrc) ChoiceSheet(stringResource(UiR.string.lang_source), Lang.sourceChoices, src, { it.uiName() }, onPick = { src = it }, onDismiss = { pickSrc = false })
    if (pickTgt) ChoiceSheet(stringResource(UiR.string.lang_target), Lang.targetChoices, tgt, { it.uiName() }, onPick = { tgt = it }, onDismiss = { pickTgt = false })
}

/** Asked on every site tap: the languages to read in, preset to the site's saved pair or the Settings defaults. */
@Composable
private fun OpenSiteDialog(
    site: Site,
    initialSrc: Lang,
    initialTgt: Lang,
    onDismiss: () -> Unit,
    onRead: (Lang, Lang) -> Unit,
) {
    var src by remember(site) { mutableStateOf(initialSrc) }
    var tgt by remember(site) { mutableStateOf(initialTgt) }
    var pickSrc by remember { mutableStateOf(false) }
    var pickTgt by remember { mutableStateOf(false) }

    StickerDialog(onDismiss) {
        Text(site.name, fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(site.host, fontFamily = headingFont(), fontSize = 12.5.sp, color = Tokens.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        SectionLabel(stringResource(UiR.string.site_read_in), Modifier.padding(bottom = 4.dp), inset = 0.dp)
        TokenCard {
            ValueRow(stringResource(UiR.string.lang_translate_from), src.uiName(), onClick = { pickSrc = true })
            CardDivider()
            ValueRow(stringResource(UiR.string.lang_translate_to), tgt.uiName(), onClick = { pickTgt = true })
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft, onDismiss)
            Spacer(Modifier.width(8.dp))
            PrimaryPill(stringResource(UiR.string.site_read).uppercase(), letterSpaced = true, onClick = { onRead(src, tgt) })
        }
    }

    if (pickSrc) ChoiceSheet(stringResource(UiR.string.lang_source), Lang.sourceChoices, src, { it.uiName() }, onPick = { src = it }, onDismiss = { pickSrc = false })
    if (pickTgt) ChoiceSheet(stringResource(UiR.string.lang_target), Lang.targetChoices, tgt, { it.uiName() }, onPick = { tgt = it }, onDismiss = { pickTgt = false })
}

@Composable
private fun TokenField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Tokens.Ink, unfocusedBorderColor = Tokens.Border, focusedTextColor = Tokens.Ink, unfocusedTextColor = Tokens.Ink,
            cursorColor = Tokens.Ink, focusedLabelColor = Tokens.InkSoft, unfocusedLabelColor = Tokens.MutedText,
        ),
    )
}

/** Per-site settings: name, url, translation languages, ad-block. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SiteConfigSheet(
    site: Site,
    defaultSrc: Lang,
    defaultTgt: Lang,
    onSave: (Site) -> Unit,
    onDelete: () -> Unit,
) {
    var draft by remember(site) { mutableStateOf(site) }
    var name by remember(site) { mutableStateOf(site.name) }
    var url by remember(site) { mutableStateOf(site.url) }
    var pickSrc by remember { mutableStateOf(false) }
    var pickTgt by remember { mutableStateOf(false) }
    // Delete sits one tap from Save and takes the site's glossary and its notes with it, which nothing brings back, so
    // it asks first. The question is here rather than at the button's call site because this is the only sheet that
    // can delete a site.
    var confirmingDelete by remember(site) { mutableStateOf(false) }

    val srcDisplay = draft.sourceLang?.uiName() ?: stringResource(UiR.string.lang_default, defaultSrc.uiName())
    val tgtDisplay = draft.targetLang?.uiName() ?: stringResource(UiR.string.lang_default, defaultTgt.uiName())

    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Text(site.name, style = MaterialTheme.typography.titleLarge, color = Tokens.Ink)
        Text(site.host, style = MaterialTheme.typography.bodySmall, color = Tokens.InkSoft)
        Spacer(Modifier.height(12.dp))
        TokenField(name, { name = it }, stringResource(UiR.string.site_name))
        Spacer(Modifier.height(8.dp))
        TokenField(url, { url = it }, stringResource(UiR.string.site_url))
        SectionLabel(stringResource(UiR.string.section_translation), inset = 0.dp)
        TokenCard {
            ValueRow(stringResource(UiR.string.lang_translate_from), srcDisplay, onClick = { pickSrc = true })
            CardDivider()
            ValueRow(stringResource(UiR.string.lang_translate_to), tgtDisplay, onClick = { pickTgt = true })
        }
        SectionLabel(stringResource(UiR.string.section_browsing), inset = 0.dp)
        TokenCard {
            ToggleCardRow(stringResource(UiR.string.site_pin_to_top), draft.pinned) { draft = draft.copy(pinned = it) }
            CardDivider()
            ToggleCardRow(stringResource(UiR.string.block_ads), draft.adBlockEnabled) { draft = draft.copy(adBlockEnabled = it) }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(UiR.string.action_delete), Tokens.Error) { confirmingDelete = true }
            Spacer(Modifier.width(8.dp))
            // The same rule the add dialog uses: an address that is not one cannot be saved. It used to be dropped
            // quietly - the sheet closed, the old address stayed, and nothing said the edit had not happened.
            PrimaryPill(
                stringResource(UiR.string.action_save).uppercase(), enabled = looksLikeUrl(url), letterSpaced = true,
                onClick = { onSave(draft.copy(name = name.trim().ifEmpty { site.name }, url = WebUrl.https(url) ?: site.url)) },
            )
        }
    }

    // The delete's own question. Its title and both buttons are the app's existing, already translated words: the only
    // new sentence is the body, which says what actually goes (the names, the notes, the terms) and that it cannot be
    // undone. Nothing is deleted until the confirm here, so the sheet's own Delete button costs nothing on its own.
    if (confirmingDelete) StickerDialog({ confirmingDelete = false }) {
        Text(
            numberedString(UiR.string.settings_studio_delete_title, site.name),
            fontFamily = headingFont(), fontWeight = FontWeight.W800, fontSize = 20.sp, color = Tokens.Ink,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(UiR.string.site_delete_confirm),
            style = MaterialTheme.typography.bodyMedium, color = Tokens.InkSoft,
        )
        Spacer(Modifier.height(16.dp))
        // Two answers that must both stay readable, so they wrap instead of competing for one line: in a plain Row the
        // destructive one is measured into whatever Cancel leaves, which in Arabic at 320 dp with a large font is
        // nothing - the same reason the private window's exit question uses a FlowRow.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft) { confirmingDelete = false }
            PrimaryPill(
                stringResource(UiR.string.action_delete).uppercase(), letterSpaced = true,
                onClick = { confirmingDelete = false; onDelete() },
            )
        }
    }

    // A pick equal to Settings' default is stored as "no override", which is the rule opening a site already follows
    // ([LibraryViewModel.openWith]). Written as a preference instead, the site would be frozen to today's default - later
    // changes in Settings would stop reaching it - and this sheet would never say "Default" again for that site.
    if (pickSrc) ChoiceSheet(
        stringResource(UiR.string.lang_source), Lang.sourceChoices, draft.sourceLang ?: defaultSrc, { it.uiName() },
        onPick = { picked -> draft = draft.copy(sourceLang = picked.takeIf { it != defaultSrc }) },
        onDismiss = { pickSrc = false },
    )
    if (pickTgt) ChoiceSheet(
        stringResource(UiR.string.lang_target), Lang.targetChoices, draft.targetLang ?: defaultTgt, { it.uiName() },
        onPick = { picked -> draft = draft.copy(targetLang = picked.takeIf { it != defaultTgt }) },
        onDismiss = { pickTgt = false },
    )
}
