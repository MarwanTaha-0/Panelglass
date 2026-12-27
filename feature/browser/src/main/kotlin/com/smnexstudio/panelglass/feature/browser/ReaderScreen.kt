package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.ui.languagePair
import com.smnexstudio.panelglass.core.ui.numberedString
import com.smnexstudio.panelglass.core.ui.numberedPlural
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Lang
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import com.smnexstudio.panelglass.core.model.modelMayBeTheCause
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.smnexstudio.panelglass.core.ui.R as UiR
import com.smnexstudio.panelglass.core.ui.uiName
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.ui.zIndex
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.ui.PrimaryPill
import com.smnexstudio.panelglass.core.ui.SeriesMemorySheet
import com.smnexstudio.panelglass.core.ui.StickerDialog
import com.smnexstudio.panelglass.core.ui.TextAction
import com.smnexstudio.panelglass.core.ui.PrivateBack
import com.smnexstudio.panelglass.core.ui.PrivateWindowSession
import com.smnexstudio.panelglass.core.ui.PrivateWindowStatus
import com.smnexstudio.panelglass.core.ui.privateBackAction
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.Jakarta
import com.smnexstudio.panelglass.feature.browser.web.NewWindows

/** The private X is a close control, not a browser-history arrow. */
internal fun readerTopBack(privateWindow: Boolean, goBack: () -> Boolean, askClose: () -> Unit, leave: () -> Unit) {
    if (privateWindow) askClose() else if (!goBack()) leave()
}

@Composable
internal fun BlockedRequestsStrip(count: Int, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            numberedPlural(UiR.plurals.reader_blocked, count, count),
            style = MaterialTheme.typography.labelSmall, color = Tokens.InkFaint,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(UiR.string.cd_dismiss), tint = Tokens.InkFaint, modifier = Modifier.size(14.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@SuppressLint("SetJavaScriptEnabled")
/**
 * The reader's top row: the way out, the address, and the menu.
 *
 * Pulled out of the screen so it can be drawn on its own in a frame: the window's picture has to show the real control
 * that leaves it, not a drawing of one. The menu's items stay with the screen, because they act on the screen's own
 * state; everything the row itself needs is here.
 */
/** The reader's own words for each gate, one line under the bar. */
internal fun prefetchWhyText(why: PrefetchWhy): Int = when (why) {
    PrefetchWhy.IDLE -> UiR.string.prefetch_live_idle
    PrefetchWhy.OFF_IN_SETTINGS -> UiR.string.prefetch_why_off
    PrefetchWhy.NETWORK -> UiR.string.prefetch_why_network
    PrefetchWhy.UNCHECKED -> UiR.string.prefetch_why_unchecked
    PrefetchWhy.REJECTED -> UiR.string.prefetch_why_rejected
    PrefetchWhy.CANNOT_FETCH -> UiR.string.prefetch_why_cannot_fetch
    PrefetchWhy.PREPARING -> UiR.string.prefetch_live_work
    PrefetchWhy.START_TRANSLATION -> UiR.string.prefetch_live_start
    PrefetchWhy.CHECK_PENDING -> UiR.string.prefetch_live_check
    PrefetchWhy.READING_CHAPTER -> UiR.string.prefetch_live_read
    PrefetchWhy.NO_CHAPTER_IMAGES -> UiR.string.prefetch_live_no_images
    PrefetchWhy.NO_CURRENT_IMAGE -> UiR.string.prefetch_live_no_current
    PrefetchWhy.NO_PAGES_LEFT -> UiR.string.prefetch_live_end
    PrefetchWhy.WAITING_FOR_SCROLL -> UiR.string.prefetch_live_wait
    PrefetchWhy.HIDDEN_FAILED -> UiR.string.prefetch_live_hidden_failed
    PrefetchWhy.PAGE_FAILED -> UiR.string.prefetch_live_failed
    PrefetchWhy.READY -> UiR.string.prefetch_live_ready
    PrefetchWhy.QUEUED -> UiR.string.prefetch_live_queued
}

/** Every prepare-ahead state has a localized message. */
@Composable
internal fun PrefetchStatusStrip(why: PrefetchWhy?, hasPage: Boolean, detail: String?) {
    val textId = if (why != null) prefetchWhyText(why)
        else if (hasPage) UiR.string.prefetch_no_state else UiR.string.prefetch_no_page
    val message = stringResource(textId)
    val base = if (message.isBlank()) stringResource(UiR.string.prefetch_no_state) else message
    if (message.isBlank()) {
        LaunchedEffect(why, textId) { android.util.Log.e("PanelglassPrefetch", "blank status message: $why resource=$textId") }
    }
    val visibleDetail = detail?.takeUnless { why == PrefetchWhy.IDLE }
    Text(
        base + (visibleDetail?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""),
        fontSize = 11.5.sp, color = Tokens.Bg,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
internal fun ReaderTopBar(
    privateWindow: Boolean,
    url: String,
    onUrlChange: (String) -> Unit,
    onGo: () -> Unit,
    adBlockEnabled: Boolean,
    onToggleAdBlock: () -> Unit,
    menuOpen: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onBack: () -> Unit,
    menu: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // The way out, and in a private window it is the only one that needs no explaining: closing is the promise,
        // so it is drawn as a close, in the accent, where the back arrow sits in an ordinary reader.
        if (privateWindow) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(UiR.string.cd_private_close), tint = Tokens.Yellow)
            }
        } else {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(UiR.string.cd_back), tint = Tokens.Bg) }
        }
        Row(
            // 48 dp tall so the shield's target fits inside the pill instead of being squeezed by it: at 36 dp the
            // target was clipped, the padding took its share, and the glyph came out at about 4 dp.
            Modifier.weight(1f).height(48.dp)
                .background(Tokens.InkRaised, RoundedCornerShape(24.dp))
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The target is the box and the glyph keeps its own size, and a tap toggles it as the long press always did:
            // with the tap doing nothing, a double tap and the keyboard's Enter reached no action at all. What the finger
            // gets is 48 dp around a 16 dp drawing, and the name is the action rather than the state it is in.
            Box(
                Modifier.size(48.dp).combinedClickable(onClick = onToggleAdBlock, onLongClick = onToggleAdBlock),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (adBlockEnabled) Icons.Filled.Shield else Icons.Outlined.Shield,
                    contentDescription = stringResource(
                        if (adBlockEnabled) UiR.string.reader_adblock_turn_off else UiR.string.reader_adblock_turn_on,
                    ),
                    tint = if (adBlockEnabled) Tokens.Yellow else Tokens.InkFaint,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.size(8.dp))
            BasicTextField(
                value = url,
                onValueChange = onUrlChange,
                singleLine = true,
                // An address is left to right in every language. Left to the layout, an Arabic window laid the address
                // out right to left and clipped its start, so the pill showed a host with no scheme: the part that says
                // where the page really came from was the part that got eaten.
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = Tokens.Bg,
                    fontSize = 13.sp,
                    textDirection = TextDirection.Ltr,
                    textAlign = TextAlign.Start,
                ),
                cursorBrush = SolidColor(Tokens.Yellow),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
                modifier = Modifier.weight(1f),
            )
        }
        Box {
            IconButton(onClick = onMenuOpen) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(UiR.string.cd_more), tint = Tokens.Bg) }
            DropdownMenu(expanded = menuOpen, onDismissRequest = onMenuDismiss) { menu() }
        }
    }
}

@Composable
fun ReaderScreen(
    initialUrl: String,
    initialEngine: String? = null,
    /** Launch-intent languages (`Lang` names) and auto-Start, for scripted runs; this session only. */
    initialSrc: String? = null,
    initialTgt: String? = null,
    startNow: Boolean = false,
    /** The library site that was tapped, when the reader was opened from one. */
    initialSiteId: Long? = null,
    /** [initialUrl] came from another app's intent: never translated on open. */
    initialExternal: Boolean = false,
    /**
     * The private window. It arrives as a navigation argument, so it belongs to this screen for as long as the screen
     * exists and is forgotten with it: nothing about what he reads here may be written to the phone, and the page's own
     * storage is wiped when the window closes.
     */
    initialPrivate: Boolean = false,
    /**
     * [initialPrivate], and the window is the one he stepped out of rather than a new one.
     *
     * A returned window is the same session, and its store still holds what the page logged in with. Read from
     * [PrivateWindowSession] by the route, so it is memory only and false for a window opened fresh.
     */
    initialResume: Boolean = false,
    onBack: () -> Unit,
    onOpenKeySheet: (engineName: String) -> Unit = {},
    vm: ReaderViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    // The screen session is not collected here: it changes with every patch, and read at the top it recomposed the whole
    // reader eight to fifteen times per viewport. The bottom bar and the patch layer collect it themselves.
    // The scroll offset and the zoom are not collected here: a WebView sends a scroll step per frame, and reading them
    // at the top of the screen recomposed the whole reader on every one of them. The patch layer reads them itself.
    val hiddenServed by vm.hiddenServed.collectAsStateWithLifecycle()
    val prefetchWhy by vm.prefetchWhy.collectAsStateWithLifecycle()
    // How far the queue has got, for the count beside the line: read here because it is a plain pair of numbers, not a
    // per-patch state that would recompose the reader.
    // The measured reason behind that sentence when there is one: the identity's scheme, or the status a refused fetch
    // came back with. The sentence is the same for all of them, and they need different fixes.
    val prefetchDetail by vm.prefetchDetail.collectAsStateWithLifecycle()
    val autoStart by vm.autoStart.collectAsStateWithLifecycle()
    val pageText by vm.pageText.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    var urlText by remember { mutableStateOf(initialUrl) }
    var menu by remember { mutableStateOf(false) }
    var seriesSheet by remember { mutableStateOf(false) }
    val seriesTerms by vm.seriesTerms.collectAsStateWithLifecycle()
    val seriesNotes by vm.seriesNotes.collectAsStateWithLifecycle()
    // The number of screens a whole-page scan would translate; not null means the confirm dialog is up.
    var confirmScan by remember { mutableStateOf<Int?>(null) }
    // The X in a private window asks before it leaves: step out and come back, or close it for good.
    var askingExit by remember { mutableStateOf(false) }

    LaunchedEffect(initialEngine) {
        if (!initialEngine.isNullOrBlank()) {
            try {
                val eng = EngineId.valueOf(initialEngine)
                vm.selectEngine(eng)
            } catch (_: Exception) {}
        }
    }

    // "Translate page" keeps asking the page for new text while it is on. Behind another app there is nothing to ask it
    // for, and each round is a script evaluation plus a wake-up, so the loop stops with the reader and starts again
    // when it comes back.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, initialPrivate) {
        if (!initialPrivate) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                vm.refreshPrefetchNetwork()
                delay(2_000)
            }
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> vm.pageText.onHidden()
                Lifecycle.Event.ON_START -> vm.pageText.onVisible()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(initialSrc, initialTgt, startNow) {
        val src = initialSrc?.let { n -> Lang.entries.firstOrNull { it.name == n } }
        val tgt = initialTgt?.let { n -> Lang.entries.firstOrNull { it.name == n } }
        if (src != null || tgt != null || startNow) vm.overrideLanguages(src, tgt, startNow)
    }

    LaunchedEffect(ui.url) { if (!editing) urlText = ui.url }
    // The spare made on the idle frame after launch when there is one: AwContents' construction is the largest
    // single cost of this composition.
    // Back from Settings the view model still has the page (hostedWebView): no reload, same scroll, same patches.
    // The private window's store, decided per open: a profile of its own where the device can keep one, the app's jar
    // where it cannot. Ordinary reading never asks, so it never pays for the check.
    // The store needs the window's own WebView: every surface it clears is reached through it, so a store built without
    // one reports success while clearing nothing. The WebView is made below, so the store is handed a holder that it
    // reads at the moment it needs the view rather than a null captured now.
    val privateWebView = remember { mutableStateOf<WebView?>(null) }
    // The decision itself is kept, not just the store: `needsWebViewUpdate` is what tells this window that the device
    // cannot give it a profile of its own, and it was being computed and thrown away, so the window kept the weaker
    // promise without ever saying so.
    val privateChoice = remember(initialPrivate) {
        if (initialPrivate) {
            PrivateBrowserStores.forDevice(context, vm.privatePatches, currentWebView = { privateWebView.value })
        } else {
            null
        }
    }
    val privateStore = privateChoice?.store
    // Page images behind a login ask the window's own store, not the app's jar, for as long as this window exists.
    LaunchedEffect(privateStore) { if (initialPrivate) vm.useStoreCookies(privateStore) }
    val webView = remember {
        vm.hostedWebView(context) ?: (if (initialPrivate) {
            // A private window builds its own WebView instead of taking the spare: the spare has already been touched
            // (layout, settings) by the warm-up, and the platform refuses a profile choice after that. One construction
            // cost, paid only by the window that needs the profile.
            WebView(context)
        } else {
            vm.warmup.obtain(context)
        }).apply {
            // Before anything else: a profile has to be chosen before this WebView loads or reports a setting, and the
            // platform refuses the choice after that. A shared store has nothing to choose and does nothing here.
            privateStore?.adopt(this)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // Pages never need local files or content providers; with JavaScript on they would be readable by any site.
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mediaPlaybackRequiresUserGesture = true
            // https only: an https page's http subresources are never loaded (the app sends no cleartext at all).
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Multiple windows on, so window.open / target=_blank reach onCreateWindow (NewWindows) and get a
            // decision; with them off a single-window WebView loads them over the reader itself.
            settings.setSupportMultipleWindows(true)
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            if (initialPrivate) {
                // The window's own settings come from what its store can keep apart, not from a fixed list here: today it
                // shares the app's store, so every write stays off. Form data is off in both cases, which is the line
                // that used to be missing - WebViewDatabase is one database for the whole app and saves by default, so
                // a private window was keeping what he typed into a form.
                val private = privateStore?.settings ?: PrivateWindowSettings.forStore(isolated = false)
                settings.cacheMode = private.cacheMode
                settings.domStorageEnabled = private.domStorageEnabled
                settings.databaseEnabled = private.databaseEnabled
                settings.saveFormData = private.saveFormData
                // The system's autofill service is the other thing that keeps what he types, and it is asked by the
                // view rather than by the page: form data being off says nothing about it. A window that promises to
                // leave nothing behind must not hand the phone a field to remember, so the window and everything
                // inside it are excluded. Ordinary reading keeps autofill.
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            webChromeClient = ReaderChromeClient(
                onNewWindow = { view, isUserGesture, resultMsg ->
                    NewWindows.onCreateWindow(view, isUserGesture, resultMsg, vm.client, privateStore)
                },
                onProgress = vm::onProgress,
            )
            // Screen patches live in page space: every scroll step moves them, a settled viewport gets translated.
            @Suppress("DEPRECATION")
            setOnScrollChangeListener { v, x, y, _, _ -> vm.onScroll(x, y, (v as WebView).scale) }
            // Rotation (or a split-screen resize) lays the page out anew: patches made for the old width are void.
            addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol && or - ol > 0) vm.onViewportResized() }
            // A paged reader turns its page without scrolling: every finished gesture lets the view model look.
            @android.annotation.SuppressLint("ClickableViewAccessibility")
            setOnTouchListener { _, e ->
                // A touch during a scan: the user took over, so the scan stops and the page is not scrolled back.
                if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) vm.onUserTouch()
                if (e.actionMasked == android.view.MotionEvent.ACTION_UP) vm.onGestureEnd()
                false
            }
            if (initialPrivate) {
                privateWebView.value = this
                // The marker while the window exists, written here and not in an effect below: an effect runs after this
                // composition, and the attach starts loading now, so a kill in that one frame left a private session
                // with cookies on disk and nothing saying they were there. If the app dies with this window open no
                // close ever runs, and the next start finds the marker and wipes what the dead window left. Cleared by a
                // close that finishes.
                //
                // The kind of store this window opened with travels with the marker: the device cannot be asked again
                // after a kill (Android System WebView is updated between runs), and the wrong answer wipes the wrong
                // store.
                PrivateWipePending.mark(context, isolated = privateStore?.isolated == true)
                // The profile's own surfaces are only reachable through the window's WebView, and this is the first
                // moment one exists. So the open runs here, not before the window: delete the profile if the platform
                // still allows it, then clear what the last session left inside it, and only then let the page load.
                // Attaching first would load the page into a profile that still holds the previous session.
                // The open and the attach run in the view model, not in this composition: a scope that dies with the
                // screen can be cancelled between the WebView's creation and its attach, and the view would then be
                // owned by nobody - alive, unloaded, and never destroyed.
                vm.attachPrivate(this@apply, privateStore, initialUrl, initialSiteId, initialExternal, resume = initialResume)
            } else {
                vm.attach(this, initialUrl, initialSiteId, initialExternal, initialPrivate)
            }
        }
    }
    // One way in to a capture: the view model hands it what the screen has already patched, so the wait for images
    // still downloading is spent only where it buys something.
    val captureScreen: suspend () -> ViewportCapture? = { vm.captureScreen(webView) }

    // Off screen (Settings on top) the page keeps loading but its timers and media stop; the view model destroys it
    // when the reader is closed for good.
    DisposableEffect(lifecycle, webView) {
        val chrome = webView.webChromeClient as? ReaderChromeClient
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) chrome?.clearSiteLeave(continueNavigation = true)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            chrome?.clearSiteLeave(continueNavigation = true)
            vm.cancelScan(restore = false)
            webView.onPause()
        }
    }

    /**
     * Closing the private window takes its traces with it.
     *
     * The reader itself writes nothing in a private window, but the WebView keeps its own store: cookies for every site
     * visited, the app-wide web storage, and a cache reached only through an instance. The close lets go of the window's
     * own WebView before it erases, because the reader is going away and its view model destroys that view: a store left
     * holding it clears nothing and reports the cache as done. It runs only for a private window, so an ordinary reader
     * never pays for it.
     */
    // What the Sites window's button shows while this window is the one on screen.
    LaunchedEffect(initialPrivate, ui.progress) { if (initialPrivate) PrivateWindowStatus.report(ui.progress) }

    // The wipe belongs to closing the window, not to this screen going away. Opening Settings from inside a private
    // window takes the reader off screen without closing anything, and a wipe on dispose ended a session that was
    // still open, on a screen he had only stepped away from. So the close handlers below are the only callers.
    val wipeClosedWindow: () -> Unit = {
        val store = privateStore
        // The session owns the fact that this exit wipes: it forgets the parked page and runs the wipe through the one
        // entry point every close shares. Without it the answer lived in which handler ran, which is the shape
        // [PrivateWindowSession] was written to replace.
        PrivateWindowSession.close {
            if (store != null) {
                // The store knows what it kept: a profile is deleted whole, a shared jar is cleared the way it always
                // was. An empty set means everything went, and only then is the marker from the open no longer owed.
                closePrivateWindow(
                    store = store,
                    // On this thread, before the erase: the reader is leaving and its view model destroys the WebView as
                    // the screen goes, so the store must not be left pointing at an instance that will answer nothing.
                    releaseWebView = { privateWebView.value = null },
                    scope = CoroutineScope(Dispatchers.IO),
                    forgetMarker = { PrivateWipePending.clear(context) },
                )
            }
        }
    }

    // Back walks the page history, as a browser does, and only leaving the window closes it. That exit drops any page
    // parked by an earlier step-out first, so back is never the path that keeps a session alive by accident.
    BackHandler {
        if (privateBackAction(canGoBack = ui.canGoBack) == PrivateBack.HISTORY) {
            vm.goBack()
        } else {
            if (initialPrivate) {
                // Back at the end of the history is a close, so it wipes like one.
                wipeClosedWindow()
            }
            onBack()
        }
    }


    // The kill-recovery marker is not here: it is written where the page load starts, in the block above, because this
    // effect runs after the composition that began loading the page.
    DisposableEffect(initialPrivate) {
        if (initialPrivate) PrivateWindowStatus.opened()
        onDispose { if (initialPrivate) PrivateWindowStatus.closed() }
    }

    // Translate-on-open (settings or the site): start once; Stop is then the user's to keep.
    LaunchedEffect(autoStart, ui.config != null) {
        if (autoStart && ui.config != null) {
            vm.consumeAutoStart()
            if (!vm.screen.value.active) vm.startScreen(captureScreen)
        }
    }

    // Starts a whole-page scan. An engine that needs a key or runs on the device may cost a lot, so it asks first.
    val requestScan: suspend () -> Unit = {
        val m = vm.measurePage()
        val steps = m?.let { PageScanPlan.steps(it.pageHeight, it.viewportHeight) } ?: 1
        val engine = ui.config?.engineId
        if (engine != null && (engine.needsKey || engine.isLocalLlm)) confirmScan = steps
        else vm.startFullPage(captureScreen)
    }

    // Leaving has two meanings and only one of them throws the session away, so the X asks instead of guessing.
    if (askingExit) {
        StickerDialog(onDismiss = { askingExit = false }) {
            PrivateExitQuestion(
                onStepOut = {
                    askingExit = false
                    // Stepping out: the page stays reachable from the Sites window and nothing is wiped.
                    PrivateWindowSession.stepOut(ui.url)
                    onBack()
                },
                onClose = {
                    askingExit = false
                    // Closing completely: the parked page is forgotten and the window wipes now, while its WebView is
                    // still here to be wiped.
                    wipeClosedWindow()
                    onBack()
                },
            )
        }
    }

    // A whole-page scan may cost a lot (a provider's quota) or take a while (on the device): it asks first.
    confirmScan?.let { steps ->
        StickerDialog(onDismiss = { confirmScan = null }) {
            Text(
                stringResource(UiR.string.reader_scan_confirm_title),
                fontFamily = Jakarta, fontWeight = FontWeight.W700, fontSize = 17.sp, color = Tokens.Ink,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                numberedString(UiR.string.reader_scan_confirm_body, steps, vm.engineName()),
                fontFamily = Jakarta, fontSize = 12.5.sp, lineHeight = 17.sp, color = Tokens.InkSoft,
            )
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                TextAction(stringResource(UiR.string.action_cancel), Tokens.InkSoft) { confirmScan = null }
                Spacer(Modifier.width(4.dp))
                TextAction(stringResource(UiR.string.reader_scan_start), Tokens.AccentTextOnYellow) {
                    confirmScan = null
                    vm.startFullPage(captureScreen)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Tokens.Ink)) {
        // ---- compact top bar ---------------------------------------------------------------
        // Drawn after the page (zIndex): until the WebView has its first frame its hardware draw clears whatever
        // was painted before it, which left this bar black while the bottom bar, painted later, showed.
        Column(Modifier.fillMaxWidth().zIndex(1f).background(Tokens.Ink).statusBarsPadding()) {
        ReaderTopBar(
            privateWindow = initialPrivate,
            url = urlText,
            onUrlChange = { urlText = it; editing = true },
            onGo = { editing = false; focus.clearFocus(); vm.load(urlText) },
            adBlockEnabled = ui.adBlockEnabled,
            onToggleAdBlock = { vm.toggleAdBlock() },
            menuOpen = menu,
            onMenuOpen = { menu = true },
            onMenuDismiss = { menu = false },
            onBack = { readerTopBack(initialPrivate, vm::goBack, { askingExit = true }, onBack) },
        ) {
                    DropdownMenuItem(text = { Text(stringResource(UiR.string.reader_reload)) }, onClick = { menu = false; vm.reload() })
                    DropdownMenuItem(text = { Text(stringResource(if (ui.adBlockEnabled) UiR.string.reader_adblock_turn_off else UiR.string.reader_adblock_turn_on)) }, onClick = { menu = false; vm.toggleAdBlock() })
                    DropdownMenuItem(text = { Text(stringResource(if (ui.hideAdBoxes) UiR.string.reader_adboxes_turn_off else UiR.string.reader_adboxes_turn_on)) }, onClick = { menu = false; vm.toggleHideAdBoxes() })
                    // Fresh OCR + engine call for what is on screen: for a poor translation, or after switching the engine.
                    DropdownMenuItem(text = { Text(stringResource(UiR.string.reader_retranslate)) }, onClick = { menu = false; vm.retranslateScreen(captureScreen) })
                    // What this page said about itself, in one file: the gate and its numbers, and one line per bubble with
                    // the box, the erase method, whether a panel covered the text, the source and the translation. A page
                    // that looks wrong can then be reported without a logcat and without translating it again.
                    DropdownMenuItem(
                        text = { Text(stringResource(UiR.string.reader_share_report)) },
                        onClick = {
                            menu = false
                            // Shared as text, not as a file: the report is words, and the app's provider deliberately
                            // shares one folder - the downloaded update - which a report has no business widening.
                            // The report asks the page for its own image sizes before it writes, so it runs off the tap.
                            scope.launch {
                                val report = vm.writePageReport() ?: return@launch
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "panelglass page report")
                                    putExtra(Intent.EXTRA_TEXT, report.readText())
                                }
                                runCatching { context.startActivity(Intent.createChooser(send, null)) }
                            }
                        },
                    )
                    // The page's own text (titles, chapter lists), not the art: Chrome's translate bar, on ML Kit.
                    DropdownMenuItem(text = { Text(stringResource(UiR.string.reader_translate_page)) }, onClick = { menu = false; vm.pageText.open() })
                    // The series' names, characters' pronouns and notes: what the engine is told beyond the page.
                    if (ui.config != null) DropdownMenuItem(text = { Text(stringResource(UiR.string.reader_series_memory)) }, onClick = { menu = false; seriesSheet = true })
                    // The whole page: the app scrolls it by itself and translates every stop.
                    if (ui.config != null) DropdownMenuItem(text = { Text(stringResource(UiR.string.reader_translate_whole_page)) }, onClick = { menu = false; scope.launch { requestScan() } })
            if (offersAddToSites(privateWindow = initialPrivate, hasSite = ui.site != null)) DropdownMenuItem(text = { Text(stringResource(UiR.string.reader_add_to_sites)) }, onClick = { menu = false; scope.launch { vm.addCurrentSite() } })
        }
        HorizontalDivider(thickness = 1.dp, color = Tokens.InkRaised)

        PrefetchStatusStrip(prefetchWhy, ui.url.isNotBlank(), prefetchDetail)

        // A window that had to fall back to the shared jar says so, once, where it cannot be missed, and offers the
        // update that would give it a profile of its own. It does not block the window: the fallback is a real one.
        PrivateWindowWebViewNotice(needsUpdate = privateChoice?.needsWebViewUpdate == true) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PrivateBrowserStores.WEBVIEW_PLAY_URI)))
            }
        }

        // ---- translate bar ("Translate page") -----------------------------------------------
        if (pageText.open) {
            PageTranslateBar(
                pageText,
                onSource = { vm.pageText.pickSource(it) }, onTarget = { vm.pageText.pickTarget(it) },
                onTranslate = { vm.pageText.translate() }, onShowOriginal = { vm.pageText.showOriginal() },
                onClose = { vm.pageText.close() }, onDownloadPacks = { vm.pageText.downloadPacks() },
            )
            HorizontalDivider(thickness = 1.dp, color = Tokens.InkRaised)
        }

        // ---- navigation prompt --------------------------------------------------------------
        // A page that tries to move him by itself is not refused in silence: the bar names the host, and he answers
        // once, answers for good, or closes it and keeps the block. Above the blocked strip, never in place of it.
        ui.navigationPrompt?.let { prompt ->
            Column(
                Modifier.fillMaxWidth().background(Tokens.InkRaised).padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(UiR.string.reader_nav_prompt, prompt.host),
                        fontFamily = Jakarta,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = Tokens.InkSoft,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { vm.dismissNavigationPrompt() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(UiR.string.cd_dismiss), tint = Tokens.InkFaint, modifier = Modifier.size(14.dp))
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextAction(stringResource(UiR.string.reader_nav_allow_once), Tokens.AccentTextOnYellow) { vm.allowNavigationOnce() }
                    Spacer(Modifier.size(16.dp))
                    TextAction(stringResource(UiR.string.reader_nav_allow_always), Tokens.InkSoft) { vm.allowNavigationAlways() }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = Tokens.InkRaised)
        }

        // ---- blocked-requests strip --------------------------------------------------------
        if (ui.blockedCount > 0 && !ui.stripDismissed) {
            BlockedRequestsStrip(ui.blockedCount, onDismiss = vm::dismissStrip)
            HorizontalDivider(thickness = 1.dp, color = Tokens.InkRaised)
        }
        }

        // ---- page ---------------------------------------------------------------------------
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { (webView.parent as? ViewGroup)?.removeView(webView); webView }, modifier = Modifier.fillMaxSize())
            ScreenOverlayLayer(vm.screen, vm.scroll, vm.zoom, liveScroll = { vm.liveScrollNow() },
                modifier = Modifier.zIndex(1f), onDrawFrame = vm::recordOverlayDraw)
            // Browser-style load bar, laid over the page so it never resizes the WebView.
            LoadBar(ui.progress, Modifier.align(Alignment.TopCenter))
        }

        // ---- persistent bottom bar ----------------------------------------------------------
        ReaderBottomBar(
            vm = vm,
            ui = ui,
            captureScreen = captureScreen,
            onOpenKeySheet = onOpenKeySheet,
            hiddenServed = hiddenServed,
            seriesTerms = seriesTerms,
            seriesNotes = seriesNotes,
            seriesSheetOpen = seriesSheet,
            privateWindow = initialPrivate,
            onSeriesSheet = { seriesSheet = it },
        )
    }
}

/**
 * "Gemini 2.5 Flash · Japanese → English": the engine the reader will use, then the two languages with the arrow the
 * screen reads by. The words come from the view model and the arrow from [languagePair], which is the only place that
 * decides which way it points.
 */
@Composable
private fun engineLine(vm: ReaderViewModel): String {
    val pair = vm.languageNames()
    return listOfNotNull(
        vm.engineName().takeIf { it.isNotEmpty() },
        pair?.let { languagePair(it.first, it.second) },
    ).joinToString(" · ")
}

/** Height of the bottom bar's row in every state (the Start pill's row is the tallest, at about 62 dp). */

/**
 * Whether the reader offers "add to sites".
 *
 * A private window has no site list to add to: what it read is not kept, and that includes the address of it, so
 * [ReaderViewModel.addCurrentSite] answers null and writes nothing. The item was drawn there anyway, because the only
 * thing it asked was whether this page was already a site, and tapping it did nothing at all and said nothing.
 */
internal fun offersAddToSites(privateWindow: Boolean, hasSite: Boolean): Boolean = !privateWindow && !hasSite

/**
 * The one line a private window says when the device cannot give it a profile of its own.
 *
 * The window still opens, on the shared jar, and that is a real fallback, so this is a notice and not a wall: it says
 * what the window is sharing and offers the update that changes it. Drawn in the top bar's column, under the address,
 * because a message about the window's own promise belongs on the window.
 */
@Composable
internal fun PrivateWindowWebViewNotice(needsUpdate: Boolean, onUpdate: () -> Unit) {
    // The decision is the store's, made once per open; this only decides whether the line is drawn.
    if (needsUpdate) WebViewUpdateNotice(onUpdate)
}

@Composable
private fun WebViewUpdateNotice(onUpdate: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Tokens.InkRaised).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(UiR.string.reader_webview_update),
            fontFamily = Jakarta,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = Tokens.InkSoft,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.size(12.dp))
        TextAction(stringResource(UiR.string.reader_webview_update_action), Tokens.AccentTextOnYellow, onUpdate)
    }
}

/** A thin bar that fills with the page's load progress and fades once the page is in, as in Chrome or Firefox. */
@Composable
private fun LoadBar(progress: Int, modifier: Modifier = Modifier) {
    val loading = progress < 100
    // Hold the last real value while fading out so the bar finishes full rather than snapping back.
    val fraction by animateFloatAsState(if (loading) progress / 100f else 1f, animationSpec = tween(200), label = "load")
    AnimatedVisibility(visible = loading, enter = fadeIn(tween(120)), exit = fadeOut(tween(300)), modifier = modifier) {
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Tokens.Yellow))
        }
    }
}

@Composable
private fun ErrorRowTwoActions(
    message: String, action: String, onAction: () -> Unit, action2: String, onAction2: () -> Unit,
) {
    // Two actions do not fit beside a sentence: the message gets the line, the actions the one under it.
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp)) {
        Text(message, style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(action, Tokens.Sky, onAction)
            TextAction(action2, Tokens.Sky, onAction2)
        }
    }
}

@Composable
private fun ErrorRow(message: String, action: String?, onAction: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, style = MaterialTheme.typography.bodySmall, color = Tokens.ErrorText, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) TextAction(action, Tokens.Sky, onAction)
    }
}


/**
 * The reader's bottom bar: the error row with its fix, the series sheet, and the status row.
 *
 * It collects the screen session itself. Collected at the top of the reader instead, every patch re-emitted the state
 * and recomposed the whole screen - the bars, the WebView's container, the sheets - eight to fifteen times per
 * viewport, for a bar that only needed the patch count.
 */
@Composable
private fun ReaderBottomBar(
    vm: ReaderViewModel,
    ui: ReaderUiState,
    captureScreen: suspend () -> ViewportCapture?,
    onOpenKeySheet: (String) -> Unit,
    hiddenServed: Boolean,
    seriesTerms: List<GlossaryEntry>,
    seriesNotes: String,
    seriesSheetOpen: Boolean,
    privateWindow: Boolean,
    onSeriesSheet: (Boolean) -> Unit,
) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val hiddenWindowTesting by vm.hiddenWindowTesting.collectAsStateWithLifecycle()
    val hiddenWindowOff by vm.hiddenWindowOff.collectAsStateWithLifecycle()
    val hiddenWindowAsked by vm.hiddenWindowAsked.collectAsStateWithLifecycle()
    // A stored answer about this site - its image could not be fetched, two translations disagreed, the hidden window
    // failed - is the one thing on this bar the reader can do something about, so it gets the action that asks again.
    val prefetchWhy by vm.prefetchWhy.collectAsStateWithLifecycle()
    val canCheckAgain = prefetchWhy == PrefetchWhy.REJECTED || prefetchWhy == PrefetchWhy.CANNOT_FETCH ||
        prefetchWhy == PrefetchWhy.HIDDEN_FAILED
    // The state the bar draws from, written once per change under the tag prepare-ahead already logs to. A reader that
    // says nothing has to be answerable from a phone: this is the line that answers "why is it empty" without the code.
    LaunchedEffect(prefetchWhy, ui.url, ui.config?.engineId, privateWindow, screen.active) {
        // Nothing at all from a private window: the log outlives it, so a line there is data about the session.
        if (privateWindow) return@LaunchedEffect
        android.util.Log.i(
            "PanelglassPrefetch",
            "bar why=${prefetchWhy?.name ?: "null"} url=${ui.url} host=" +
                (runCatching { java.net.URI(ui.url).host }.getOrNull() ?: "none") +
                " engine=${ui.config?.engineId?.name ?: "none"} private=$privateWindow active=${screen.active}",
        )
    }
    HorizontalDivider(thickness = 1.dp, color = Tokens.InkRaised)
    Column(Modifier.fillMaxWidth().background(Tokens.Ink).navigationBarsPadding()) {
        val failure = screen.failure
        // A Gemini model to offer in place of the one that failed. Never a request: the key's last model list and
        // what this app's own calls saw decide it (ReaderViewModel.alternativeModel).
        val alternative by produceState<String?>(null, failure) {
            // Only a failure another model could avoid (busy, too slow, model not found): not a key, TLS or offline one.
            value = if (failure != null && failure.engine == EngineId.GEMINI && failure.modelMayBeTheCause) vm.alternativeModel() else null
        }
        when (failure) {
            is EngineFailure.MissingKey -> ErrorRow(stringResource(UiR.string.error_needs_key, failure.engine.uiName()), stringResource(UiR.string.action_add_key)) { onOpenKeySheet(failure.engine.name) }
            // Only Japanese, Korean and Chinese download by themselves: any other language waits for this tap.
            is EngineFailure.PackMissing -> ErrorRow(
                stringResource(UiR.string.error_pack_missing, vm.packNames(failure.tags)), stringResource(UiR.string.action_download),
            ) { vm.downloadPacksAndRetry(failure.tags, captureScreen) }
            // The escape hatch is Google Translate (ML Kit, on-device, no key) — named as such, since the failing
            // engine may itself be the on-device model — and only offered while it is not the one that failed.
            is EngineFailure.QuotaExceeded -> ErrorRow(stringResource(UiR.string.error_quota, failure.engine.uiName()), stringResource(UiR.string.action_use_google_translate)) { vm.switchToOnDevice(captureScreen) }
            // His own keys, all of them: the row names each one and its reason, with the on-device engine as the way out.
            is EngineFailure.Unavailable, is EngineFailure.Network, is EngineFailure.Overloaded, is EngineFailure.CustomKeysExhausted -> {
                val message = vm.failureMessage(failure)
                when {
                    failure.engine == EngineId.GOOGLE -> ErrorRow(message, null, null)
                    // Gemini: first a model that is not the one that just failed (the user taps; nothing switches
                    // by itself), then the on-device escape hatch.
                    alternative != null -> ErrorRowTwoActions(
                        message, stringResource(UiR.string.action_try_model, alternative!!),
                        { vm.useModel(alternative!!, captureScreen) },
                        stringResource(UiR.string.action_use_google_translate), { vm.switchToOnDevice(captureScreen) },
                    )
                    else -> ErrorRow(message, stringResource(UiR.string.action_use_google_translate)) { vm.switchToOnDevice(captureScreen) }
                }
            }
            else -> Unit
        }
        if (seriesSheetOpen) SeriesMemorySheet(
            scope = ui.config?.seriesKey.orEmpty(), terms = seriesTerms, notes = seriesNotes,
            onSaveTerm = vm::saveTerm, onDeleteTerm = vm::deleteTerm, onNotes = vm::saveSeriesNotes,
            onDismiss = { onSeriesSheet(false); vm.seriesSheetClosed() },
            readOnly = privateWindow,
            onUseSuggestion = { entry, offered -> vm.saveTerm(entry.copy(target = offered, suggestion = null)) },
        )
        // Both states keep one height: a bar that changes height resizes the WebView, and a reader that centres
        // its page (bilibili) then moves the art under patches already made (11 px on a phone: the first
        // capture ran at the idle bar's height, the patches showed at the active one's).
        if (screen.active) {
            // screen session: (status) Translating screen… / N regions on screen   [ Stop ]
            ReaderBarActive(
                working = screen.working,
                error = screen.error,
                scanStep = screen.scan?.step,
                scanSteps = screen.scan?.steps ?: 0,
                waitSeconds = screen.wait?.seconds,
                waitUntil = screen.wait?.until,
                budgetWaiting = screen.budgetWait,
                // A rate limit stopped the scan: the same Start that began it carries on from the stop it gave up at.
                onResume = if (screen.offersResume()) ({ vm.startScreen(captureScreen) }) else null,
                patchCount = screen.patches.size,
                engineLabel = engineLine(vm),
                note = vm.prefetchNote(),
                hiddenWindow = vm.hiddenWindowOffer(served = hiddenServed, testingKey = hiddenWindowTesting, off = hiddenWindowOff, asked = hiddenWindowAsked),
                onHiddenWindow = { vm.askHiddenWindow() },
                onCancelScan = { vm.cancelScan() },
                onCheckAgain = if (canCheckAgain) ({ vm.checkAgain() }) else null,
                onStop = { vm.stopScreen() },
            )
        } else {
            // idle: [ Start ] Gemini 2.5 Flash · JA → EN — the engine is chosen in Settings, the label only reports it.
            Row(
                Modifier.fillMaxWidth().heightIn(min = BAR_ROW_HEIGHT).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrimaryPill(stringResource(UiR.string.reader_start), onClick = { vm.startScreen(captureScreen) })
                Spacer(Modifier.size(16.dp))
                Text(
                    text = engineLine(vm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Tokens.InkFaint,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Whether the bar offers Resume: a stop left a place to carry on from, and no scan is running.
 *
 * Keyed on the stop itself rather than on the failure that made it, because two failures stop a walk and both leave
 * that place behind: one provider refusing (a rate limit) and every one of his own keys refusing the same way. The
 * message he reads promises Resume in both, so the control follows the remembered stop and cannot fall out of step
 * with the words above it.
 */
internal fun ScreenSession.offersResume(): Boolean = scan == null && scanStoppedAt != null
