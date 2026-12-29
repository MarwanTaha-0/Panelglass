package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.CustomProvider
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.TranslationNotes
import com.smnexstudio.panelglass.core.ui.uiName
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import com.smnexstudio.panelglass.core.ui.bidiIsolated
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The Settings hub and its pages over a real view model ([SettingsRig]: in-memory database and DataStore, no network):
 * the hub says what each page holds and finds any setting by name; every page's rows save their choice, and Back
 * returns to the hub. Compose on Robolectric (JUnit 4 via vintage), at phone width: one page at a time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    /**
     * Closes the database only after the compose rule has disposed the screen (rules wrap `@After`): a screen still
     * collecting from a closed database would fail a later test.
     */
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() { override fun after() = rig.close() }).around(compose)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SettingsRig

    @Before fun setUp() { rig = SettingsRig(context) }

    private val DEFAULT_FIRST_LINE = TranslationNotes.DEFAULT.lineSequence().first()

    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun current() = runBlocking { rig.settings.current() }

    /**
     * The node's own click, once the node is on screen.
     *
     * A sheet or dialog still animating in under Robolectric would miss an injected touch, so the click goes through
     * the node's own action rather than an injected one. The node also has to exist first: privacyAndLicencesOpenInsideTheApp
     * tapped the Privacy row before the hub had drawn it and failed on CI with "could not find any node that satisfies
     * (Text contains 'Privacy') && (OnClick is defined)" (run 644), a tap before draw rather than a wrong tap. Waiting
     * here covers every tap in this class instead of one test at a time; if the node never appears, the action below
     * still fails with Compose's own message naming the matcher.
     */
    private fun SemanticsNodeInteraction.tap() {
        var waited = 0
        while (waited < 100) {
            compose.waitForIdle()
            if (runCatching { assertExists() }.isSuccess) break
            Thread.sleep(50)
            waited++
        }
        performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun screen(openKeyFor: String? = null) {
        val vm = rig.vm()
        compose.setContent { SettingsScreen(openKeyFor = openKeyFor, vm = vm) }
    }

    /**
     * The node that both shows [text] and takes the click.
     *
     * Asking for the text alone can land on a label inside the row rather than the row itself, and tapping that throws
     * IllegalArgumentException because it has no click action - which is how privacyAndLicencesOpenInsideTheApp failed
     * once on CI. Asking for the click as well makes the selection the one the tap needs.
     */
    private fun clickableWithText(text: String) = compose.onNode(hasText(text) and hasClickAction())

    /** Opens a page from the hub by its row's title. */
    private fun open(titleRes: Int) = clickableWithText(s(titleRes)).tap()

    private fun back() = compose.onNode(hasContentDescription(s(UiR.string.cd_back)) and hasClickAction()).tap()

    /** Waits for [done], letting real time pass between checks (DataStore and Room answer on their own threads). */
    private fun eventually(done: () -> Boolean) {
        repeat(100) {
            compose.waitForIdle()
            if (done()) return
            Thread.sleep(50)
        }
        compose.waitForIdle()
        assertTrue("condition not met within 5 s", done())
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    /** The notes editor (the Try box has a text field too, on another page). */
    private fun notesField() = compose.onNode(hasSetTextAction() and hasText(DEFAULT_FIRST_LINE, substring = true))

    /** The switch row labelled [label] (the row is the switch: one control carrying its label). */
    private fun switchOf(label: String) = compose.onNode(isToggleable() and hasText(label))

    @Test fun theHubSaysWhatEachPageHolds() {
        screen()
        compose.onNodeWithText(s(UiR.string.settings_title)).assertExists()
        assertTrue(shown(EngineId.GOOGLE.uiName(context)))
        // The language names are isolated runs inside the sentence, so a Latin name keeps its own order on an Arabic screen.
        assertTrue(shown(bidiIsolated(Lang.JA.uiName()) + " → " + bidiIsolated(Lang.EN.uiName())))
        // The default is Replace, and the hub prints the mode's own label.
        assertTrue(shown(s(UiR.string.studio_sfx_replace)))
        assertTrue(shown(s(UiR.string.update_version, "")))
    }

    @Test fun searchFindsARowAndOpensItsPage() {
        screen()
        // The field is waited for rather than taken on the next line: onNode throws when the screen has not settled on
        // one text field yet, which is what this test died on - IllegalArgumentException with no node to type into.
        eventually { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
        compose.onNode(hasSetTextAction()).performTextReplacement(s(UiR.string.qwen_backend).take(6))
        eventually { shown(s(UiR.string.qwen_backend)) }
        compose.onNodeWithText(s(UiR.string.qwen_backend)).tap()
        eventually { shown(s(UiR.string.set_models_translation)) }
    }

    @Test fun keyboardGoOpensTheOnlySettingsResult() {
        screen()
        val row = s(UiR.string.qwen_backend)
        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement(row)
        eventually { shown(row) }
        field.performImeAction()
        eventually { shown(s(UiR.string.set_models_translation)) }
    }

    @Test fun cpuThreadsSearchAlwaysFindsTheModelsRow() {
        screen()
        val row = s(UiR.string.set_cpu_threads)
        // A partial query, so the search box's own text is not the row's label.
        compose.onNode(hasSetTextAction()).performTextReplacement(row.take(6))
        eventually { shown(row) }
        clickableWithText(row).tap()
        eventually { shown(s(UiR.string.set_models_translation)) }
        clickableWithText(row).assertExists()
    }

    @Test fun cpuThreadsRowIsVisibleWithBothEnginesOnGoogleAndTheBackendOnGpu() {
        runBlocking {
            rig.settings.setReaderEngine(EngineId.GOOGLE)
            rig.settings.setBatchEngine(EngineId.GOOGLE)
            rig.settings.setQwenBackend(QwenBackend.GPU)
            rig.settings.setLocalCpuThreads(null)
        }
        screen()
        open(UiR.string.set_page_models)
        eventually { shown(s(UiR.string.qwen_backend_gpu_note)) }
        val row = clickableWithText(s(UiR.string.set_cpu_threads))
        row.assertExists()
        compose.onNodeWithText(s(UiR.string.set_cpu_threads_note)).assertExists()
        val unspecified = s(UiR.string.set_cpu_threads_auto)
        assertTrue(shown(unspecified))
        row.tap()
        // The background settings row also carries the current value. The option carries the value alone.
        val unspecifiedOption = compose.onNode(hasText(unspecified) and hasClickAction() and !hasText(s(UiR.string.set_cpu_threads)))
        eventually { runCatching { unspecifiedOption.assertExists() }.isSuccess }
    }

    /** The system Back during a search clears it and stays in Settings; it never leaves for another tab. */
    @Test fun backClearsTheSearchFirst() {
        screen()
        compose.onNode(hasSetTextAction()).performTextReplacement(s(UiR.string.qwen_backend).take(6))
        eventually { shown(s(UiR.string.set_search_results)) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        eventually { !shown(s(UiR.string.set_search_results)) && shown(s(UiR.string.section_translation)) }
        assertFalse(compose.activity.isFinishing)
    }

    /** A page opened from the results returns to them. */
    @Test fun backFromAResultReturnsToTheResults() {
        screen()
        compose.onNode(hasSetTextAction()).performTextReplacement(s(UiR.string.qwen_backend).take(6))
        compose.onNodeWithText(s(UiR.string.qwen_backend)).tap()
        eventually { shown(s(UiR.string.set_models_translation)) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        eventually { shown(s(UiR.string.set_search_results)) }
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun searchSaysWhenNothingMatches() {
        screen()
        compose.onNode(hasSetTextAction()).performTextReplacement("zzqqzz")
        // The query is an isolated run in the sentence, since it can be in any language.
        eventually { shown(s(UiR.string.set_search_none, bidiIsolated("zzqqzz"))) }
    }

    @Test fun backReturnsToTheHub() {
        screen()
        open(UiR.string.nav_sites)
        eventually { shown(s(UiR.string.set_lettering)) }
        back()
        eventually { shown(s(UiR.string.set_group_app)) }
    }

    /** TalkBack can name every button and switch, on the hub and on every page. */
    @Test fun everyControlHasALabel() {
        screen()
        compose.waitForIdle()
        assertEquals("hub", emptyList<String>(), compose.unlabelledControls())
        for (page in listOf(
            UiR.string.set_page_engine, UiR.string.set_page_languages, UiR.string.set_page_models, UiR.string.nav_sites,
            UiR.string.nav_studio, UiR.string.settings_storage, UiR.string.set_page_appearance, UiR.string.set_page_about,
        )) {
            open(page)
            compose.waitForIdle()
            assertEquals(s(page), emptyList<String>(), compose.unlabelledControls())
            back()
        }
    }

    @Test fun aThemeTappedIsSavedAndMarked() {
        screen()
        open(UiR.string.set_page_appearance)
        compose.onNodeWithText(s(UiR.string.theme_tag_panel_pop)).tap()
        eventually { current().appTheme == AppTheme.PANEL_POP }
        compose.onAllNodesWithText(s(UiR.string.theme_tag_panel_pop)).onFirst().assertExists()
    }

    /**
     * The one switch that starts a page by itself, and it is off until he turns it on.
     *
     * It is not a site's switch: one tap here covers every site, and a page that starts on its own spends tokens without
     * a tap, which is why it ships closed.
     */
    @Test fun translatingAPageWhenItOpensIsHisToTurnOn() {
        screen()
        open(UiR.string.nav_sites)
        assertFalse("a page starts translating on its own before he asked for it", current().translateOnOpen)
        switchOf(s(UiR.string.set_translate_on_open)).performScrollTo().tap()
        eventually { current().translateOnOpen }
        switchOf(s(UiR.string.set_translate_on_open)).performScrollTo().tap()
        eventually { !current().translateOnOpen }
    }

    @Test fun studioRunsCanWaitForTheCharger() {
        screen()
        open(UiR.string.nav_studio)
        assertFalse(current().studioOnlyWhileCharging)
        switchOf(s(UiR.string.studio_only_charging)).tap()
        eventually { current().studioOnlyWhileCharging }
    }

    @Test fun theSourceLanguagePickedIsSaved() {
        screen()
        open(UiR.string.set_page_languages)
        compose.onNodeWithText(s(UiR.string.lang_translate_from)).tap()
        compose.onNodeWithText(Lang.KO.uiName()).tap()
        eventually { current().defaultSourceLang == Lang.KO }
        eventually { shown(Lang.KO.uiName() + " → " + Lang.EN.uiName()) }
    }

    @Test fun theSwapButtonTradesTheLanguages() {
        screen()
        open(UiR.string.set_page_languages)
        compose.onNodeWithContentDescription(s(UiR.string.set_swap)).tap()
        eventually { current().defaultSourceLang == Lang.EN && current().defaultTargetLang == Lang.JA }
    }

    @Test fun soundEffectsCanBeKept() {
        screen()
        open(UiR.string.set_page_languages)
        compose.onNodeWithText(s(UiR.string.studio_sfx_keep)).tap()
        eventually { current().sfxMode == SfxMode.SKIP }
        eventually { shown(s(UiR.string.studio_sfx_keep_note)) }
    }

    @Test fun notesAreSavedAsTheyAreTyped() {
        screen()
        open(UiR.string.set_page_languages)
        notesField().performTextReplacement("Keep honorifics.\nShort lines.")
        compose.mainClock.advanceTimeBy(1_000) // the editor saves half a second after typing stops
        eventually { current().translationNotes == "Keep honorifics.\nShort lines." }
    }

    /** Notes the user empties stay empty, and Reset brings the shipped default back. */
    @Test fun clearedNotesStayEmptyUntilReset() {
        screen()
        open(UiR.string.set_page_languages)
        notesField().performTextReplacement("")
        compose.mainClock.advanceTimeBy(1_000)
        eventually { current().translationNotes == "" }
        compose.onNodeWithText(s(UiR.string.set_notes_reset)).tap()
        eventually { current().translationNotes == TranslationNotes.DEFAULT }
    }

    @Test fun adBlockingAndTheDailyUpdateCheckAreSwitches() {
        screen()
        val adBlock = current().adBlockDefault
        val autoCheck = current().autoUpdateCheck
        open(UiR.string.nav_sites)
        switchOf(s(UiR.string.block_ads)).tap()
        eventually { current().adBlockDefault == !adBlock }
        back()
        open(UiR.string.set_page_about)
        switchOf(s(UiR.string.update_auto)).tap()
        eventually { current().autoUpdateCheck == !autoCheck }
    }

    /** Privacy and Licences are the bundled documents, read in the app; Back returns to About, not the hub. */
    @Test fun privacyAndLicencesOpenInsideTheApp() {
        screen()
        open(UiR.string.set_page_about)
        open(UiR.string.set_privacy)
        eventually { shown("What stays on your phone") && shown(s(UiR.string.set_view_on_github)) }
        back()
        eventually { shown(s(UiR.string.update_check)) }
        open(UiR.string.set_licences)
        eventually { shown("Models in the app") }
        back()
        eventually { shown(s(UiR.string.set_licences_note)) }
    }

    @Test fun theBlockListsCanBeUpdatedNow() {
        screen()
        open(UiR.string.nav_sites)
        compose.onNodeWithText(s(UiR.string.set_update_now)).tap()
        eventually { rig.blockListUpdates == 1 }
    }

    @Test fun qwenCanBeToldToRunOnTheCpu() {
        screen()
        open(UiR.string.set_page_models)
        compose.onNodeWithText(s(UiR.string.qwen_backend_cpu)).tap()
        eventually { current().qwenBackend == QwenBackend.CPU }
    }

    /**
     * The list's discs are the batch choice: only a disc selects, and the name of an engine does not.
     *
     * Marwan's rule: the engine a page he opens is read with is not picked from this list at all. It stays where it is
     * - the on-device engine - until he moves it himself from its own row above, so a tap in the list can only ever be
     * about a batch.
     */
    @Test fun theCheckDiscSelectsTheBatchEngine() {
        screen()
        open(UiR.string.set_page_engine)
        compose.onNodeWithText(EngineId.QWEN15_LOCAL.uiName(context)).assertHasNoClickAction()
        compose.onNodeWithContentDescription(EngineId.QWEN15_LOCAL.uiName(context)).tap()
        eventually { current().batchEngineId == EngineId.QWEN15_LOCAL }
        assertEquals("a disc changed the engine a page is read with", EngineId.GOOGLE, current().readerEngineId)
    }

    /** The reading choice is changed from its own row and nowhere else, and it moves nothing else. */
    @Test fun theBrowsingRowsPickerChangesTheReaderOnly() {
        screen()
        open(UiR.string.set_page_engine)
        clickableWithText(s(UiR.string.set_engine_browsing)).tap()
        compose.onNodeWithContentDescription(s(UiR.string.cd_select_engine, EngineId.QWEN15_LOCAL.uiName(context))).tap()
        eventually { current().readerEngineId == EngineId.QWEN15_LOCAL }
        assertEquals("the reader's own pick moved the batch engine too", EngineId.GOOGLE, current().batchEngineId)
    }

    /**
     * Both engine choices are on the page under their own names, and the batch one has its own picker: picking there
     * moves the batch engine and leaves the engine the reader translates with where it was.
     */
    @Test fun theBatchEngineHasItsOwnRowAndPicker() {
        screen()
        open(UiR.string.set_page_engine)
        assertTrue(shown(s(UiR.string.set_engine_browsing)))
        assertTrue(shown(s(UiR.string.set_engine_batches)))
        clickableWithText(s(UiR.string.set_engine_batches)).tap()
        compose.onNodeWithContentDescription(s(UiR.string.cd_select_engine, EngineId.QWEN15_LOCAL.uiName(context))).tap()
        eventually { current().batchEngineId == EngineId.QWEN15_LOCAL }
        assertEquals("the reader's engine is not touched", EngineId.GOOGLE, current().readerEngineId)
    }

    /** A cloud engine's name opens its setup and closes it again, selecting nothing and asking for no key. */
    @Test fun aCloudEnginesNameOpensItsSetupWithoutSelectingIt() {
        screen()
        open(UiR.string.set_page_engine)
        compose.onNodeWithText(EngineId.GEMINI.uiName(context)).tap()
        eventually { shown(s(UiR.string.set_api_key)) }
        assertFalse(shown(s(UiR.string.key_title, EngineId.GEMINI.uiName(context))))
        assertEquals(EngineId.GOOGLE, current().readerEngineId)
        compose.onNodeWithText(EngineId.GEMINI.uiName(context)).tap()
        eventually { !shown(s(UiR.string.set_api_key)) }
    }

    @Test fun theCloudChevronTogglesTheSameDetailsWithoutSelectingTheEngine() {
        screen()
        open(UiR.string.set_page_engine)
        val engine = EngineId.GEMINI.uiName(context)
        compose.onNodeWithContentDescription(s(UiR.string.cd_show_details, engine)).tap()
        eventually { shown(s(UiR.string.set_api_key)) }
        assertEquals(EngineId.GOOGLE, current().readerEngineId)
        compose.onNodeWithContentDescription(s(UiR.string.cd_hide_details, engine)).tap()
        eventually { !shown(s(UiR.string.set_api_key)) }
    }

    /** Custom AI opens its own section instead of one address: his keys, the switch, and the way into the order. */
    /** Custom AI is not a row that opens a panel: its keys are rows of the engine list, and reading them selects nothing. */
    @Test fun theCustomAiKeysAreRowsOfTheEngineList() {
        runBlocking {
            rig.settings.setCustomKeys(
                listOf(
                    com.smnexstudio.panelglass.core.model.CustomAiEntry("c1", "https://one.example/v1", "m-one", 1),
                    com.smnexstudio.panelglass.core.model.CustomAiEntry("c2", "https://two.example/v1", "m-two", 2),
                ),
            )
        }
        screen()
        open(UiR.string.set_page_engine)
        eventually { shown("Custom AI 1") && shown("Custom AI 2") }
        // Reading the list selects nothing: the engine is still the one he had.
        assertEquals(EngineId.GOOGLE, current().readerEngineId)
        // The sheet is opened from the row's own Edit, and that still selects nothing.
        compose.onAllNodesWithText(s(UiR.string.action_edit))[0].tap()
        eventually { shown(s(UiR.string.key_model)) }
        assertEquals(EngineId.GOOGLE, current().readerEngineId)
    }

    /** A keyed engine without a key opens its key dialog and the selection waits for the key. */
    @Test fun aKeyedEngineWithoutAKeyAsksForIt() {
        screen()
        open(UiR.string.set_page_engine)
        compose.onNodeWithContentDescription(EngineId.GEMINI.uiName(context)).tap()
        eventually { shown(s(UiR.string.key_title, bidiIsolated(EngineId.GEMINI.uiName(context)))) }
        assertEquals(EngineId.GOOGLE, current().readerEngineId)
    }

    /** The reader hands a keyed engine over: its key dialog opens and the selection waits for the key. */
    @Test fun arrivingForAKeyOpensTheKeyDialogWithoutSwitching() {
        screen(openKeyFor = EngineId.GEMINI.name)
        eventually { shown(s(UiR.string.key_title, bidiIsolated(EngineId.GEMINI.uiName(context)))) }
        assertEquals(EngineId.GOOGLE, current().readerEngineId)
    }

    /** Custom AI's providers: a preset fills in its address, Custom asks for one, and Save stores the preset's. */
    @Test fun aCustomAiProviderFillsInItsAddress() {
        screen(openKeyFor = EngineId.CUSTOM.name)
        eventually { shown(CustomProvider.DEFAULT.baseUrl) }
        assertTrue(shown(s(UiR.string.key_base_url_set_by, CustomProvider.DEFAULT.displayName)))

        compose.onNodeWithText(CustomProvider.GROK.displayName).tap()
        eventually { shown(CustomProvider.GROK.baseUrl) }
        assertFalse(shown(CustomProvider.DEFAULT.baseUrl))

        compose.onNodeWithText(s(UiR.string.key_provider_custom)).tap()
        eventually { shown(s(UiR.string.key_base_url_note)) }
        assertFalse(shown(CustomProvider.GROK.baseUrl))

        compose.onNodeWithText(CustomProvider.OPENROUTER.displayName).tap()
        eventually { shown(CustomProvider.OPENROUTER.baseUrl) }
        val fields = compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))
        fields[0].performTextInput("test-key")
        fields[1].performTextInput("test-model")
        compose.onNodeWithText(s(UiR.string.action_save).uppercase()).tap()
        eventually { current().customBaseUrl == CustomProvider.OPENROUTER.baseUrl && current().modelFor(EngineId.CUSTOM) == "test-model" }
        assertEquals(CustomProvider.OPENROUTER.baseUrl, current().customBaseUrl)
        assertEquals("test-model", current().modelFor(EngineId.CUSTOM))
    }

    /**
     * Settings › Reader › the allow list: the row is the way back from "always allow" for every host at once. The list is
     * seeded before the screen is built, in the same file the reader writes.
     */
    @Test fun theAllowedHostsRowForgetsEveryHost() {
        val reader = NavigationAllowList.onDisk(context)
        reader.allow("comics.example.org")
        reader.allow("www.ads.example.net")
        screen()
        open(UiR.string.nav_sites)
        compose.onNodeWithText(s(UiR.string.set_allowed_hosts)).performScrollTo()
        clickableWithText(s(UiR.string.set_allowed_hosts_forget)).tap()
        eventually { !NavigationAllowList.onDisk(context).allows("comics.example.org") && !NavigationAllowList.onDisk(context).allows("www.ads.example.net") }
    }

    @Test fun clearingHistoryEmptiesIt() {
        runBlocking { rig.history.record("https://comics.example.org/ch/1", "A visit") }
        screen()
        open(UiR.string.nav_sites)
        compose.onAllNodesWithText(s(UiR.string.action_clear)).onFirst().tap()
        eventually { runBlocking { rig.history.recent.first().isEmpty() } }
    }

    /**
     * Browsing data asks before it runs: the tap on the row's Clear only opens the question, and the wipe is the
     * dialog's own button. One tap would sign him out of every site the reader has open inside the app, so the two taps
     * are held apart here - Cancel leaves the store alone, Clear runs it once.
     */
    @Test fun clearingBrowsingDataAsksFirst() {
        screen()
        open(UiR.string.settings_storage)
        // The browsing row is the first row on this page with a Clear action; the dialog it opens is what the test
        // asserts, so the order only has to reach it.
        compose.onAllNodesWithText(s(UiR.string.action_clear)).onFirst().tap()
        eventually { shown(s(UiR.string.set_browsing_confirm_title)) }
        assertEquals(0, rig.browsingWipes)

        compose.onNodeWithText(s(UiR.string.action_cancel)).tap()
        eventually { !shown(s(UiR.string.set_browsing_confirm_title)) }
        assertEquals(0, rig.browsingWipes)

        compose.onAllNodesWithText(s(UiR.string.action_clear)).onFirst().tap()
        eventually { shown(s(UiR.string.set_browsing_confirm_title)) }
        compose.onNodeWithText(s(UiR.string.action_clear).uppercase()).tap()
        eventually { rig.browsingWipes == 1 }
        eventually { shown(s(UiR.string.set_browsing_cleared)) }
    }

    /** Storage lists each Studio manga; Delete asks first and then removes it. */
    @Test fun aStudioMangaIsDeletedAfterConfirming() {
        runBlocking {
            val (rel, dir) = rig.studio.files.newPageDir()
            File(dir, "original.png").writeText("page")
            rig.studio.import(
                ImportTarget.NewManga(Manga(title = "Stardust"), Chapter(mangaId = 0, number = 1f)),
                listOf(StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 10, height = 10)),
            )
        }
        screen()
        open(UiR.string.settings_storage)
        eventually { shown("Stardust") }
        compose.onNodeWithText(s(UiR.string.action_delete)).tap()
        eventually { shown(s(UiR.string.settings_studio_delete_title, bidiIsolated("Stardust"))) }
        compose.onNodeWithText(s(UiR.string.action_delete).uppercase()).tap()
        eventually { runBlocking { rig.studio.allMangas().isEmpty() } }
        eventually { shown(s(UiR.string.settings_studio_empty)) }
    }
}
