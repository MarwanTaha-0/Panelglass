package com.smnexstudio.panelglass

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import com.smnexstudio.panelglass.core.ui.PrivateWindowPalette
import com.smnexstudio.panelglass.core.ui.PrivateWindowSession
import com.smnexstudio.panelglass.core.ui.NavRail
import com.smnexstudio.panelglass.core.ui.widthClass
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import com.smnexstudio.panelglass.core.ocr.MangaOcrStore
import com.smnexstudio.panelglass.core.ocr.LamaStore
import com.smnexstudio.panelglass.core.engine.mt.LanguagePackStore
import com.smnexstudio.panelglass.core.data.download.DownloadNetwork
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.R as UiR
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.smnexstudio.panelglass.core.ui.NavTab
import com.smnexstudio.panelglass.core.ui.PillNavBar
import com.smnexstudio.panelglass.feature.browser.ReaderScreen
import com.smnexstudio.panelglass.feature.browser.ReaderWarmup
import com.smnexstudio.panelglass.feature.library.HistoryScreen
import com.smnexstudio.panelglass.feature.browser.PrivateBrowserStores
import com.smnexstudio.panelglass.feature.browser.PrivateWipePending
import com.smnexstudio.panelglass.feature.library.LibraryScreen
import com.smnexstudio.panelglass.feature.settings.SettingsScreen
import com.smnexstudio.panelglass.feature.studio.ChapterScreen
import com.smnexstudio.panelglass.feature.studio.SEAM_BELOW_ARG
import com.smnexstudio.panelglass.feature.studio.SEAM_HOST_ARG
import com.smnexstudio.panelglass.feature.studio.SEAM_UNIT_ARG
import com.smnexstudio.panelglass.feature.studio.translate.BatchResumeDialog
import com.smnexstudio.panelglass.feature.studio.translate.ChapterResumeDialog
import com.smnexstudio.panelglass.feature.studio.translate.StudioBatchPromptViewModel
import com.smnexstudio.panelglass.feature.studio.translate.StudioRunPromptViewModel
import com.smnexstudio.panelglass.feature.studio.ImportScreen
import com.smnexstudio.panelglass.feature.studio.MangaScreen
import com.smnexstudio.panelglass.feature.studio.StudioHomeScreen
import com.smnexstudio.panelglass.feature.studio.export.ExportScreen
import com.smnexstudio.panelglass.feature.studio.fonts.FontsScreen
import com.smnexstudio.panelglass.feature.studio.trash.TrashScreen
import com.smnexstudio.panelglass.feature.studio.importer.ImportSource
import com.smnexstudio.panelglass.feature.studio.review.ReviewScreen
import com.smnexstudio.panelglass.feature.studio.SeamReviewScreen
import com.smnexstudio.panelglass.feature.studio.source.MihonScreen
import com.smnexstudio.panelglass.feature.studio.running.OperationsScreen
import com.smnexstudio.panelglass.feature.studio.translate.StudioRunService
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import com.smnexstudio.panelglass.core.ui.AppLocale
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.core.ui.fonts.FontDownloads
import com.smnexstudio.panelglass.core.ui.fonts.LocalFontDownloads
import com.smnexstudio.panelglass.core.data.repo.CatalogueFontRepository
import com.smnexstudio.panelglass.core.ui.Tokens
import dagger.hilt.android.AndroidEntryPoint

import com.smnexstudio.panelglass.core.data.db.DatabaseGate
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.update.AppUpdates
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.PrivateWindowTint
import com.smnexstudio.panelglass.core.model.Settings
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var settingsRepo: SettingsRepository
    @Inject lateinit var catalogueFonts: CatalogueFontRepository
    /** Whether the library can be opened at all: what decides between the app and the screen that explains it. */
    @Inject lateinit var databaseHealth: com.smnexstudio.panelglass.core.data.db.DatabaseHealth
    @Inject @com.smnexstudio.panelglass.core.data.cache.PrivatePatches lateinit var privatePatches: com.smnexstudio.panelglass.core.data.cache.PatchCache
    @Inject lateinit var readerWarmup: ReaderWarmup
    @Inject lateinit var updates: AppUpdates
    @Inject lateinit var mangaOcrStore: MangaOcrStore
    @Inject lateinit var lamaStore: LamaStore
    @Inject lateinit var packStore: LanguagePackStore
    private var startUrl by mutableStateOf<String?>(null)
    /** The chapter whose Studio run notification was tapped. */
    private var startChapter by mutableStateOf<Long?>(null)

    /** Whether the Studio's notification asked for the batch's cancel question rather than a chapter. */
    private var askCancel by mutableStateOf(false)
    private var startEngine by mutableStateOf<String?>(null)
    private var startExtras by mutableStateOf<LaunchExtras?>(null)

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLocale.reapplyDefault(this)
    }

    /** The answer changes nothing here: without it, download and Studio notifications are only hidden. */
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Marked once the user answered: a dialog closed unseen (the app killed or restarted) is asked again.
        askingNotifications = false
        lifecycleScope.launch { settingsRepo.setNotificationsAsked() }
        offerFirstDownloads()
    }

    /** The first-open setup's list while it is shown ([FirstDownloadsDialog]); null when it is not. */
    private var firstDownloads by mutableStateOf<List<FirstDownload>?>(null)

    /**
     * After the notification question: until the setup was answered once, lists what is missing with its size and
     * asks which network to use. Nothing missing (an upgrade that has it all) answers it at once.
     */
    private fun offerFirstDownloads() = lifecycleScope.launch {
        if (settingsRepo.firstDownloadsChosen()) return@launch
        val items = FirstDownloads.missing(this@MainActivity, mangaOcrStore, lamaStore, packStore)
        if (items.isEmpty()) settingsRepo.setFirstDownloadsChosen() else firstDownloads = items
    }

    /**
     * Download pressed: the network choice becomes the setting, and the first-start downloads begin.
     *
     * Once. The dialog is taken down by clearing the list it was built from, which the screen only stops drawing after a
     * recomposition, so a second tap in that gap queued every first-start download twice.
     */
    private fun startFirstDownloads(wifiOnly: Boolean) {
        if (firstDownloadsStarted) return
        firstDownloadsStarted = true
        lifecycleScope.launch {
            firstDownloads = null
            settingsRepo.setDownloadWifiOnly(wifiOnly)
            DownloadNetwork.wifiOnly = wifiOnly
            settingsRepo.setFirstDownloadsChosen()
            (application as PanelglassApp).startupDownloads()
        }
    }

    /** Whether the setup's downloads were already asked for, so a second tap on the dialog is not a second download. */
    private var firstDownloadsStarted = false

    /** The dialog is up: kept across a recreation so the recreated activity does not ask a second time. */
    private var askingNotifications = false

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ASKING_NOTIFICATIONS, askingNotifications)
        // Its extras have been handed to the graph, and the graph saves them itself: see [onCreate].
        outState.putBoolean(LAUNCH_TAKEN, true)
    }

    /**
     * Android 13+: notifications are asked for at the first open after install. The models queued at first start
     * (manga-ocr, LaMa) and the language packs show their progress through Android's download notifications, which
     * need it, and so does a Studio run. Asked once: a "no" is respected until the user turns them on in Android.
     */
    private suspend fun askNotificationsOnce() {
        // While the dialog is up (a recreation), its answer comes to the callback, which offers the setup next.
        if (askingNotifications) return
        val needed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !settingsRepo.notificationsAsked()
        if (!needed) { offerFirstDownloads(); return }
        askingNotifications = true
        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The launch intent is taken once. Android hands the very same intent back after it killed the process in
        // the background, and the navigation graph restores the back stack along with it: taking the extras again
        // pushed the chapter (or the page) a notification named a second time, on top of whatever he had moved on to.
        if (savedInstanceState?.getBoolean(LAUNCH_TAKEN) != true) {
            startUrl = scriptedExtra(intent) { it.getStringExtra("url") } ?: intent?.dataString
            startEngine = scriptedExtra(intent) { it.getStringExtra("engine") }
            startExtras = scriptedExtra(intent) { LaunchExtras.of(it) }
            startChapter = chapterOf(intent)
            askCancel = intent?.getBooleanExtra(StudioRunService.EXTRA_ASK_CANCEL, false) == true
        }
        // A Studio run the system stopped is not resumed here: it is offered by its own prompt once the app is open
        // (see StudioRunPromptViewModel), and starts only if the user says so.

        // A scripted debug launch (adb extras) drives the screen itself: a system dialog would take its taps.
        // Not only on a fresh start: the first start sets the per-app language (AppLocale.init), which recreates this
        // activity at once and cancelled the first instance's ask before it was made.
        askingNotifications = savedInstanceState?.getBoolean(ASKING_NOTIFICATIONS) == true
        if (startEngine == null && startExtras?.any != true) lifecycleScope.launch { askNotificationsOnce() }
        // A font's transfer follows the same Wi-Fi-only switch as a model or a language pack, and the picker says what
        // that means where he taps: on mobile data with the switch on the row waits for Wi-Fi and offers to go now, and
        // with the switch off it says the download will use his data before he taps it.
        val fontDownloads = FontDownloads(
            catalogueFonts.state, catalogueFonts::download, catalogueFonts::downloadNow, catalogueFonts::delete,
            metered = { DownloadNetwork.metered }, wifiOnly = { DownloadNetwork.wifiOnly },
        )
        setContent {
            // Only the three things this screen itself draws with. Collecting the whole Settings meant every write
            // anywhere in the app - a run's record, a notification flag, a download choice - recomposed the entire
            // navigation host, WebView screen included, for values that had not changed.
            val look by settingsRepo.settings
                .map { RootLook(it.appTheme, it.themeChosen, it.privateWindowTint) }
                .distinctUntilChanged()
                .collectAsState(initial = Settings().let { RootLook(it.appTheme, null, it.privateWindowTint) })
            // The bars' icons follow the theme the app was given, not the phone's night mode: enableEdgeToEdge() reads
            // the system setting, so a dark theme on a phone in light mode drew dark icons on the dark ground.
            LaunchedEffect(look.appTheme) {
                val light = !look.appTheme.dark
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            PanelglassTheme(theme = look.appTheme) {
                // Nothing that reads the library is drawn until the app knows it can read it: the check runs once at
                // start (PanelglassApp), so this is a frame or two of the theme's own background. A library that cannot
                // be read gets its own screen and nothing else, because every screen behind this one can write.
                val libraryState by databaseHealth.state.collectAsState()
                val update by updates.state.collectAsState()
                when (rootScreen(libraryState, look.themeChosen)) {
                    // The check is a read and one open, so this is normally a frame; a long migration is the one case
                    // it is visible, and a line of text is better than a screen that looks stuck. UNKNOWN keeps the same
                    // line rather than the blocked screen: it means the version could not be read this moment, which the
                    // open itself recovers, so a message saying the library cannot be read would be wrong about a file
                    // that is about to open.
                    // Nothing is drawn until the look has been read. [PanelglassTheme] is the light default until
                    // the settings answer, so a frame here is light paper at a user whose look is dark, and the line
                    // stays on it for as long as that read takes. The window's own background (the splash) is what
                    // shows instead, which is the one the phone's own mode already chose.
                    RootScreen.OPENING -> if (look.themeChosen != null) Opening()
                    RootScreen.THEME_CHOICE -> {
                        // A fresh install picks its look first; nothing else is reachable until it does.
                        ThemeChoiceScreen(onPick = { picked -> lifecycleScope.launch { settingsRepo.setAppTheme(picked) } })
                    }
                    RootScreen.LIBRARY -> {
                        CompositionLocalProvider(LocalFontDownloads provides fontDownloads) {
                            PanelglassMain(
                                startUrl, startEngine, startExtras, startChapter,
                                privateWindowTint = look.privateWindowTint, askCancel = askCancel,
                                // His call: from outside the window the close is immediate and wipes, with no question. The
                                // wipe runs here because the parked window's WebView is already gone, and the marker it leaves
                                // makes a kill mid-close finish the job at the next start.
                                preparePrivateWindow = {
                                    PrivateBrowserStores.forDevice(this, privatePatches).store.open()
                                },
                                onCloseParkedPrivate = {
                                    PrivateWindowSession.clearParked()
                                    // A window with a profile of its own is closed by deleting that profile; the app-wide
                                    // clears are for the fallback store, where the window shares the app's own cookies.
                                    val isolated = PrivateBrowserStores.forDevice(this, privatePatches).store.isolated
                                    // The marker is written before this lambda returns, so a kill in the next few
                                    // milliseconds still owes the wipe; everything the wipe does runs off the click's own
                                    // thread, which is what kept the window from closing while it ran.
                                    PrivateWipePending.mark(this, isolated)
                                    CoroutineScope(Dispatchers.IO).launch {
                                        PrivateWipePending.closeParked(this@MainActivity, isolated = isolated) {
                                            CoroutineScope(Dispatchers.IO).launch { privatePatches.clear() }
                                        }
                                    }
                                },
                            )
                        }
                        // A newer release from GitHub, over whatever screen is open (AppUpdates; once a day, never in debug).
                        UpdateHost(update, updates)
                        firstDownloads?.let { items ->
                            FirstDownloadsDialog(items, onDownload = ::startFirstDownloads, onLater = { firstDownloads = null })
                        }
                    }
                    // The three states that are known to be wrong for this build, named one by one so the list is the
                    // compiler's to check and not a reader's to trust: a state added later has to be given a screen
                    // here rather than silently inheriting this one.
                    RootScreen.BLOCKED -> {
                        // Nothing is imported, exported or deleted until the file can be read, and the update offer is
                        // the way out when a newer build wrote it.
                        DatabaseBlockedScreen(libraryState!!, onCheckForUpdates = updates::checkNow)
                        UpdateHost(update, updates)
                    }
                }
            }
        }
        // The reader's graph, bridge script and a spare WebView (with Chromium's first start) are prepared once the
        // first frame is up, so the site tap does not pay for them inside its transition.
        window.decorView.post { readerWarmup.schedule(this); updates.checkOnStart() }
    }

    override fun onDestroy() {
        readerWarmup.release(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The newest intent is the one this activity is on: without this, getIntent() kept answering with the one
        // the app was launched with, and a recreation read that instead of the chapter or page just opened.
        setIntent(intent)
        chapterOf(intent)?.let { startChapter = it }
        askCancel = intent.getBooleanExtra(StudioRunService.EXTRA_ASK_CANCEL, false)
        val url = scriptedExtra(intent) { it.getStringExtra("url") } ?: intent.dataString
        if (!url.isNullOrBlank()) {
            startUrl = url
            startEngine = scriptedExtra(intent) { it.getStringExtra("engine") }
            startExtras = scriptedExtra(intent) { LaunchExtras.of(it) }
        }
    }

    /** The chapter in a Studio run notification's intent; null for any other start. */
    private fun chapterOf(intent: Intent?): Long? =
        intent?.getLongExtra(StudioRunService.EXTRA_CHAPTER, -1L)?.takeIf { it > 0 }

    /**
     * The activity is exported, so any app can start it: in a release build the scripted-run extras are ignored,
     * or another app could switch the saved engine and auto-start a paid provider on a page of its choosing.
     */
    private fun <T> scriptedExtra(intent: Intent?, read: (Intent) -> T?): T? =
        if (intent != null && (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) read(intent) else null
}

/** Instance-state key: the notification dialog is up ([MainActivity.askNotificationsOnce]). */
private const val ASKING_NOTIFICATIONS = "askingNotifications"

/** Instance-state key: the launch intent's extras were already taken ([MainActivity.onCreate]). */
private const val LAUNCH_TAKEN = "launchTaken"

/**
 * What the activity's own composition reads out of [Settings]: the theme the app is drawn in, whether that look was
 * picked yet, and the private window's tint. Held as one value so a write to any other setting is not a change here.
 */
private data class RootLook(
    val appTheme: AppTheme,
    /** Null until the settings have been read: "not read yet" is not the same answer as "not chosen". See [rootScreen]. */
    val themeChosen: Boolean?,
    val privateWindowTint: PrivateWindowTint,
)

/** What the root draws, once the two answers it has to wait for are known. */
internal enum class RootScreen { OPENING, THEME_CHOICE, LIBRARY, BLOCKED }

/**
 * The screen the activity shows, from the two answers it waits for: whether the library can be read, and whether a look
 * has been picked yet.
 *
 * Both arrive asynchronously and either can be first, so "not picked yet" is only a fact once the settings have been
 * read: [themeChosen] is null until then, and the root keeps its opening line. A user who picked a look months ago must
 * never be shown the first-run picker because the two reads crossed - tapping it would write over the look he chose.
 *
 * The library's answer is not one question either. [DatabaseGate.State.UNKNOWN] means the version could not be read at
 * this moment, which the writable open itself recovers, so it is the same opening line rather than the blocked screen:
 * a message saying the library cannot be read would be wrong about a file that is about to open.
 */
internal fun rootScreen(library: DatabaseGate.State?, themeChosen: Boolean?): RootScreen = when (library) {
    // Nothing has answered yet: the probe reads the file's header and opens it once, and until it does the app is
    // opening its library rather than reporting on it.
    null -> RootScreen.OPENING
    // The version could not be read at this moment (a journal a killed process left behind, a lock, a file the platform
    // refused to open read-only). Not a reason to hold still: the writable open recovers it, and blocking here would
    // lock a recoverable library out of the app for good.
    DatabaseGate.State.UNKNOWN -> RootScreen.OPENING
    // Every answer that says this build cannot use this file, named one by one so a state added later has to be given
    // an answer here rather than inheriting one: written by a newer build (NEWER), a version with no migration path
    // (NO_PATH), a file that is not a database this app recognises (UNREADABLE), or an open that failed after the
    // header looked right (FAILED).
    DatabaseGate.State.NEWER, DatabaseGate.State.NO_PATH, DatabaseGate.State.FAILED,
    -> RootScreen.BLOCKED
    // The file can be used; the look decides the rest, and "not read yet" is not the same answer as "not chosen".
    DatabaseGate.State.OK -> when (themeChosen) {
        null -> RootScreen.OPENING
        false -> RootScreen.THEME_CHOICE
        true -> RootScreen.LIBRARY
    }
}

/**
 * The root's opening line: the library is being opened, or the look has not been read yet. One line of text is better
 * than a screen that looks stuck, and better than a screen drawn from an answer that has not arrived.
 */
@Composable
private fun Opening() {
    // The activity is edge to edge, so without this the first line the app shows sits under the clock and battery.
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Text(stringResource(R.string.db_opening), color = Tokens.InkSoft, modifier = Modifier.padding(20.dp))
    }
}

/**
 * Opens [route], keeping one copy of it on the back stack.
 *
 * A second tap on the same card before the first navigation lands pushed the same destination twice: two view models
 * over one chapter, two editors over one page, and back closing one onto the other instead of leaving. Every Studio
 * destination goes through here for that reason, the same way the reader's start URL and the notification's two
 * hand-offs already pass `launchSingleTop` themselves.
 */
internal fun NavHostController.open(route: String, options: NavOptionsBuilder.() -> Unit = {}) {
    navigate(route) { launchSingleTop = true; options() }
}

internal object Routes {
    const val SITES = "sites"
    const val HISTORY = "history"
    const val STUDIO = "studio"
    /** The batches that are running or paused, as their own tab. */
    const val RUNNING = "running"
    const val STUDIO_MANGA = "studio/manga/{id}"
    const val STUDIO_CHAPTER = "studio/chapter/{id}"
    /** [ImportSource] name; `manga` preselects where a new chapter goes, `chapter` appends to that chapter. */
    const val STUDIO_IMPORT = "studio/import?source={source}&manga={manga}&chapter={chapter}"
    const val STUDIO_REVIEW = "studio/review/{chapterId}?page={page}"
    /** One seam unit on its own screen; `unit` is the unit id, which is what the row and its layer are keyed by. */
    const val STUDIO_SEAM =
        "studio/seam/{chapterId}?$SEAM_UNIT_ARG={$SEAM_UNIT_ARG}&$SEAM_HOST_ARG={$SEAM_HOST_ARG}&$SEAM_BELOW_ARG={$SEAM_BELOW_ARG}"
    const val STUDIO_FONTS = "studio/fonts"

    /** The trash: what a delete removed, with restore and permanent delete. */
    const val STUDIO_TRASH = "studio/trash"

    /** The Mihon folder: the series and chapters a Mihon install holds on the card, read-only. */
    const val STUDIO_MIHON = "studio/mihon"
    const val STUDIO_EXPORT = "studio/export/{id}?chapter={chapter}"
    fun studioExport(mangaId: Long, chapterId: Long? = null) = "studio/export/$mangaId" + (chapterId?.let { "?chapter=$it" } ?: "")
    fun studioManga(id: Long) = "studio/manga/$id"
    fun studioReview(chapterId: Long, page: Int) = "studio/review/$chapterId?page=$page"
    /**
     * The unit's own screen, carrying the pair it joins as well as its id: the list that pressed it already knew the two
     * pages, and the screen must not have to find the unit again to know which pair it is looking at.
     */
    fun studioSeam(chapterId: Long, unitId: String, hostPageId: Long, belowPageId: Long) =
        "studio/seam/$chapterId?$SEAM_UNIT_ARG=" + Uri.encode(unitId) +
            "&$SEAM_HOST_ARG=$hostPageId&$SEAM_BELOW_ARG=$belowPageId"
    fun studioChapter(id: Long) = "studio/chapter/$id"
    fun studioImport(source: ImportSource, mangaId: Long? = null, chapterId: Long? = null) =
        "studio/import?source=${source.name}" + (mangaId?.let { "&manga=$it" } ?: "") + (chapterId?.let { "&chapter=$it" } ?: "")
    /** `key` names a provider whose key dialog should open on arrival (the reader's "set API key" hand-off). */
    const val SETTINGS = "settings?key={key}"
    const val READER = "reader?url={url}&engine={engine}&src={src}&tgt={tgt}&start={start}&site={site}&ext={ext}&private={private}"
    fun settings(keyFor: String? = null) = "settings" + (if (!keyFor.isNullOrBlank()) "?key=" + Uri.encode(keyFor) else "")
    /**
     * [siteId]: the library site that was tapped; the reader keeps its settings while it stays on that host.
     * [external]: the URL came from another app's intent, so the reader never translates it on open.
     */
    fun reader(
        url: String,
        engine: String? = null,
        launch: LaunchExtras? = null,
        siteId: Long? = null,
        external: Boolean = false,
    ) =
        "reader?url=" + Uri.encode(url) + (if (!engine.isNullOrBlank()) "&engine=" + Uri.encode(engine) else "") +
            (launch?.src?.let { "&src=" + Uri.encode(it) } ?: "") + (launch?.tgt?.let { "&tgt=" + Uri.encode(it) } ?: "") +
            (if (launch?.start == true) "&start=true" else "") + (if (siteId != null) "&site=$siteId" else "") +
            (if (external) "&ext=true" else "")

    /**
     * The private window, and the page it opens is deliberately not in here.
     *
     * The route survives a process death through Android's saved state, so a page carried in it comes back after a kill
     * - a private page the app kept. The page lives in [PrivateWindowSession]'s memory instead: same process, it opens;
     * after a kill there is nothing, and the Sites window is what he sees.
     */
    fun privateWindow() = "reader?private=true"
}

/** Scripted-run extras on the launch intent: `src`/`tgt` (`Lang` names) and `start` (auto-Start). Session only. */
data class LaunchExtras(val src: String?, val tgt: String?, val start: Boolean) {
    /** Whether the launch carried any of them (a scripted adb run), not just an empty set. */
    val any: Boolean get() = src != null || tgt != null || start

    companion object {
        fun of(intent: Intent?) = LaunchExtras(
            intent?.getStringExtra("src"), intent?.getStringExtra("tgt"), intent?.getBooleanExtra("start", false) == true,
        )
    }
}

@Composable
private fun PanelglassMain(
    startUrl: String? = null,
    startEngine: String? = null,
    startExtras: LaunchExtras? = null,
    startChapter: Long? = null,
    /** The Studio's notification asked for the batch's cancel question: the screen that holds it comes up. */
    askCancel: Boolean = false,
    /** The night the private window is drawn in. Its own setting, so it is passed in rather than read from the theme. */
    privateWindowTint: PrivateWindowTint = PrivateWindowTint.DEFAULT,
    /** Closing a parked private session from the Sites window: owned by the activity, which holds the wipe's stores. */
    onCloseParkedPrivate: () -> Unit = {},
    /** Clearing what a private window must not start with, before it opens. Owned by the activity for the same reason. */
    preparePrivateWindow: suspend () -> Unit = {},
) {
    val openScope = rememberCoroutineScope()
    // One private open at a time. The button that opens the window sits on a list row, and a second tap lands before the
    // first open has finished clearing the store and navigating: the two then clear it under the window the first tap
    // opened, which is the clear that logs him out of the page he came back to, and push the same screen twice.
    val openingPrivate = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val nav = rememberNavController()
    LaunchedEffect(startChapter) {
        startChapter?.let { nav.open(Routes.studioChapter(it)) { launchSingleTop = true } }
    }
    // The notification's Cancel asks instead of stopping: the question is a sheet on the Mihon screen, so that is where
    // the app opens. Nothing stops until one of its two answers is given there.
    LaunchedEffect(askCancel) {
        if (askCancel) nav.open(Routes.STUDIO_MIHON) { launchSingleTop = true }
    }
    LaunchedEffect(startUrl, startEngine, startExtras) {
        if (!startUrl.isNullOrBlank()) {
            // Every start URL comes from an intent, which any installed app can send.
            nav.navigate(Routes.reader(startUrl, startEngine, startExtras, external = true)) {
                launchSingleTop = true
            }
        }
    }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    // The Studio's list screens keep the bar; the import flow (and later the review editor) takes the full height.
    val showBar = route != null && !route.startsWith("reader") && !route.startsWith("studio/import") && !route.startsWith("studio/review") && !route.startsWith("studio/seam") && !route.startsWith("studio/export")

    // Phones keep the bottom pill bar; tablets, laptops and Chromebook windows get the rail on the left instead.
    val wide = widthClass().wide
    val tabs = listOf(
        NavTab(Routes.SITES, stringResource(UiR.string.nav_sites), Icons.AutoMirrored.Filled.ViewList),
        NavTab(Routes.HISTORY, stringResource(UiR.string.nav_history), Icons.Filled.History),
        NavTab(Routes.RUNNING, stringResource(UiR.string.running_tab), Icons.Filled.Autorenew),
        NavTab(Routes.STUDIO, stringResource(UiR.string.nav_studio), Icons.Filled.AutoStories),
        NavTab("settings", stringResource(UiR.string.nav_settings), Icons.Filled.Settings),
    )
    val selectedTab = if (route?.startsWith(Routes.STUDIO) == true) Routes.STUDIO else route?.substringBefore('?')
    val onTab: (String) -> Unit = nav::selectPanelglassTab

    Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AnimatedVisibility(
            visible = showBar && wide,
            enter = slideInHorizontally(initialOffsetX = { -it }, animationSpec = tween(250)) + fadeIn(animationSpec = tween(250)),
            exit = slideOutHorizontally(targetOffsetX = { -it }, animationSpec = tween(200)) + fadeOut(animationSpec = tween(200)),
        ) {
            NavRail(tabs, selectedTab, onTab)
        }
        Scaffold(
            modifier = Modifier.weight(1f),
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                AnimatedVisibility(
                    visible = showBar && !wide,
                    enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(250)) + fadeIn(animationSpec = tween(250)),
                    exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(200)) + fadeOut(animationSpec = tween(200)),
                ) {
                    PillNavBar(tabs = tabs, selected = selectedTab, onSelect = onTab)
                }
            },
        ) { padding ->
            // Only the tab screens sit above the pill bar. The reader pads its own bottom bar for the nav bar, and
            // padding the whole host would resize the WebView (a full page relayout) when the pill bar finishes sliding out.
            val tabPadding = Modifier.statusBarsPadding().padding(bottom = padding.calculateBottomPadding())
            // A batch the system stopped is offered here, once the app is open, and starts only if the user says so.
            val batchPrompt = hiltViewModel<StudioBatchPromptViewModel>()
            val pendingBatch by batchPrompt.prompt.collectAsState()
            LaunchedEffect(Unit) { batchPrompt.check() }
            pendingBatch?.let { state ->
                BatchResumeDialog(state = state, onContinue = batchPrompt::resume, onNotNow = batchPrompt::dismiss)
            }
            // A single chapter run the system stopped is offered on the same terms: nothing starts until he says so,
            // and "not now" leaves it where it stopped so the next open asks again.
            val runPrompt = hiltViewModel<StudioRunPromptViewModel>()
            val pendingRun by runPrompt.prompt.collectAsState()
            LaunchedEffect(Unit) { runPrompt.check() }
            pendingRun?.let { state ->
                ChapterResumeDialog(state = state, onContinue = runPrompt::resume, onNotNow = runPrompt::dismiss)
            }
            NavHost(
                nav, startDestination = Routes.SITES,
                modifier = Modifier.fillMaxSize(),
                enterTransition = { fadeIn(animationSpec = tween(220)) },
                exitTransition = { fadeOut(animationSpec = tween(180)) },
                popEnterTransition = { fadeIn(animationSpec = tween(220)) },
                popExitTransition = { fadeOut(animationSpec = tween(180)) },
            ) {
                composable(Routes.SITES) {
                    Column(tabPadding) {
                        LibraryScreen(
                            onOpen = { nav.navigate(Routes.reader(it)) { launchSingleTop = true } },
                            onOpenSite = { site -> nav.navigate(Routes.reader(site.url, siteId = site.id)) { launchSingleTop = true } },
                            onOpenPrivate = { url ->
                                // The window starts clean before it opens: on a device without profiles the app's jar
                                // is shared with ordinary browsing, so the clear has to run here, before the page's
                                // first request, and the navigation waits for it.
                                //
                                // A page he stepped out from is the exception, and the session answers for it: that
                                // window never closed, so clearing the jar before it reopens is what logged him out of
                                // the page he came back to. Only a window that is starting fresh is prepared.
                                //
                                // The latch is the second tap: one open at a time, so a double tap cannot clear the
                                // store under the window it just opened nor stack the window twice.
                                if (openingPrivate.compareAndSet(false, true)) {
                                    openScope.launch {
                                        try {
                                            if (!PrivateWindowSession.open(url)) preparePrivateWindow()
                                            nav.openPrivateWindow()
                                        } finally {
                                            openingPrivate.set(false)
                                        }
                                    }
                                }
                            },
                            onClosePrivate = onCloseParkedPrivate,
                        )
                    }
                }
                composable(Routes.HISTORY) { Column(tabPadding) { HistoryScreen(onOpen = { nav.navigate(Routes.reader(it)) { launchSingleTop = true } }) } }
                composable(Routes.STUDIO) {
                    Column(tabPadding) {
                        StudioHomeScreen(
                            onOpenManga = { nav.open(Routes.studioManga(it)) },
                            onImport = { nav.open(Routes.studioImport(it)) },
                            onOpenFonts = { nav.open(Routes.STUDIO_FONTS) },
                            onOpenMihon = { nav.open(Routes.STUDIO_MIHON) },
                            onReview = { chapterId, page -> nav.open(Routes.studioReview(chapterId, page)) },
                        )
                    }
                }
                composable(Routes.RUNNING) {
                    Column(tabPadding) {
                        OperationsScreen(onOpenSeries = { chapterId -> nav.open(Routes.studioChapter(chapterId)) })
                    }
                }
                composable(Routes.STUDIO_MANGA, arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                    Column(tabPadding) {
                        MangaScreen(
                            onBack = { nav.popBackStack() },
                            onOpenChapter = { nav.open(Routes.studioChapter(it)) },
                            onImport = { source, mangaId -> nav.open(Routes.studioImport(source, mangaId = mangaId)) },
                            onExport = { nav.open(Routes.studioExport(it)) },
                            // The sheet's thumbnail opens the page the chapter screen's own page tap opens.
                            onReview = { chapterId, page -> nav.open(Routes.studioReview(chapterId, page)) },
                        )
                    }
                }
                composable(Routes.STUDIO_CHAPTER, arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                    Column(tabPadding) {
                        ChapterScreen(
                            onBack = { nav.popBackStack() },
                            onAddImages = { nav.open(Routes.studioImport(ImportSource.IMAGES, chapterId = it)) },
                            onReview = { chapterId, page -> nav.open(Routes.studioReview(chapterId, page)) },
                            onOpenSeam = { chapterId, unitId, hostPageId, belowPageId ->
                                nav.open(Routes.studioSeam(chapterId, unitId, hostPageId, belowPageId))
                            },
                            onExport = { mangaId, chapterId -> nav.open(Routes.studioExport(mangaId, chapterId)) },
                            onOpenSettings = { engine -> nav.navigate(Routes.settings(engine?.name)) },
                        )
                    }
                }
                composable(
                    Routes.STUDIO_REVIEW,
                    arguments = listOf(
                        navArgument("chapterId") { type = NavType.StringType },
                        navArgument("page") { type = NavType.StringType; defaultValue = "0" },
                    ),
                ) {
                    // Full height: no pill bar, and the editor pads for the keyboard itself.
                    Column(Modifier.statusBarsPadding()) { ReviewScreen(onBack = { nav.popBackStack() }, onOpenFonts = { nav.open(Routes.STUDIO_FONTS) }) }
                }
                composable(
                    Routes.STUDIO_SEAM,
                    arguments = listOf(
                        navArgument("chapterId") { type = NavType.StringType },
                        navArgument(SEAM_UNIT_ARG) { type = NavType.StringType },
                    ),
                ) {
                    // Full height, like the page review: the light screen is the unit and its two answers, nothing else.
                    Column(Modifier.statusBarsPadding()) { SeamReviewScreen(onBack = { nav.popBackStack() }) }
                }
                composable(
                    Routes.STUDIO_EXPORT,
                    arguments = listOf(
                        navArgument("id") { type = NavType.StringType },
                        navArgument("chapter") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) {
                    // Full height: the flow keeps its total and buttons pinned at the bottom.
                    Column(Modifier.statusBarsPadding()) { ExportScreen(onBack = { nav.popBackStack() }) }
                }
                composable(Routes.STUDIO_FONTS) { Column(tabPadding) { FontsScreen(onBack = { nav.popBackStack() }) } }
                composable(Routes.STUDIO_TRASH) { Column(tabPadding) { TrashScreen(onBack = { nav.popBackStack() }) } }
                composable(Routes.STUDIO_MIHON) {
                    Column(tabPadding) {
                        MihonScreen(
                            onBack = { nav.popBackStack() },
                            onOpenChapter = { id -> nav.open(Routes.studioChapter(id)) },
                            onOpenFonts = { nav.open(Routes.STUDIO_FONTS) },
                        )
                    }
                }
                composable(
                    Routes.STUDIO_IMPORT,
                    arguments = listOf(
                        navArgument("source") { type = NavType.StringType; defaultValue = ImportSource.IMAGES.name },
                        navArgument("manga") { type = NavType.StringType; defaultValue = "" },
                        navArgument("chapter") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) { entry ->
                    val appending = !entry.arguments?.getString("chapter").isNullOrBlank()
                    Column(Modifier.statusBarsPadding()) {
                        ImportScreen(
                            onBack = { nav.popBackStack() },
                            onDone = { chapterId ->
                                // Pages added to a chapter go back to it; a new chapter opens in its place.
                                if (appending) nav.popBackStack()
                                else nav.open(Routes.studioChapter(chapterId)) { popUpTo(Routes.STUDIO_IMPORT) { inclusive = true } }
                            },
                        )
                    }
                }
                composable(Routes.SETTINGS, arguments = listOf(navArgument("key") { type = NavType.StringType; defaultValue = "" })) { entry ->
                    val keyFor = entry.arguments?.getString("key").orEmpty().ifBlank { null }
                    Column(tabPadding) {
                        SettingsScreen(
                            openKeyFor = keyFor,
                            onManageFonts = { nav.open(Routes.STUDIO_FONTS) },
                            onOpenTrash = { nav.open(Routes.STUDIO_TRASH) },
                        )
                    }
                }
                // Slide only, never a fade: an alpha layer over the WebView forces a full-screen offscreen buffer each
                // frame and the page's hardware draw does not land in it, so the reader showed up blank until the
                // animation ended.
                composable(
                    Routes.READER,
                    arguments = listOf(
                        navArgument("url") { type = NavType.StringType; defaultValue = "" },
                        navArgument("engine") { type = NavType.StringType; defaultValue = "" },
                        navArgument("src") { type = NavType.StringType; defaultValue = "" },
                        navArgument("tgt") { type = NavType.StringType; defaultValue = "" },
                        navArgument("start") { type = NavType.StringType; defaultValue = "" },
                        navArgument("site") { type = NavType.StringType; defaultValue = "" },
                        navArgument("ext") { type = NavType.StringType; defaultValue = "" },
                        navArgument("private") { type = NavType.StringType; defaultValue = "" },
                    ),
                    enterTransition = { slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(240)) },
                    exitTransition = { slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(200)) },
                    // Back from Settings: the reader is already there under the fading tab screen.
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = { slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(200)) },
                ) { entry ->
                    val url = entry.arguments?.getString("url").orEmpty()
                    val engine = entry.arguments?.getString("engine").orEmpty()
                    val privateWindow = entry.arguments?.getString("private") == "true"
                    // A private window opens on the page the session holds, not on anything the route remembers, and it
                    // says whether that page is one he stepped out of: a returned window is the same session, and the
                    // clear a fresh one needs before its first request would end it.
                    val page = PrivateWindowSession.pageToOpen(privateWindow, url)
                    val resuming = privateWindow && PrivateWindowSession.resumed
                    if (privateWindow && page == null) {
                        // Nothing to open: this route came back from a saved state, after a kill. Leaving is the fix,
                        // because a private window with no session is not one he can be in.
                        LaunchedEffect(Unit) { nav.returnToSites() }
                        return@composable
                    }
                    PrivateWindowPalette(privateWindow, privateWindowTint) {
                    ReaderScreen(
                        initialUrl = page.orEmpty(),
                        initialEngine = engine.ifBlank { null },
                        initialSrc = entry.arguments?.getString("src").orEmpty().ifBlank { null },
                        initialTgt = entry.arguments?.getString("tgt").orEmpty().ifBlank { null },
                        startNow = entry.arguments?.getString("start") == "true",
                        initialSiteId = entry.arguments?.getString("site")?.toLongOrNull(),
                        initialExternal = entry.arguments?.getString("ext") == "true",
                        initialPrivate = privateWindow,
                        initialResume = resuming,
                        onBack = { nav.returnToSites() },
                        onOpenKeySheet = { engine -> nav.navigate(Routes.settings(engine)) },
                    )
                    }
                }
            }
            SitesTabBack(nav, route)
        }
    }
}
