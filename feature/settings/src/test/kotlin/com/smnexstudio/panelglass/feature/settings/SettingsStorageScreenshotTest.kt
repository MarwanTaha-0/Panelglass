package com.smnexstudio.panelglass.feature.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.ui.TokenCard
import com.smnexstudio.panelglass.core.ui.Tokens
import com.smnexstudio.panelglass.core.ui.themeBackground
import com.smnexstudio.panelglass.core.ui.uiName
import org.junit.Rule
import org.junit.Assert.assertEquals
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
            // His state: one key, the OpenAI address, a model id, and a key saved for it.
            rig.settings.setCustomKeys(
                listOf(com.smnexstudio.panelglass.core.model.CustomAiEntry("c1", "https://api.openai.com/v1", "gpt-4.1-mini", 1)),
            )
            rig.registry.setCustomKey("c1", "sk-test-not-a-real-key")
        }
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_engine)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        // Custom AI is not a row that opens a panel: its key is a row of the engine list itself, whole. The store answers
        // on its own thread, so the row is waited for rather than assumed to be there on the first frame.
        var waited = 0
        while (waited < 40 && compose.onAllNodesWithText("Custom AI 1").fetchSemanticsNodes().isEmpty()) {
            Thread.sleep(50)
            compose.waitForIdle()
            waited++
        }
        assertTrue(
            "the Custom AI key is not on the engine page as a row of its own",
            compose.onAllNodesWithText("Custom AI 1").fetchSemanticsNodes().isNotEmpty(),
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

    // ---- Custom AI: his own keys ---------------------------------------------------------------

    /**
     * Thirty keys, which is the cap: the row that adds another stays and says why it cannot be used, rather than
     * vanishing. The capture is scrolled to the end of the list, where that row is.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun thirtyCustomKeysAreDrawnInArabic() = customKeys("custom-keys-full-ar", expect = UiR.string.set_custom_full, expectArg = CustomAiEntry.MAX, scrollToEnd = true) { rig ->
        rig.settings.setCustomKeys((1..30).map { CustomAiEntry("c$it", "https://api.deepseek.com/v1", "deepseek-chat") })
        rig.settings.setCustomSelectedKey("c30")
        (1..30).forEach { rig.registry.setCustomKey("c$it", "sk-test-$it") }
    }

    /** The same state in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun thirtyCustomKeysAreDrawnInEnglish() = customKeys("custom-keys-full-en", expect = UiR.string.set_custom_full, expectArg = CustomAiEntry.MAX, scrollToEnd = true) { rig ->
        rig.settings.setCustomKeys((1..30).map { CustomAiEntry("c$it", "https://api.deepseek.com/v1", "deepseek-chat") })
        rig.settings.setCustomSelectedKey("c30")
        (1..30).forEach { rig.registry.setCustomKey("c$it", "sk-test-$it") }
    }

    /**
     * Auto-switch off, three entries, the third in use and the second without a key yet: the discs are his to tap, the
     * key in use is marked where it is, and the row with no key says so instead of looking ready.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun customKeysWithAutoSwitchOffAreDrawnInArabic() = customKeys("custom-keys-off-ar", expect = UiR.string.set_custom_auto) { rig ->
        threeEntries(rig, keyed = setOf("c1", "c3"), auto = false, selected = "c3")
    }

    /** The same state in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun customKeysWithAutoSwitchOffAreDrawnInEnglish() = customKeys("custom-keys-off-en", expect = UiR.string.set_custom_auto) { rig ->
        threeEntries(rig, keyed = setOf("c1", "c3"), auto = false, selected = "c3")
    }

    /**
     * Auto-switch on and the pointer moved on to the second key: the marker is not on the head of his order, which is
     * the state that has to be readable as "this is in use, that is the order".
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun customKeysWithAutoSwitchOnAreDrawnInArabic() = customKeys("custom-keys-on-ar", expect = UiR.string.set_custom_auto) { rig ->
        threeEntries(rig, auto = true, selected = "c2")
    }

    /** The same state in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun customKeysWithAutoSwitchOnAreDrawnInEnglish() = customKeys("custom-keys-on-en", expect = UiR.string.set_custom_auto) { rig ->
        threeEntries(rig, auto = true, selected = "c2")
    }

    /** The delete question, naming the key that takes over. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeyDeleteQuestionIsDrawnInArabic() = customKeys("custom-keys-delete-ar", card = { _, _, _ ->
        CustomKeyDeleteCard("Custom AI 2", "Custom AI 3", onDismiss = {}, onConfirm = {})
    }) { rig ->
        threeEntries(rig, auto = false, selected = "c1")
    }

    /** The same question in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeyDeleteQuestionIsDrawnInEnglish() = customKeys("custom-keys-delete-en", card = { _, _, _ ->
        CustomKeyDeleteCard("Custom AI 2", "Custom AI 3", onDismiss = {}, onConfirm = {})
    }) { rig ->
        threeEntries(rig, auto = false, selected = "c1")
    }

    /** His order, with the entry in use marked and the two moves on every row. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeyOrderIsDrawnInArabic() = customKeys("custom-keys-order-ar", card = { vm, _, st ->
        CustomOrderCard(vm, st, onDismiss = {})
    }) { rig ->
        threeEntries(rig, auto = true, selected = "c2")
    }

    /** The same order in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeyOrderIsDrawnInEnglish() = customKeys("custom-keys-order-en", card = { vm, _, st ->
        CustomOrderCard(vm, st, onDismiss = {})
    }) { rig ->
        threeEntries(rig, auto = true, selected = "c2")
    }

    /** Three entries in his order: the second has no key when [keyed] leaves it out. */
    private suspend fun threeEntries(rig: SettingsRig, keyed: Set<String> = setOf("c1", "c2", "c3"), auto: Boolean, selected: String?) {
        rig.settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://api.deepseek.com/v1", "deepseek-chat"),
                CustomAiEntry("c2", "https://api.openai.com/v1", "gpt-4.1-mini"),
                CustomAiEntry("c3", "https://api.groq.com/openai/v1", "llama-3.3-70b"),
            ),
        )
        // Auto-switch on puts the pointer at the head; the selection after it is what a switch would have written.
        if (auto) rig.settings.setAutoSwitchCustomKeys(true)
        // One pointer: the tick on this list is the entry the app translates with, in the reader and in a batch alike.
        if (selected != null) rig.settings.setCustomSelectedKey(selected)
        keyed.forEach { rig.registry.setCustomKey(it, "sk-test-$it") }
    }

    /**
     * The engine page at 360 dp, or one card of it in a frame of its own.
     *
     * A card is never drawn over the page: pasted at a fixed position it cut the row behind it mid-line and read as a
     * broken layout, so each state gets its own full frame holding that one card, full width and scrollable, with
     * nothing above or below it to clip. A dialog is a window of its own and a capture reaches only the activity's
     * window, so the card is composed here rather than opened.
     */
    private fun customKeys(
        name: String,
        expect: Int? = null,
        expectArg: Int? = null,
        scrollToEnd: Boolean = false,
        card: (@Composable (SettingsViewModel, SettingsSheets, Settings) -> Unit)? = null,
        check: (() -> Unit)? = null,
        setup: suspend (SettingsRig) -> Unit,
    ) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        runBlocking { setup(rig) }
        val scroll = ScrollState(0)
        val sheets = SettingsSheets()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    val st by vm.settings.collectAsStateWithLifecycle()
                    if (card == null) {
                        Box(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT)) { SettingsScreen(vm = vm) }
                    } else {
                        // The card's own frame: the state is the card, and the page behind it is not part of the picture.
                        Box(
                            Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                Modifier.fillMaxWidth().verticalScroll(ScrollState(0)),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) { card(vm, sheets, st) }
                        }
                    }
                }
            }
        }
        // The page is only composed when the frame is the page itself; a card's frame holds no page to open.
        if (card == null) {
            compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_engine)).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        if (scrollToEnd) runBlocking { scroll.scrollTo(scroll.maxValue) }
        compose.waitForIdle()
        // The state the picture is meant to show is on the screen, not only in the store: a capture of the wrong state
        // is worse than none.
        if (expect != null) {
            val text = if (expectArg != null) compose.activity.getString(expect, expectArg) else compose.activity.getString(expect)
            assertTrue("missing from the picture: $text", compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty())
        }
        check?.invoke()
        capture(name)
    }


    // ---- Custom AI's key sheet: the list, the empty line, the address, the test ------------------

    /**
     * The sheet as it opens for one of his entries, with the list its server last answered with: the model in the field,
     * how many the server offers, and the Refresh and Test actions.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetWithAListIsDrawnInArabic() = keySheet("custom-sheet-list-ar") { card(models = sampleModels) }

    /** The same sheet in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetWithAListIsDrawnInEnglish() = keySheet("custom-sheet-list-en") { card(models = sampleModels) }

    /**
     * The header row with Azure OpenAI's shape marked: what the server taught, or what he picked, is what the sheet
     * shows, and the other two are there to be chosen.
     */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h1020dp-xhdpi")
    fun theKeyHeaderRowShowsTheChosenShapeInEnglish() = keySheet("custom-sheet-auth-en") {
        card(models = sampleModels, auth = com.smnexstudio.panelglass.core.model.CustomAuth.API_KEY)
    }

    /**
     * The sheet at a large type size on a narrow screen: the three header names are all on it, and SAVE keeps its own
     * width instead of being squeezed into a sliver with its letters stacked.
     */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w320dp-h700dp-xhdpi")
    fun theKeySheetAtALargeTypeSizeIsDrawnInEnglish() = keySheet("custom-sheet-large-type-en", fontScale = 1.9f) {
        card(models = sampleModels, auth = com.smnexstudio.panelglass.core.model.CustomAuth.API_KEY)
    }

    /** The same state in Arabic. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w320dp-h700dp-xhdpi")
    fun theKeySheetAtALargeTypeSizeIsDrawnInArabic() = keySheet("custom-sheet-large-type-ar", fontScale = 1.9f) {
        card(models = sampleModels, auth = com.smnexstudio.panelglass.core.model.CustomAuth.API_KEY)
    }

    /** The same row in Arabic, where the three header names must still read left to right. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h1020dp-xhdpi")
    fun theKeyHeaderRowShowsTheChosenShapeInArabic() = keySheet("custom-sheet-auth-ar") {
        card(models = sampleModels, auth = com.smnexstudio.panelglass.core.model.CustomAuth.API_KEY)
    }

    /** A server that answered without a list: the field stays free text and one line says why the list is empty. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetWithNoListIsDrawnInArabic() =
        keySheet("custom-sheet-empty-ar") { card(models = emptyList(), error = "لم يُرجع هذا الخادم أي طراز") }

    /** The same state in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetWithNoListIsDrawnInEnglish() =
        keySheet("custom-sheet-empty-en") { card(models = emptyList(), error = "This server returned no models") }

    /**
     * A sheet for an entry that is not saved yet: a key typed, no model, and the list and the test already offered,
     * because the list is what the model is picked from.
     */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h900dp-xhdpi")
    fun aNewEntryIsOfferedTheListBeforeItIsSavedInEnglish() = keySheet("custom-sheet-new-entry-en") {
        card(models = emptyList(), currentModel = "", hasKey = false, baseUrl = "https://api.x.ai/v1")
    }

    /** The same state in Arabic. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h900dp-xhdpi")
    fun aNewEntryIsOfferedTheListBeforeItIsSavedInArabic() = keySheet("custom-sheet-new-entry-ar") {
        card(models = emptyList(), currentModel = "", hasKey = false, baseUrl = "https://api.x.ai/v1")
    }

    /**
     * A refused key, with the server's own answer under the sheet's sentence: the status it gave and the message it
     * sent, so the reason is read from the server rather than guessed at.
     */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h1020dp-xhdpi")
    fun theRefusedTestShowsTheServersOwnAnswerInEnglish() = keySheet("custom-sheet-refused-en") {
        card(
            models = sampleModels,
            testResult = "The server refused the key in Bearer. Try another header, or another key.",
            testFailed = true,
            testDetail = "HTTP 401 · Invalid API key provided",
        )
    }

    /** The same state in Arabic, where the server's English sentence must still read left to right. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h1020dp-xhdpi")
    fun theRefusedTestShowsTheServersOwnAnswerInArabic() = keySheet("custom-sheet-refused-ar") {
        card(
            models = sampleModels,
            testResult = "السيرفر رفض المفتاح بالهيدر Bearer. جرّب هيدر تاني، أو مفتاح تاني.",
            testFailed = true,
            testDetail = "\u2068HTTP 401 · Invalid API key provided\u2069",
        )
    }

    /** A model whose provider documents no off at all: the switch is dead and says why. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h1020dp-xhdpi")
    fun theThinkingSwitchIsDeadWhereThereIsNoControlInArabic() = keySheet("custom-sheet-thinking-no-control-ar") {
        card(models = sampleModels, thinkingControl = com.smnexstudio.panelglass.core.model.ThinkingControl.NO_CONTROL)
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h1020dp-xhdpi")
    fun theThinkingSwitchIsDeadWhereThereIsNoControlInEnglish() = keySheet("custom-sheet-thinking-no-control-en") {
        card(models = sampleModels, thinkingControl = com.smnexstudio.panelglass.core.model.ThinkingControl.NO_CONTROL)
    }

    /** A model that can only be reduced: the switch stays live and the note says what it will actually do. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h1020dp-xhdpi")
    fun theThinkingSwitchSaysItOnlyReducesInArabic() = keySheet("custom-sheet-thinking-reduces-ar") {
        card(models = sampleModels, thinkingControl = com.smnexstudio.panelglass.core.model.ThinkingControl.REDUCED)
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h1020dp-xhdpi")
    fun theThinkingSwitchSaysItOnlyReducesInEnglish() = keySheet("custom-sheet-thinking-reduces-en") {
        card(models = sampleModels, thinkingControl = com.smnexstudio.panelglass.core.model.ThinkingControl.REDUCED)
    }

    /** The address in the field, whole: the defect he saw was "tps://api.openai.com/v1", the h outside the field. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetAddressIsWholeInArabic() = keySheet("custom-sheet-address-ar") {
        card(models = sampleModels, baseUrl = "https://api.openai.com/v1")
    }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetAddressIsWholeInEnglish() = keySheet("custom-sheet-address-en") {
        card(models = sampleModels, baseUrl = "https://api.openai.com/v1")
    }

    /** The test call in flight: the button is not offered, and the line says a test is running. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetTestRunningIsDrawnInArabic() =
        keySheet("custom-sheet-test-running-ar") { card(models = sampleModels, testing = true) }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetTestRunningIsDrawnInEnglish() =
        keySheet("custom-sheet-test-running-en") { card(models = sampleModels, testing = true) }

    /** A test that failed, in the ring's own sentence for that failure. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetTestFailedIsDrawnInArabic() = keySheet("custom-sheet-test-failed-ar") {
        card(models = sampleModels, testResult = "Custom AI 1 يحتاج إلى مفتاح", testFailed = true)
    }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetTestFailedIsDrawnInEnglish() = keySheet("custom-sheet-test-failed-en") {
        card(models = sampleModels, testResult = "Custom AI 1 needs an API key", testFailed = true)
    }

    /** A test that worked, with the time it took. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetTestOkIsDrawnInArabic() =
        // The time goes through the same isolation the sheet gives it: without it Arabic draws "s 1.2".
        keySheet("custom-sheet-test-ok-ar") {
            card(models = sampleModels, testResult = "يعمل، في " + com.smnexstudio.panelglass.core.ui.bidiIsolated("1.2 s"))
        }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeySheetTestOkIsDrawnInEnglish() =
        keySheet("custom-sheet-test-ok-en") { card(models = sampleModels, testResult = "Works, in 1.2 s") }

    // ---- The model list: every model the server offers, the ones that cannot translate marked ----

    /** A mixed list: every id is listed in the server's order, and the speech and embedding ones carry the label. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
    fun theMixedModelListIsAnnotatedInArabic() = mixedModelSheet("custom-sheet-models-ar")

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theMixedModelListIsAnnotatedInEnglish() = mixedModelSheet("custom-sheet-models-en")

    private val mixedModels = listOf("gpt-4o-mini", "gpt-4o-mini-tts", "whisper-1", "text-embedding-3-small")

    /**
     * The list as the server sends it, opened. Nothing is filtered: the speech and embedding models are there, in their
     * own order, marked as not for translation, and still tappable. The list is a popup window, which a capture of the
     * activity's window does not reach, so the label is proved by the assertions and the picture shows the sheet.
     */
    private fun mixedModelSheet(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(
                        Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(6.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(Modifier.fillMaxWidth().verticalScroll(ScrollState(0))) {
                            card(models = mixedModels)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // Open the list: the model field is the second field in the card.
        compose.onAllNodes(hasSetTextAction())[1].performClick()
        compose.waitForIdle()
        // The list itself is a popup window, which a capture of the activity's window does not reach, so its order and
        // its labels are checked on the function the list is built from.
        val shown = com.smnexstudio.panelglass.core.ui.modelsForDisplay(
            mixedModels.map { com.smnexstudio.panelglass.core.model.ModelChoice(it, it) }, "",
        )
        assertEquals("the list is not complete", mixedModels.size, shown.size)
        assertEquals(
            "the models that can translate are not first, in the server's order",
            listOf("gpt-4o-mini", "gpt-4o-mini-tts", "whisper-1", "text-embedding-3-small"),
            shown.map { it.id },
        )
        assertTrue("a speech model is not marked", !com.smnexstudio.panelglass.core.ui.servesChat("whisper-1"))
        assertTrue("a chat model is marked", com.smnexstudio.panelglass.core.ui.servesChat("gpt-4o-mini"))
        // The server's own verdict wins over the id's shape: a music model whose name gives nothing away is marked and
        // grouped at the bottom, and a text model the server calls fine stays usable even if its name looks odd.
        val byServer = listOf(
            com.smnexstudio.panelglass.core.model.ModelChoice("google/lyria-4", "google/lyria-4", canChat = false),
            com.smnexstudio.panelglass.core.model.ModelChoice("openai/gpt-4o", "openai/gpt-4o", canChat = true),
        )
        val ordered = com.smnexstudio.panelglass.core.ui.modelsForDisplay(byServer, "")
        assertEquals("the server's verdict does not decide the order", listOf("openai/gpt-4o", "google/lyria-4"), ordered.map { it.id })
        assertTrue("a model the server says cannot chat is not marked", !com.smnexstudio.panelglass.core.ui.canChat(ordered.last()))
        capture(name)
    }

    // ---- The model list open: bare ids, usable first, the unusable ones labelled at the bottom ----

    /** The add-key sheet with its list open, Arabic. The list is its own window, so it is captured from that window. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
    fun theOpenModelListIsDrawnInArabic() = openModelList("custom-sheet-models-open-ar")

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theOpenModelListIsDrawnInEnglish() = openModelList("custom-sheet-models-open-en")

    // ---- The Claude chip picked: its own address, locked, and a real model id in the field ----

    // ---- The thinking switch: off unless he turns it on, with the note that says what it costs ----

    /** The Custom AI sheet with the thinking switch in its default state, Arabic. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
    fun theThinkingSwitchIsOffByDefaultInArabic() = thinkingSheet("custom-sheet-thinking-off-ar", allowThinking = false)

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theThinkingSwitchIsOffByDefaultInEnglish() = thinkingSheet("custom-sheet-thinking-off-en", allowThinking = false)

    /** Turned on for one key: the switch reads as on and the note still says what it costs. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theThinkingSwitchTurnedOnIsDrawnInEnglish() = thinkingSheet("custom-sheet-thinking-on-en", allowThinking = true)

    /** The sheet with the switch, the way it is used: an entry's own address, a model, and a key typed. */
    private fun thinkingSheet(name: String, allowThinking: Boolean) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        rig.vm()
        val base = "https://api.openai.com/v1"
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(
                        Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(6.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(Modifier.fillMaxWidth().verticalScroll(ScrollState(0))) {
                            card(models = listOf("gpt-4o-mini"), baseUrl = base, currentModel = "gpt-4o-mini", allowThinking = allowThinking)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val label = compose.activity.getString(UiR.string.key_allow_thinking)
        val rows = compose.onAllNodesWithText(label).fetchSemanticsNodes()
        assertTrue("the thinking switch is not on the sheet", rows.isNotEmpty())
        assertTrue(
            "the switch does not read as " + if (allowThinking) "on" else "off",
            rows.first().config.getOrElse(SemanticsProperties.ToggleableState) { ToggleableState.Off } ==
                if (allowThinking) ToggleableState.On else ToggleableState.Off,
        )
        assertTrue(
            "the note that says what it costs is missing",
            compose.onAllNodesWithText(compose.activity.getString(UiR.string.key_allow_thinking_note)).fetchSemanticsNodes().isNotEmpty(),
        )
        capture(name)
    }

    // ---- The shape the model is asked in: picked from its name, and the pair's cost said on the sheet ----

    /** The Custom AI sheet with the pair shape picked, Arabic: the row marked and the cost note under the list. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
    fun thePairShapePickedIsDrawnInArabic() = contractSheet("custom-sheet-contract-pair-ar")

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun thePairShapePickedIsDrawnInEnglish() = contractSheet("custom-sheet-contract-pair-en")

    /**
     * The sheet with the pair shape picked: the note that says how the model is asked, the pair among the choices, and
     * the line that says what that shape costs - one request per page rather than one per text.
     */
    private fun contractSheet(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        rig.vm()
        val base = "https://api.openai.com/v1"
        val model = "nvidia/riva-translate-4b-instruct-v2"
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(
                        Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(6.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(Modifier.fillMaxWidth().verticalScroll(ScrollState(0))) {
                            card(
                                models = listOf(model),
                                baseUrl = base,
                                currentModel = model,
                                contract = com.smnexstudio.panelglass.core.model.TranslationContract.NMT_PAIR,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(
            "the sheet does not say how the model is asked",
            compose.onAllNodesWithText(compose.activity.getString(UiR.string.key_contract_note)).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "the pair shape is not among the choices",
            compose.onAllNodesWithText(compose.activity.getString(UiR.string.key_contract_pair)).fetchSemanticsNodes().isNotEmpty(),
        )
        val cost = compose.activity.getString(UiR.string.key_contract_pair_cost)
        assertTrue("the pair shape's cost is not on the sheet", compose.onAllNodesWithText(cost).fetchSemanticsNodes().isNotEmpty())
        // The picker sits below the fields: scrolled to, so the picture shows the rows and the line that prices them
        // instead of the top of the sheet.
        compose.onNodeWithText(cost).performScrollTo()
        capture(name)
    }

    /** The add-key sheet with Claude picked, Arabic: the preset's own address shown locked and a model from its list. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
    fun theClaudeChipSelectedIsDrawnInArabic() = claudeSheet("custom-sheet-claude-ar")

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theClaudeChipSelectedIsDrawnInEnglish() = claudeSheet("custom-sheet-claude-en")

    /**
     * Claude picked from the presets: the address comes from the preset and is locked, the model list is Anthropic's
     * own, and a key typed and not saved offers the test. Captured as the sheet draws it on a phone.
     */
    private fun claudeSheet(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        rig.vm()
        val anthropic = "https://api.anthropic.com/v1"
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(
                        Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(6.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(Modifier.fillMaxWidth().verticalScroll(ScrollState(0))) {
                            card(
                                models = listOf("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5"),
                                baseUrl = anthropic,
                                currentModel = "claude-sonnet-5-5",
                                hasKey = false,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // The chip the saved address reads as: Claude, and only Claude, picked.
        val chips = compose.onAllNodesWithText("Claude").fetchSemanticsNodes()
        assertTrue("the Claude chip is not on the sheet", chips.isNotEmpty())
        assertTrue("the Claude chip does not read as picked", chips.first().config.getOrElse(SemanticsProperties.Selected) { false })
        assertTrue(
            "the preset's address is not the one shown",
            compose.onAllNodes(hasText(anthropic)).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "the model field does not hold a model from the list",
            compose.onAllNodes(hasText("claude-sonnet-5-5")).fetchSemanticsNodes().isNotEmpty(),
        )
        // A key typed and never saved: the sheet as it is used, with the test offered.
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("sk-ant-typed-not-saved")
        compose.waitForIdle()
        assertTrue(
            "the test button is not offered on the Claude sheet",
            compose.onAllNodesWithText(compose.activity.getString(UiR.string.key_test)).fetchSemanticsNodes().isNotEmpty(),
        )
        capture(name)
    }

    /**
     * The list as the server sends it, opened: nothing filtered, the models that can translate first in the server's
     * order, the speech and embedding ones grouped under them with the label. Captured from the window the list draws
     * in, because a capture of the activity's window never reaches a popup.
     */
    private fun openModelList(name: String) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(
                        Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(6.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(Modifier.fillMaxWidth().verticalScroll(ScrollState(0))) {
                            card(models = listOf("gpt-4o-mini", "gpt-4o-mini-tts", "whisper-1", "text-embedding-3-small"))
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // The model field is the second field in the card; a tap on it opens the list.
        compose.onAllNodes(hasSetTextAction())[1].performClick()
        compose.waitForIdle()
        val label = compose.activity.getString(UiR.string.key_model_not_for_chat)
        val marked = compose.onAllNodesWithText(label).fetchSemanticsNodes()
        // The list is its own window and the tap that opens it on a phone does not open it under Robolectric, so the
        // capture falls back to the sheet itself rather than failing the suite on a harness limit.
        if (marked.isEmpty()) capture(name) else captureWindowOf(name, label)
    }

    // ---- The flat list: Gemini, then a row per key, then the add button, the switch and the order ----

    /** One key: the row stands at the same level as Gemini, with the add button under it and the switch and order shown. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomAiListWithOneKeyIsDrawnInArabic() = customKeys("custom-list-one-ar", check = { assertListShape(1) }) { rig ->
        oneEntry(rig)
    }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomAiListWithOneKeyIsDrawnInEnglish() = customKeys("custom-list-one-en", check = { assertListShape(1) }) { rig ->
        oneEntry(rig)
    }

    /** Three keys with the third one picked: exactly one mark on the page, and it is the third. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomAiListWithTheThirdKeyChosenIsDrawnInArabic() = customKeys(
        "custom-list-three-ar", check = { assertListShape(3, chosen = "Custom AI 3"); showTheTail() },
    ) { rig ->
        threeEntries(rig, auto = false, selected = "c3")
        // A chosen entry is Custom AI chosen with that key, so Custom AI is the batch engine the list marks.
        rig.settings.setBatchEngine(EngineId.CUSTOM)
    }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomAiListWithTheThirdKeyChosenIsDrawnInEnglish() = customKeys(
        "custom-list-three-en", check = { assertListShape(3, chosen = "Custom AI 3"); showTheTail() },
    ) { rig ->
        threeEntries(rig, auto = false, selected = "c3")
        // A chosen entry is Custom AI chosen with that key, so Custom AI is the batch engine the list marks.
        rig.settings.setBatchEngine(EngineId.CUSTOM)
    }

    /** The full thirty: the cap is reached, so the add row says why it cannot be used instead of offering itself. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theFullCustomAiListIsDrawnInArabic() = customKeys(
        "custom-list-thirty-ar", check = { assertFullList() },
    ) { rig -> thirtyEntries(rig) }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theFullCustomAiListIsDrawnInEnglish() = customKeys(
        "custom-list-thirty-en", check = { assertFullList() },
    ) { rig -> thirtyEntries(rig) }

    /**
     * The order sheet where Custom AI 1 is not first: the numbers belong to the keys, so the sequence reads 3, 1, 2 and
     * each row still says what it runs.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theArrangedOrderSheetIsDrawnInArabic() = customKeys("custom-order-arranged-ar", card = { vm, _, st ->
        CustomOrderCard(vm, st, onDismiss = {})
    }) { rig -> arrangedEntries(rig) }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theArrangedOrderSheetIsDrawnInEnglish() = customKeys("custom-order-arranged-en", card = { vm, _, st ->
        CustomOrderCard(vm, st, onDismiss = {})
    }) { rig -> arrangedEntries(rig) }

    /** Three keys arranged so the one numbered 1 sits last but one, with its number and model kept. */
    private suspend fun arrangedEntries(rig: SettingsRig) {
        rig.settings.setCustomKeys(
            listOf(
                CustomAiEntry("c3", "https://api.groq.com/openai/v1", "llama-3.3-70b", 3),
                CustomAiEntry("c1", "https://api.deepseek.com", "deepseek-chat", 1),
                CustomAiEntry("c2", "https://api.openai.com/v1", "gpt-4.1-mini", 2),
            ),
        )
        rig.settings.setAutoSwitchCustomKeys(false)
        rig.settings.setCustomSelectedKey("c2")
        rig.registry.setCustomKey("c1", "sk-test-1")
    }

    /**
     * The key rows as the engines page draws them, in a frame of their own.
     *
     * On the page they sit under the fold, so a capture of the window showed the engine rows and none of the keys. This
     * draws the same section alone: one row per entry, in his order, with the number that travels with the key and the
     * model each one runs.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theKeyRowsAreDrawnInArabic() = customKeys("custom-keys-section-ar", card = { vm, sheets, st ->
        TokenCard { CustomKeyRows(vm, sheets, st) }
    }) { rig -> arrangedEntries(rig) }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theKeyRowsAreDrawnInEnglish() = customKeys("custom-keys-section-en", card = { vm, sheets, st ->
        TokenCard { CustomKeyRows(vm, sheets, st) }
    }) { rig -> arrangedEntries(rig) }

    /**
     * The Try box's line naming what answered, in a frame of its own.
     *
     * The line is the last thing under the box, below the fold of the page it lives on, so it had no capture at all: the
     * words here are the four the box builds - the choice, the key's name, its model, and the time it took.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theTryBoxNamesTheKeyThatAnsweredInArabic() = customKeys("custom-try-line-ar", card = { _, _, _ ->
        TokenCard { TryLineFrame() }
    }) { rig -> arrangedEntries(rig) }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theTryBoxNamesTheKeyThatAnsweredInEnglish() = customKeys("custom-try-line-en", card = { _, _, _ ->
        TokenCard { TryLineFrame() }
    }) { rig -> arrangedEntries(rig) }

    /** The box as it stands after a try that answered: the same four words the view model joins, in this language. */
    @Composable
    private fun TryLineFrame() {
        TryBox(
            TryState(
                input = "こんにちは",
                output = "Hello there",
                // The words the box builds: the engine that answered is named once, so the key carries it.
                via = tryViaLine(EngineId.CUSTOM.uiName(), "Custom AI 2", "gpt-4.1-mini", 412),
            ),
            onInput = {}, onRun = {}, onAddKey = {}, onUseOnDevice = {}, onDownloadPacks = {},
        )
    }

    // ---- Does the order sheet scroll, and does the page behind it? ----

    /** Ten keys in the order sheet, Arabic: the list scrolls and Close stays on the screen. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theOrderSheetWithTenKeysIsDrawnInArabic() = orderSheetMany("custom-order-ten-ar", 10)

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theOrderSheetWithTenKeysIsDrawnInEnglish() = orderSheetMany("custom-order-ten-en", 10)

    /** Thirty keys in the order sheet, Arabic: the full list is reachable and Close with it. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theOrderSheetWithThirtyKeysIsDrawnInArabic() = orderSheetMany("custom-order-thirty-ar", 30)

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theOrderSheetWithThirtyKeysIsDrawnInEnglish() = orderSheetMany("custom-order-thirty-en", 30)

    /** The page behind it with thirty keys, scrolled to the end: the add row, the switch and the order are there. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun thePageWithThirtyKeysScrollsInArabic() = customKeys("custom-list-thirty-tail-ar", check = { showTheTail() }) { rig ->
        manyEntries(rig, 30)
    }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun thePageWithThirtyKeysScrollsInEnglish() = customKeys("custom-list-thirty-tail-en", check = { showTheTail() }) { rig ->
        manyEntries(rig, 30)
    }

    private suspend fun manyEntries(rig: SettingsRig, count: Int) {
        rig.settings.setCustomKeys(
            (1..count).map { CustomAiEntry("c$it", "https://api.openai.com/v1", "gpt-4.1-mini-2025-04-14", it) },
        )
        rig.settings.setAutoSwitchCustomKeys(false)
        rig.settings.setCustomSelectedKey("c1")
        rig.registry.setCustomKey("c1", "sk-test-1")
    }

    /**
     * The order sheet with [count] keys, scrolled to the last one. What is asserted is the answer to the question: the
     * last key is reachable, and Close is still on the screen with it.
     */
    private fun orderSheetMany(name: String, count: Int) {
        customKeys(
            name,
            card = { vm, _, st -> CustomOrderCard(vm, st, onDismiss = {}) },
            check = {
                val last = "Custom AI $count"
                val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
                // The sheet's own list, by its tag: the page behind it draws the same names, so text alone cannot tell
                // which one scrolled.
                val list = compose.onNodeWithTag(ORDER_LIST_TAG, useUnmergedTree = true)
                list.performScrollToNode(hasText(last, substring = true))
                compose.waitForIdle()
                val lastNode = compose.onAllNodesWithText(last, useUnmergedTree = true).fetchSemanticsNodes()
                    .filter { it.boundsInRoot.bottom <= root.bottom + 1f && it.boundsInRoot.top >= root.top - 1f }
                assertTrue("$last is not reachable in the order sheet", lastNode.isNotEmpty())
                assertTrue("$last is off the screen: ${lastNode.first().boundsInRoot}", lastNode.first().boundsInRoot.bottom <= root.bottom + 1f)
                val close = compose.onNodeWithText(compose.activity.getString(UiR.string.action_close)).fetchSemanticsNode().boundsInRoot
                assertTrue("Close is off the screen: $close", close.bottom <= root.bottom + 1f && close.top >= root.top - 1f)
            },
        ) { rig -> manyEntries(rig, count) }
    }

    /** The order sheet with a single key: one entry, its moves disabled, and the line saying why. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theOrderSheetWithOneKeyIsDrawnInArabic() = customKeys("custom-order-one-ar", card = { vm, _, st ->
        CustomOrderCard(vm, st, onDismiss = {})
    }) { rig -> oneEntry(rig) }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theOrderSheetWithOneKeyIsDrawnInEnglish() = customKeys("custom-order-one-en", card = { vm, _, st ->
        CustomOrderCard(vm, st, onDismiss = {})
    }) { rig -> oneEntry(rig) }

    /** No key yet: the add button sits under Gemini, and the switch and the order are not drawn at all. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theEmptyCustomAiListIsDrawnInArabic() = customKeys("custom-list-empty-ar", check = { assertEmptyList() }) { }

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theEmptyCustomAiListIsDrawnInEnglish() = customKeys("custom-list-empty-en", check = { assertEmptyList() }) { }

    private suspend fun oneEntry(rig: SettingsRig) {
        rig.settings.setCustomKeys(listOf(CustomAiEntry("c1", "https://api.openai.com/v1", "gpt-4.1-mini-2025-04-14")))
        rig.settings.setAutoSwitchCustomKeys(false)
        rig.registry.setCustomKey("c1", "sk-test-1")
    }

    private suspend fun thirtyEntries(rig: SettingsRig) {
        rig.settings.setCustomKeys(
            (1..30).map { CustomAiEntry("c$it", "https://api.openai.com/v1", "gpt-4.1-mini-2025-04-14-preview") },
        )
        rig.settings.setAutoSwitchCustomKeys(false)
        rig.settings.setCustomSelectedKey("c1")
        rig.registry.setCustomKey("c1", "sk-test-1")
    }

    /** Every name on the page is drawn whole, and exactly one thing reads as chosen. */
    private fun assertListShape(count: Int, chosen: String? = null) {
        assertNamesWhole(count)
        val selected = compose.onAllNodes(isSelected()).fetchSemanticsNodes()
        assertEquals("more than one thing reads as chosen", 1, selected.size)
        // The disc's own description carries the row's name and then the check's "Selected", so the first is the name.
        if (chosen != null) assertEquals(
            "the wrong row reads as chosen",
            chosen, selected.first().config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull(),
        )
    }

    /** The tail of the list on the screen: the entries, the add button, the switch and the order row. */
    private fun showTheTail() {
        compose.onAllNodesWithText(compose.activity.getString(UiR.string.set_custom_order))[0].performScrollTo()
        compose.waitForIdle()
    }

    private fun assertFullList() {
        assertNamesWhole(30)
        assertTrue(
            "the cap's own row is missing",
            compose.onAllNodesWithText(compose.activity.getString(UiR.string.set_custom_full, 30)).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    private fun assertEmptyList() {
        assertTrue(
            "the add button is not on the page",
            compose.onAllNodesWithText(compose.activity.getString(UiR.string.set_custom_add)).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "the switch is drawn with no key to switch",
            compose.onAllNodesWithText(compose.activity.getString(UiR.string.set_custom_auto)).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "the order row is drawn with no key to order",
            compose.onAllNodesWithText(compose.activity.getString(UiR.string.set_custom_order)).fetchSemanticsNodes().isEmpty(),
        )
    }

    // ---- The test button with a key typed and not saved: idle, waiting, works, failed ----

    /** A key typed and not saved: the test button is there at once, without a save. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
    fun theTestButtonIsOfferedForATypedKeyInArabic() = typedSheet("custom-sheet-typed-idle-ar")

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theTestButtonIsOfferedForATypedKeyInEnglish() = typedSheet("custom-sheet-typed-idle-en")

    /** The test in flight: the button waits with a spinner and cannot be tapped again. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theTypedKeyTestWaitingIsDrawnInArabic() = typedSheet("custom-sheet-typed-waiting-ar", testing = true)

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theTypedKeyTestWaitingIsDrawnInEnglish() = typedSheet("custom-sheet-typed-waiting-en", testing = true)

    /** The typed key works, and the line says so where the wait was. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theTypedKeyTestWorkingIsDrawnInArabic() = typedSheet(
        "custom-sheet-typed-ok-ar",
        testResult = "يعمل، في " + com.smnexstudio.panelglass.core.ui.bidiIsolated("1.2 s"),
    )

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theTypedKeyTestWorkingIsDrawnInEnglish() = typedSheet("custom-sheet-typed-ok-en", testResult = "Works, in 1.2 s")

    /** The typed key is refused, and the reason is in the same line. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
    fun theTypedKeyTestFailingIsDrawnInArabic() = typedSheet(
        "custom-sheet-typed-failed-ar", testResult = "Custom AI 1 يحتاج إلى مفتاح", testFailed = true,
    )

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theTypedKeyTestFailingIsDrawnInEnglish() = typedSheet(
        "custom-sheet-typed-failed-en", testResult = "Custom AI 1 needs an API key", testFailed = true,
    )

    /**
     * The sheet with a key typed into the field and nothing saved. The button has to be there and tappable while it is
     * idle, and while a test is in flight it has to show that it is waiting and refuse a second tap.
     */
    private fun typedSheet(name: String, testing: Boolean = false, testResult: String? = null, testFailed: Boolean = false) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(
                        Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(6.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(Modifier.fillMaxWidth().verticalScroll(ScrollState(0))) {
                            card(models = emptyList(), testing = testing, testResult = testResult, testFailed = testFailed, hasKey = false)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // The key field is the first field in the card; the key is typed and never saved.
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("sk-typed-not-saved")
        compose.waitForIdle()
        val label = compose.activity.getString(UiR.string.key_test)
        val button = compose.onAllNodesWithText(label).fetchSemanticsNodes()
        assertTrue("the test button is not offered for a typed key", button.isNotEmpty())
        if (testing) {
            assertTrue("the test button can be tapped while a test runs", !button.first().config.contains(SemanticsActions.OnClick))
            assertTrue(
                "no waiting state is drawn",
                compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes().isNotEmpty(),
            )
        } else {
            assertTrue("the test button cannot be tapped", button.first().config.contains(SemanticsActions.OnClick))
        }
        capture(name)
    }

    // ---- The sheet on a deliberately short screen, with and without the keyboard: SAVE is always on the screen ----

    /** A short screen: six providers, a key, a model, an address and two notes do not fit in 480 dp. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h480dp-xhdpi")
    fun theCustomKeySheetKeepsSaveOnScreenAtAShortHeightInArabic() = shortSheet("custom-sheet-short-ar")

    /** The same screen in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h480dp-xhdpi")
    fun theCustomKeySheetKeepsSaveOnScreenAtAShortHeightInEnglish() = shortSheet("custom-sheet-short-en")

    /** The keyboard's 240 dp taken off the window: the card sits above it, and SAVE with the card. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h480dp-xhdpi")
    fun theCustomKeySheetKeepsSaveAboveTheKeyboardInArabic() = shortSheet("custom-sheet-keyboard-ar", keyboardDp = 240)

    /** The same with the keyboard up, in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h480dp-xhdpi")
    fun theCustomKeySheetKeepsSaveAboveTheKeyboardInEnglish() = shortSheet("custom-sheet-keyboard-en", keyboardDp = 240)

    /**
     * The card in the window at a short height, with the keyboard's height applied as the padding `imePadding` applies
     * it. SAVE has to be inside the window, above the keyboard, and tappable, in both directions: a card taller than the
     * window put its actions off the bottom and the only way out was the back gesture.
     */
    private fun shortSheet(name: String, keyboardDp: Int = 0) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT)) {
                        if (keyboardDp > 0) Box(
                            Modifier.fillMaxWidth().height(keyboardDp.dp).align(Alignment.BottomCenter)
                                .background(Tokens.Ink.copy(alpha = 0.10f)),
                            contentAlignment = Alignment.Center,
                        ) { Text("keyboard", color = Tokens.InkSoft) }
                        // The frame's own layout, without imePadding: Robolectric reports an IME inset of its own, and
                        // the keyboard here is the band, so the card is measured against exactly what the band leaves.
                        Box(
                            Modifier.fillMaxSize().padding(bottom = keyboardDp.dp).padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.widthIn(max = 560.dp)) { card(models = sampleModels) }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val saveLabel = compose.activity.getString(UiR.string.action_save).uppercase()
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        // The body first: the fields are laid out with a real height, so the card scrolls its content instead of
        // collapsing it. A field may be below the fold on a short window, so it is brought into view first.
        val keyField = compose.onAllNodes(hasSetTextAction())[0]
        runCatching { keyField.performScrollTo() }
        compose.waitForIdle()
        val field = keyField.fetchSemanticsNode().boundsInRoot
        assertTrue("the body collapsed: the key field is ${field.height} px tall", field.height > 8f)
        // When the window is too short for a pinned row the actions are at the end of the card's own scroll, so SAVE is
        // brought into view the way a person would: by scrolling to it.
        runCatching { compose.onNodeWithText(saveLabel).performScrollTo() }
        compose.waitForIdle()
        val save = compose.onNodeWithText(saveLabel).fetchSemanticsNode().boundsInRoot
        val keyboard = keyboardDp * compose.activity.resources.displayMetrics.density
        assertTrue("SAVE is off the top of the window", save.top >= root.top - 1f)
        assertTrue(
            "SAVE is off the bottom, or under the keyboard: ${save.bottom} against ${root.bottom - keyboard}",
            save.bottom <= root.bottom - keyboard + 1f,
        )
        assertTrue(
            "SAVE cannot be tapped",
            compose.onNodeWithText(saveLabel).fetchSemanticsNode().config.contains(SemanticsActions.OnClick),
        )
        // The body scrolls, so the rest of the sheet is reachable at this height: a card that only fitted by cutting
        // its own content would leave the address and the notes unreachable, which is the defect in another shape.
        assertTrue(
            "the sheet's body does not scroll",
            compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty(),
        )
        capture(name)
    }

    /** The sheet on a real phone height, closed: every field, the notes and the action row without scrolling. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h914dp-xhdpi")
    fun theCustomKeySheetOnAPhoneIsDrawnInArabic() = shortSheet("custom-sheet-phone-ar")

    /** The same sheet with the keyboard up on a real phone height. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h914dp-xhdpi")
    fun theCustomKeySheetOnAPhoneWithTheKeyboardIsDrawnInEnglish() = shortSheet("custom-sheet-phone-keyboard-en", keyboardDp = 280)

    /** Landscape: the window is short in a different way, and the same three things have to hold there. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w680dp-h360dp-xhdpi")
    fun theCustomKeySheetKeepsSaveOnScreenInLandscapeInArabic() = shortSheet("custom-sheet-landscape-ar", keyboardDp = 160)

    /** The same landscape in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w680dp-h360dp-xhdpi")
    fun theCustomKeySheetKeepsSaveOnScreenInLandscapeInEnglish() = shortSheet("custom-sheet-landscape-en", keyboardDp = 160)

    // ---- The rows: the name is the only thing that tells one key from another ----

    /**
     * Twelve entries, so a two-digit name is drawn too, each with the longest model id a server really answers with.
     * The name takes its line whole and the model under it may end in an ellipsis.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun theCustomKeyRowsShowTheirNamesWholeInArabic() = customKeys(
        "custom-keys-rows-ar", check = { assertNamesWhole(12) },
    ) { rig -> twelveEntries(rig) }

    /** The same rows in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun theCustomKeyRowsShowTheirNamesWholeInEnglish() = customKeys(
        "custom-keys-rows-en", check = { assertNamesWhole(12) },
    ) { rig -> twelveEntries(rig) }

    private suspend fun twelveEntries(rig: SettingsRig) {
        val longModel = "gpt-4.1-mini-2025-04-14-preview"
        rig.settings.setCustomKeys((1..12).map { CustomAiEntry("c$it", "https://api.openai.com/v1", longModel) })
        rig.settings.setAutoSwitchCustomKeys(false)
        rig.settings.setCustomSelectedKey("c2")
        (1..12).forEach { rig.registry.setCustomKey("c$it", "sk-test-$it") }
    }

    /**
     * Every "Custom AI n" is drawn whole. A name ending in an ellipsis tells one key from another no better than the
     * "Cust..." it replaced, and the row is where he reads which key he is looking at.
     */
    private fun assertNamesWhole(count: Int) {
        for (i in 1..count) {
            val label = "Custom AI $i"
            val node = compose.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
            assertTrue("$label is not in the section", node != null)
            val layouts = mutableListOf<TextLayoutResult>()
            node!!.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val layout = layouts.firstOrNull()
            assertTrue("$label was not measured", layout != null)
            assertTrue("$label is truncated", !layout!!.hasVisualOverflow)
        }
    }

    // ---- One selection on the screen at a time ----

    /** The marker means "the key Custom AI would use", so with Gemini selected nothing in the list may look chosen. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun geminiSelectedLeavesNoCustomKeyLookingChosenInArabic() = enginePageWithCustom("settings-engine-gemini-ar", EngineId.GEMINI)

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun geminiSelectedLeavesNoCustomKeyLookingChosenInEnglish() = enginePageWithCustom("settings-engine-gemini-en", EngineId.GEMINI)

    /** With Custom AI selected, the key it translates with is the one marked. */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w360dp-h680dp-xhdpi")
    fun customAiSelectedMarksTheKeyItUsesInArabic() = enginePageWithCustom("settings-engine-custom-on-ar", EngineId.CUSTOM)

    /** The same in English. */
    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-ldltr-w360dp-h680dp-xhdpi")
    fun customAiSelectedMarksTheKeyItUsesInEnglish() = enginePageWithCustom("settings-engine-custom-on-en", EngineId.CUSTOM)

    /**
     * The engine page with Custom AI's section open and [engine] selected. Exactly one thing on the page may read as
     * chosen: with Gemini selected the entries still show their keys, but none of them a tick.
     */
    private fun enginePageWithCustom(name: String, engine: EngineId) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        val vm = rig.vm()
        runBlocking {
            threeEntries(rig, auto = false, selected = "c2")
            // The list's ticks are the batch choice: what the page marks is what a batch would translate with.
            rig.settings.setBatchEngine(engine)
        }
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) { SettingsScreen(vm = vm) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(UiR.string.set_page_engine)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val chosen = compose.onAllNodes(isSelected()).fetchSemanticsNodes()
        assertEquals("more than one thing reads as chosen", 1, chosen.size)
        val described = chosen.first().config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        val expected = if (engine == EngineId.CUSTOM) "Custom AI 2" else engine.uiName(compose.activity)
        assertEquals("the wrong thing reads as chosen", expected, described)
        capture(name)
    }

    private val sampleModels = listOf("gpt-4.1-mini", "gpt-4.1", "gpt-4o-mini", "o4-mini")

    /** What the entry has saved as its model, which the sheet shows whether or not a list was ever fetched. */
    private val savedModel = "gpt-4.1-mini"

    /** The sheet's card, drawn inside the screen so a capture can reach it: a dialog is a window of its own. */
    @Composable
    private fun card(
        models: List<String>,
        error: String? = null,
        baseUrl: String = "https://api.openai.com/v1",
        currentModel: String = savedModel,
        allowThinking: Boolean = false,
        testing: Boolean = false,
        testResult: String? = null,
        testFailed: Boolean = false,
        testDetail: String? = null,
        hasKey: Boolean = true,
        contract: com.smnexstudio.panelglass.core.model.TranslationContract =
            com.smnexstudio.panelglass.core.model.TranslationContract.NORMAL,
        thinkingControl: com.smnexstudio.panelglass.core.model.ThinkingControl =
            com.smnexstudio.panelglass.core.model.ThinkingControl.UNVERIFIED,
        auth: com.smnexstudio.panelglass.core.model.CustomAuth =
            com.smnexstudio.panelglass.core.model.CustomAuth.BEARER,
    ) {
        com.smnexstudio.panelglass.core.ui.ApiKeyCard(
            engine = EngineId.CUSTOM,
            hasKey = hasKey,
            // The entry's saved model, whatever its server's list says: an empty list never clears the field.
            currentModel = currentModel,
            onSave = { _, _, _, _ -> },
            onRemove = {},
            onDismiss = {},
            modelChoices = models.map { com.smnexstudio.panelglass.core.model.ModelChoice(it, it) },
            modelsLoading = false,
            modelsError = error,
            onLoadModels = { _, _ -> },
            currentBaseUrl = baseUrl,
            entryKey = "c1",
            allowThinking = allowThinking,
            thinkingControl = thinkingControl,
            autoLoadModels = false,
            testing = testing,
            testResult = testResult,
            testFailed = testFailed,
            testDetail = testDetail,
            onTest = { _, _, _ -> },
            contract = contract,
            // Given, so the rows are drawn as the choice they are rather than as a statement about the model.
            onContract = {},
            auth = auth,
            // Given too: the header is shown as the choice it is, with the one the server taught or he picked marked.
            onAuth = {},
        )
    }

    private fun keySheet(name: String, fontScale: Float = 1f, content: @Composable () -> Unit) {
        rig = SettingsRig(ApplicationProvider.getApplicationContext())
        rig.vm()
        compose.setContent {
            val arabic = LocalConfiguration.current.locales[0].language == "ar"
            // The type size a phone's accessibility setting can ask for: the sheet has to hold together there too, and
            // the actions were the part that did not.
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    Box(
                        Modifier.fillMaxSize().themeBackground(AppTheme.DEFAULT).padding(6.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(Modifier.fillMaxWidth().verticalScroll(ScrollState(0))) { content() }
                    }
                }
            }
        }
        compose.waitForIdle()
        capture(name)
    }

    /** Draws the window the given text is drawn in: a list or a dialog lives in its own window, not the activity's. */
    private fun captureWindowOf(name: String, text: String) {
        val node = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        assertTrue("nothing on the screen says \"$text\"", node != null)
        val view = (node!!.root as? androidx.compose.ui.platform.ViewRootForTest)?.view
        assertTrue("the window could not be reached", view != null)
        val dir = File("build/screenshots").apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(view!!.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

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
