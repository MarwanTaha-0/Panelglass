package com.smnexstudio.panelglass.feature.library

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.ui.PrivateWindowSession
import com.smnexstudio.panelglass.core.ui.uiName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * The Sites and History screens over a real Room database in memory: adding a site through the dialog, opening one
 * with a language pair, pinning, searching, the per-site sheet, and the history list. Compose on Robolectric (JUnit 4
 * via vintage); the database answers on its own threads, so each check waits for the screen to show the result.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryScreenTest {
    private val compose = createComposeRule()
    /**
     * Closes the database only after the compose rule has disposed the screen (rules wrap `@After`): a screen still
     * collecting from a closed database would fail a later test.
     */
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() { override fun after() = close() }).around(compose)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var sites: SiteRepository
    private lateinit var history: HistoryRepository
    private lateinit var settings: SettingsRepository
    private val opened = mutableListOf<String>()
    private var closedPrivate = 0

    @Before fun setUp() {
        // The parked page lives in a process-wide object, so a test that parks one must not leak it into the next.
        PrivateWindowSession.clearParked()
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        sites = SiteRepository(db, NavigationAllowList.onDisk(context))
        history = HistoryRepository(db)
        settings = SettingsRepository(object : DataStore<Preferences> {
            private val state = MutableStateFlow<Preferences>(emptyPreferences())
            override val data: Flow<Preferences> get() = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = state.updateAndGet { transform(it) }
        })
    }

    private val models = TestViewModels()

    private fun close() {
        models.clear()
        db.close()
    }

    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    /** The node's own click: a dialog or sheet still animating in under Robolectric would miss an injected touch. */
    private fun SemanticsNodeInteraction.tap() = performSemanticsAction(SemanticsActions.OnClick)

    private fun library(): LibraryViewModel {
        val vm = models.keep(LibraryViewModel(sites, settings, history))
        compose.setContent {
            LibraryScreen(
                onOpen = { opened += "url $it" }, onOpenSite = { opened += "site ${it.url}" },
                onOpenPrivate = { opened += "private $it" }, onClosePrivate = { closedPrivate++ }, vm = vm,
            )
        }
        return vm
    }

    private fun saved(): List<Site> = runBlocking { sites.sites.first() }
    /**
     * Waits for [done], letting real time pass between checks: the database answers on its own threads, and its reply
     * reaches the view model's scope only after that.
     */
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
    private fun waitFor(text: String) = eventually { shown(text) }
    private fun waitGone(text: String) = eventually { !shown(text) }
    private fun add(name: String, url: String) = runBlocking { sites.add(Site(name = name, url = url)) }

    @Test fun withNoSitesTheListSaysHowToAddOne() {
        library()
        // The empty state is drawn inside a card that merges its descendants, so its text reaches the merged tree only
        // once the screen has composed and settled. Asserting on it straight after setContent read the tree mid-compose
        // and found the text in the unmerged tree alone, which is what took run 478 and then run 485 red on this test
        // and nothing else. The wait is the same one every other test in this class uses before it reads a screen.
        waitFor(s(UiR.string.library_empty))
        compose.onNodeWithText(s(UiR.string.library_empty)).assertExists()
        compose.onNodeWithText(s(UiR.string.library_add_site_row)).assertExists()
    }

    /**
     * A site added while the field had text was saved and then hidden by that text: the list went on filtering by what
     * he had typed and the screen said no site matched, which reads as a failed add.
     */
    @Test fun aSiteAddedWhileSearchingIsNotHiddenByTheSearch() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNode(hasSetTextAction()).performTextInput("zzz")
        waitGone("Inkwell")
        compose.onNodeWithText(s(UiR.string.library_add_site_row)).tap()
        compose.onNode(hasSetTextAction() and hasText(s(UiR.string.site_url))).performTextInput("https://moon.example.net/")
        compose.onNode(hasSetTextAction() and hasText(s(UiR.string.site_name_optional))).performTextInput("Moonpress")
        compose.onNodeWithText(s(UiR.string.action_add).uppercase()).tap()
        waitFor("Moonpress")
    }

    /** TalkBack can name every button on the list (each site card, its pin, the add row and search). */
    @Test fun everyControlHasALabel() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        assertEquals(emptyList<String>(), compose.unlabelledControls())
    }

    @Test fun aSiteAddedThroughTheDialogIsSavedAsHttps() {
        library()
        compose.onNodeWithText(s(UiR.string.library_add_site_row)).tap()
        compose.onNode(hasSetTextAction() and hasText(s(UiR.string.site_url))).performTextInput("http://comics.example.org/read")
        compose.onNode(hasSetTextAction() and hasText(s(UiR.string.site_name_optional))).performTextInput("Inkwell")
        compose.onNodeWithText(s(UiR.string.action_add).uppercase()).tap()
        waitFor("Inkwell")
        val site = saved().single()
        assertEquals("https://comics.example.org/read", site.url)
        assertNull("the pair equals Settings': no override", site.sourceLang)
    }

    @Test fun addIsDisabledUntilTheAddressIsAWebAddress() {
        library()
        compose.onNodeWithText(s(UiR.string.library_add_site_row)).tap()
        compose.onNode(hasSetTextAction() and hasText(s(UiR.string.site_url))).performTextInput("javascript:alert(1)")
        compose.onNodeWithText(s(UiR.string.action_add).uppercase()).assertIsNotEnabled()
    }

    /** The pair picked before reading is saved for the site (it differs from Settings), then the reader opens. */
    @Test fun openingASiteAsksForItsLanguagesAndKeepsAChangedPair() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNodeWithText("Inkwell").tap()
        compose.onNodeWithText(s(UiR.string.lang_translate_from)).tap()
        compose.onNodeWithText(Lang.KO.uiName()).tap()
        compose.onNodeWithText(s(UiR.string.site_read).uppercase()).tap()
        eventually { opened.isNotEmpty() }
        assertEquals(listOf("site https://comics.example.org/"), opened)
        assertEquals(Lang.KO, saved().single().sourceLang)
    }

    @Test fun cancellingTheLanguageDialogOpensNothing() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNodeWithText("Inkwell").tap()
        compose.onNodeWithText(s(UiR.string.action_cancel)).tap()
        compose.waitForIdle()
        assertTrue(opened.isEmpty())
    }

    @Test fun pinningMovesASiteUnderPinned() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNodeWithContentDescription(s(UiR.string.cd_pin)).tap()
        eventually { saved().single().pinned }
        waitFor(s(UiR.string.library_pinned))
        compose.onNodeWithContentDescription(s(UiR.string.cd_unpin)).assertExists()
    }

    @Test fun searchFiltersByNameOrHost() {
        add("Inkwell", "https://comics.example.org/")
        add("Moonpress", "https://moon.example.net/")
        library()
        waitFor("Moonpress")
        compose.onNode(hasSetTextAction()).performTextInput("moon")
        waitGone("Inkwell")
        compose.onNodeWithText("Moonpress").assertExists()
    }

    /** The card's own menu button opens the site's sheet, so the long press is no longer the only door to it. */
    @Test fun theSiteSheetOpensFromTheCardMenuButton() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNodeWithContentDescription(s(UiR.string.cd_site_settings)).tap()
        waitFor(s(UiR.string.site_pin_to_top))
        compose.onNodeWithText(s(UiR.string.action_delete)).assertExists()
    }

    /**
     * A long press opens the site's own sheet; Delete there asks first, because it takes the site's glossary and notes
     * with it, and only the confirm in the question removes the site.
     */
    @Test fun theSiteSheetDeletesTheSite() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNodeWithText("Inkwell").performSemanticsAction(SemanticsActions.OnLongClick)
        waitFor(s(UiR.string.site_pin_to_top))
        compose.onNodeWithText(s(UiR.string.action_delete)).tap()
        // The question says what goes, and the site is still there until it is answered.
        waitFor(s(UiR.string.site_delete_confirm))
        assertFalse("the site went before the question was answered", saved().isEmpty())
        compose.onNodeWithText(s(UiR.string.site_delete_confirm)).assertExists()
        compose.onAllNodesWithText(s(UiR.string.action_delete).uppercase()).onLast().tap()
        eventually { saved().isEmpty() }
    }

    /** Cancelling the question leaves the site, its glossary and its notes exactly where they were. */
    @Test fun cancellingTheDeleteQuestionKeepsTheSite() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNodeWithText("Inkwell").performSemanticsAction(SemanticsActions.OnLongClick)
        waitFor(s(UiR.string.site_pin_to_top))
        compose.onNodeWithText(s(UiR.string.action_delete)).tap()
        waitFor(s(UiR.string.site_delete_confirm))
        compose.onNodeWithText(s(UiR.string.action_cancel)).tap()
        compose.waitForIdle()
        assertFalse("a cancelled delete still deleted the site", saved().isEmpty())
    }

    @Test fun theSiteSheetSavesARenameAndAdBlocking() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNodeWithText("Inkwell").performSemanticsAction(SemanticsActions.OnLongClick)
        waitFor(s(UiR.string.site_pin_to_top))
        compose.onNode(hasSetTextAction() and hasText("Inkwell")).performTextInput(" Two")
        compose.onNodeWithText(s(UiR.string.action_save).uppercase()).tap()
        eventually { saved().single().name != "Inkwell" }
        assertTrue(saved().single().name.contains("Two"))
    }

    /**
     * The sheet keeps the rule the rest of the app keeps: a pair equal to Settings' default is no override, so the site
     * goes on following Settings. Stored as a preference it froze the site to the default of that day, and the sheet
     * could never say "Default" again for that site.
     */
    @Test fun theSiteSheetFollowsSettingsAgainWhenTheDefaultPairIsPicked() {
        runBlocking { sites.add(Site(name = "Inkwell", url = "https://comics.example.org/", sourceLang = Lang.KO)) }
        library()
        waitFor("Inkwell")
        compose.onNodeWithContentDescription(s(UiR.string.cd_site_settings)).tap()
        waitFor(s(UiR.string.site_pin_to_top))
        compose.onNodeWithText(s(UiR.string.lang_translate_from)).tap()
        compose.onNodeWithText(Lang.JA.uiName()).tap()
        waitFor(s(UiR.string.lang_default, Lang.JA.uiName()))
        compose.onNodeWithText(s(UiR.string.action_save).uppercase()).tap()
        eventually { saved().let { it.size == 1 && it[0].sourceLang == null } }
        assertNull("the pair is Settings', so the site follows Settings", saved().single().sourceLang)
    }

    /**
     * An address the sheet cannot keep used to be dropped without a word: the sheet closed, the old address stayed, and
     * nothing said the edit had not happened. It cannot be saved now, the way the add dialog already refused one.
     */
    @Test fun theSiteSheetWillNotSaveAnAddressThatIsNotOne() {
        add("Inkwell", "https://comics.example.org/")
        library()
        waitFor("Inkwell")
        compose.onNodeWithContentDescription(s(UiR.string.cd_site_settings)).tap()
        waitFor(s(UiR.string.site_pin_to_top))
        compose.onNode(hasSetTextAction() and hasText(s(UiR.string.site_url))).performTextClearance()
        compose.onNodeWithText(s(UiR.string.action_save).uppercase()).assertIsNotEnabled()
        assertEquals("https://comics.example.org/", saved().single().url)
    }

    /**
     * The host is what a site's name, its glossary scope and its match against a page are all built on, so an address
     * without one is not an address: `https:///series` used to be saved as a site with no name and no host.
     */
    @Test fun anAddressWithoutAHostIsNotAnAddress() {
        assertFalse(looksLikeUrl("https:///series/7"))
        assertFalse(looksLikeUrl("https://"))
        assertFalse(looksLikeUrl("not a url at all"))
        assertTrue(looksLikeUrl("comics.example.org/series/7"))
        assertTrue(looksLikeUrl("http://comics.example.org"))
    }

    @Test fun historyListsVisitsAndRemovesOneOrAll() {
        runBlocking {
            history.record("https://comics.example.org/ch/1", "First visit")
            history.record("https://comics.example.org/ch/2", "Second visit")
        }
        val vm = models.keep(LibraryViewModel(sites, settings, history))
        compose.setContent { HistoryScreen(onOpen = { opened += it }, vm = vm) }
        waitFor("Second visit")
        compose.onNodeWithText("First visit").tap()
        assertEquals(listOf("https://comics.example.org/ch/1"), opened)
        compose.onAllNodesWithContentDescriptionFirst(s(UiR.string.cd_remove)).tap()
        eventually { runBlocking { history.recent.first().size == 1 } }
        compose.onNodeWithText(s(UiR.string.action_clear)).tap()
        waitFor(s(UiR.string.history_empty))
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithContentDescriptionFirst(cd: String) =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(cd))[0]

    @Test fun aParkedSessionMakesTheEntryButtonReturnToItInsteadOfOpeningTheTypedAddress() {
        PrivateWindowSession.stepOut("https://parked.example/ch/9")
        library()
        compose.onNode(hasSetTextAction()).performTextInput("https://other.example")
        compose.onNodeWithContentDescription(s(UiR.string.cd_private_closed)).tap()
        assertEquals(listOf("private https://parked.example/ch/9"), opened)
    }

    /**
     * The keyboard's Go is the same door as the button. It used to open a second private window on the typed name,
     * which took the parked page away without a word: the marker row vanished and the session he stepped out of was
     * gone. Whichever way the field is used, a parked session is what opens.
     */
    @Test fun theKeyboardGoReturnsToTheParkedSessionInsteadOfStartingASecondWindow() {
        PrivateWindowSession.stepOut("https://parked.example/ch/9")
        library()
        compose.onNode(hasSetTextAction()).performTextInput("vinland saga")
        compose.onNode(hasSetTextAction()).performImeAction()
        assertEquals(listOf("private https://parked.example/ch/9"), opened)
    }

    @Test fun keyboardGoSaysItWillSearchTheWebPrivatelyBeforeOpeningIt() {
        library()
        compose.onNode(hasSetTextAction()).performTextInput("vinland saga")
        compose.onNodeWithText(s(UiR.string.library_search_private_go)).assertExists()
        compose.onNode(hasSetTextAction()).performImeAction()
        assertEquals(listOf("private " + searchUrl("vinland saga")), opened)
    }

    @Test fun withNothingParkedTheEntryButtonStartsAFreshPrivateWindowOnTheTypedAddress() {
        library()
        compose.onNode(hasSetTextAction()).performTextInput("https://other.example")
        compose.onNodeWithContentDescription(s(UiR.string.cd_private_closed)).tap()
        assertEquals(listOf("private https://other.example"), opened)
    }

    @Test fun theCloseOnTheMarkerRowClosesTheParkedSessionWithoutOpeningAnything() {
        PrivateWindowSession.stepOut("https://parked.example/ch/9")
        library()
        compose.onNodeWithContentDescription(s(UiR.string.cd_private_close)).tap()
        assertEquals(1, closedPrivate)
        assertTrue("closing must not open a page", opened.isEmpty())
    }
}
