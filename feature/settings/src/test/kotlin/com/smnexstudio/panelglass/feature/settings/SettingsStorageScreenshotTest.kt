package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.ExternalResource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * Settings › Storage in all eight themes, as pictures. The cache-cap control is the newest row on that page and the one
 * that has to hold up in every theme, so each identity is drawn and written to `build/screenshots` rather than trusted
 * to look right.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h914dp-xxhdpi")
class SettingsStorageScreenshotTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain =
        RuleChain.outerRule(object : ExternalResource() { override fun after() = rig.close() }).around(compose)

    private lateinit var rig: SettingsRig

    @Test
    fun theStoragePageIsDrawnInEveryTheme() {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        val theme = mutableStateOf(AppTheme.DEFAULT)
        compose.setContent {
            // The direction follows the language, as the app's does: Robolectric gives the resources the qualifier's
            // locale but leaves the window left to right, so an Arabic capture without this draws Arabic words in a
            // left-to-right layout - a picture of a screen nobody will ever see.
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(theme.value) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.nav_sites)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        for (identity in AppTheme.entries) {
            theme.value = identity
            compose.waitForIdle()
            capture("settings-reader-cache-${identity.id}")
        }
        // The same cache rows on the Storage page, which now carries the cap too: back to the hub first.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText(compose.activity.getString(UiR.string.settings_storage)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        for (identity in AppTheme.entries) {
            theme.value = identity
            compose.waitForIdle()
            capture("settings-storage-cache-${identity.id}")
        }
    }

    /**
     * The same two pages in English, in the same state, so the pair reads as one screen in two languages.
     *
     * Only the default theme here: the eight themes are the Arabic test's job, and repeating them in English would
     * make sixteen pictures of the same rows instead of a pair.
     */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theStoragePageIsDrawnInEnglish() {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.nav_sites)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        capture("settings-reader-cache-en")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText(compose.activity.getString(UiR.string.settings_storage)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        capture("settings-storage-cache-en")
    }

    /** The settings hub, the screen every other page is reached from. */
    @Test
    fun theHubIsDrawnInArabic() = hub("settings-hub-ar")

    /** The same hub in English, in the same state. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theHubIsDrawnInEnglish() = hub("settings-hub-en")

    private fun hub(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.waitForIdle()
        capture(name)
    }

    /** The reader page in Arabic, the screen most of the reader settings live on. */
    @Test
    fun theReaderPageIsDrawnInArabic() = readerPage("settings-reader-ar")

    /** The same page in the same state in English, so the pair can be read as one screen in two languages. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theReaderPageIsDrawnInEnglish() = readerPage("settings-reader-en")

    private fun readerPage(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.nav_sites)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        capture(name)
    }

    /** The engine page in Arabic: the choice of engine and the model it runs, which every batch depends on. */
    @Test
    fun theEnginePageIsDrawnInArabic() = enginePage("settings-engine-ar")

    /** The same page in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theEnginePageIsDrawnInEnglish() = enginePage("settings-engine-en")

    private fun enginePage(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_engine)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        capture(name)
    }

    /**
     * The Custom AI row with a provider and a model saved, at the narrowest width the app is used at, which is the state
     * that read as broken: the name split over two lines ("Custom" then "AI") and the model id split mid-token
     * ("gpt-4.1-mi" then "ni"). The row keeps the name on one line and ends the subtitle with an ellipsis.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomAiRowIsDrawnInArabic() = customAiRow("settings-engine-custom-ar")

    /** The same row in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomAiRowIsDrawnInEnglish() = customAiRow("settings-engine-custom-en")

    private fun customAiRow(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        // The state his phone is in: the OpenAI address, a model id, and a key saved for it.
        runBlocking {
            rig.settings.setCustomBaseUrl("https://api.openai.com/v1")
            rig.settings.setModel(EngineId.CUSTOM, "gpt-4.1-mini")
            rig.registry.setKey(EngineId.CUSTOM, "sk-test-not-a-real-key")
        }
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_engine)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        // The row is on screen whole: its name on one line, its subtitle on the next.
        assertTrue(
            "the Custom AI row is not on the engine page",
            compose.onAllNodesWithText("Custom AI").fetchSemanticsNodes().isNotEmpty(),
        )
        capture(name)
    }

    /** The languages page in Arabic: what is translated and what it is translated into. */
    @Test
    fun theLanguagesPageIsDrawnInArabic() = languagesPage("settings-languages-ar")

    /** The same page in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theLanguagesPageIsDrawnInEnglish() = languagesPage("settings-languages-en")

    private fun languagesPage(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_languages)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        capture(name)
    }

    /** The appearance page in Arabic: the theme, the app's language and the type size. */
    @Test
    fun theAppearancePageIsDrawnInArabic() = page(UiR.string.set_page_appearance, "settings-appearance-ar")

    /** The same page in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theAppearancePageIsDrawnInEnglish() = page(UiR.string.set_page_appearance, "settings-appearance-en")

    /** The models page in Arabic: what is on the phone, what is not, and how big each one is. */
    @Test
    fun theModelsPageIsDrawnInArabic() = page(UiR.string.set_page_models, "settings-models-ar")

    /** The same page in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theModelsPageIsDrawnInEnglish() = page(UiR.string.set_page_models, "settings-models-en")

    /** The always-visible CPU control, even when neither engine is local and the backend is set to GPU. */
    @Test fun cpuThreadsAreDrawnWithGoogleAndGpu() {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        runBlocking {
            rig.settings.setReaderEngine(EngineId.GOOGLE)
            rig.settings.setBatchEngine(EngineId.GOOGLE)
            rig.settings.setQwenBackend(QwenBackend.GPU)
        }
        val vm = rig.vm()
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_models)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_cpu_threads_note)).performScrollTo()
        compose.waitForIdle()
        capture("settings-cpu-threads-ar")
    }

    /** The backup page in Arabic: what a backup holds, and the two ways to move it. */
    @Test
    fun theBackupPageIsDrawnInArabic() = page(UiR.string.set_page_backup, "settings-backup-ar")

    /** The same page in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theBackupPageIsDrawnInEnglish() = page(UiR.string.set_page_backup, "settings-backup-en")

    /**
     * The about page in Arabic: the update check, the credits and the source. The installed version comes from the app's
     * updater, which this frame's rig does not supply, so the version reads as its label with no number under it.
     */
    @Test
    fun theAboutPageIsDrawnInArabic() = page(UiR.string.set_page_about, "settings-about-ar") {
        // The capture showed "الإصدار" with no number after it and nothing failed: the row has to carry the version this
        // build has, so an empty one is a red test rather than a picture nobody questions.
        // Two rows quote the version (the version line and "What's new in <version>"), so ask that it is there at all,
        // not that it is alone.
        assertTrue(
            "the version row has to carry the version",
            compose.onAllNodesWithText(SettingsRig.TEST_VERSION, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    /** The same page in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theAboutPageIsDrawnInEnglish() = page(UiR.string.set_page_about, "settings-about-en") {
        // Two rows quote the version (the version line and "What's new in <version>"), so ask that it is there at all,
        // not that it is alone.
        assertTrue(
            "the version row has to carry the version",
            compose.onAllNodesWithText(SettingsRig.TEST_VERSION, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    /**
     * The Licences page itself: the 34 families, the preview subsets and their licence text live there, and About has
     * only the row into it, so the page a reader opens to check a font was never in a picture.
     */
    @Test
    fun theLicencesPageIsDrawnInArabic() {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_about)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_licences)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        capture("settings-licences-ar")
    }

    /** Opens one page from the hub by the name its row carries, then captures it. */
    private fun page(title: Int, name: String, check: () -> Unit = {}) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(title)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        check()
        capture(name)
    }

    /**
     * The block-list row while an update runs: it carries Cancel now, which is the one thing he can do to a fetch
     * that is already going. Held open by the rig, because the real fetch would finish before the frame was drawn.
     */
    @Test
    fun theRunningBlockListUpdateIsDrawnInArabic() = blockListRunning("settings-blocklist-running-ar")

    /** The same row in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theRunningBlockListUpdateIsDrawnInEnglish() = blockListRunning("settings-blocklist-running-en")

    private fun blockListRunning(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        rig.blockListHold = CompletableDeferred()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.nav_sites)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        vm.updateBlockLists()
        compose.waitForIdle()
        // The row sits below the fold on this page; the frame is of the row, so it has to be on screen to be captured.
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_block_lists)).performScrollTo()
        compose.waitForIdle()
        capture(name)
        rig.blockListHold!!.complete(Unit)
    }

    /**
     * The backup page with a save running: the line that says so now carries Cancel beside it. The write is held by
     * an output stream that blocks until this test lets it finish, because a real backup finishes before the frame
     * could be drawn.
     */
    @Test
    fun theRunningBackupIsDrawnInArabic() = backupRunning("settings-backup-running-ar")

    /** The same row in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theRunningBackupIsDrawnInEnglish() = backupRunning("settings-backup-running-en")

    /** The backup page after a stop: it says stopped, not failed, and offers the two ways again. */
    @Test
    fun theStoppedBackupIsDrawnInArabic() = backupStopped("settings-backup-stopped-ar")

    /** The same row in the same state in English. */
    @Test
    @Config(qualifiers = "en-rUS-ldltr-w411dp-h914dp-xxhdpi")
    fun theStoppedBackupIsDrawnInEnglish() = backupStopped("settings-backup-stopped-en")

    private fun backupRunning(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        val gate = java.util.concurrent.CountDownLatch(1)
        val held = object : java.io.ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                // Blocks the first chunk, which is where the save would otherwise be finished already.
                gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                super.write(b, off, len)
            }
        }
        val uri = android.net.Uri.parse("content://panelglass.test/backup.json")
        org.robolectric.Shadows.shadowOf(compose.activity.contentResolver).registerOutputStream(uri, held)
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_backup)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        vm.saveBackup(uri)
        compose.waitForIdle()
        capture(name)
        gate.countDown()
    }

    private fun backupStopped(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_backup)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        vm.saveBackup(android.net.Uri.fromFile(File(rig.root, "stopped.json")))
        vm.cancelBackup()
        // The save finishes on a thread the compose clock does not pump, so the frame waits for the answer itself:
        // captured too early, it shows Working and the picture would claim a state the screen never reached.
        val deadline = System.currentTimeMillis() + 5_000
        while (vm.backup.value is BackupUi.Working && System.currentTimeMillis() < deadline) Thread.sleep(10)
        // And the frame waits for the sentence itself, not just for the state: the flow's value changes a moment
        // before the composition that shows it is redrawn, and a capture in between shows the row it replaced.
        val stopped = compose.activity.getString(UiR.string.backup_stopped)
        compose.waitUntil(5_000) { compose.onAllNodesWithText(stopped).fetchSemanticsNodes().isNotEmpty() }
        capture(name)
    }

    /** The window is drawn into a bitmap directly: captureToImage waits for a redraw Robolectric never performs. */
    private fun capture(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        runCatching {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-failure.txt").writeText(e.stackTraceToString())
        }.getOrThrow()
    }
}
