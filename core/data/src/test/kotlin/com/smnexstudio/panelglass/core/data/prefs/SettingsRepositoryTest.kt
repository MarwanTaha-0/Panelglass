package com.smnexstudio.panelglass.core.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.model.BubbleFont
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.PrivateWindowTint
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.SfxMode
import com.smnexstudio.panelglass.core.model.TranslationNotes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Settings as stored on a phone that updated across releases: values written by older versions (engines, models and
 * sound-effect modes since removed) read back as their successors, never as a crash or a silent engine switch.
 */
class SettingsRepositoryTest {
    private val store: DataStore<Preferences> = MemoryDataStore()
    private val repo = SettingsRepository(store)

    private fun raw(key: String, value: String) = runBlocking { store.edit { it[stringPreferencesKey(key)] = value } }

    /**
     * What was decided for one model does not follow it to another: the shape, the thinking mechanism and the marker
     * between a page's lines were all found by trying things on the entry's own model, and a marker the new model drops
     * would leave that entry's pages asked line by line for good, because a remembered marker is never probed again.
     */
    /**
     * A model or an address change forgets everything that was found by trying it on the old one, and nothing else.
     *
     * The thinking mechanism is the one that used to survive a model change: it hangs on the entry's id, so a new model
     * would be sent a field nobody ever saw it take, and a remembered refusal would leave the switch dead on a model
     * that was never asked. Renaming and reordering an entry change neither the model nor the address, so they keep
     * all of it - including the order he arranged.
     */
    @Test fun aChangedModelDecidesNothingForTheNewOne() = runBlocking {
        val entry = CustomAiEntry(
            id = "c1", baseUrl = "https://api.example.com/v1", model = "nvidia/riva-translate-4b-instruct-v2", number = 1,
            thinkingMode = "chat_template_kwargs", thinkingEvidence = CustomAiEntry.THINKING_CONFIRMED,
            thinkingRefused = true, contract = "NMT_PAIR", pairSeparator = "\u27E6",
        )
        val second = CustomAiEntry(
            id = "c2", baseUrl = "https://api.example.com/v1", model = "some/model", number = 2,
            thinkingMode = "chat_template_kwargs", thinkingEvidence = CustomAiEntry.THINKING_CONFIRMED,
            thinkingRefused = true, contract = "NMT_PAIR", pairSeparator = "\u27E6",
        )
        repo.setCustomKeys(listOf(entry, second))
        // Renamed and reordered, with the same model and address: nothing was decided for a different one, so it all
        // stays, and the order is the order he arranged.
        repo.setCustomKeys(listOf(second.copy(number = 1), entry.copy(number = 2)))
        val renamed = repo.current().customKeys
        assertEquals(listOf("c2", "c1"), renamed.map { it.id }, "a rename keeps his order")
        assertEquals("chat_template_kwargs", renamed.first { it.id == "c1" }.thinkingMode)
        assertEquals(CustomAiEntry.THINKING_CONFIRMED, renamed.first { it.id == "c1" }.thinkingEvidence)
        assertEquals("NMT_PAIR", renamed.first { it.id == "c1" }.contract)
        assertEquals("\u27E6", renamed.first { it.id == "c1" }.pairSeparator)
        // Only the model changes: the shape, the marker and the thinking mechanism go, with the verdict and the
        // refusal that were about the old model. The rest of the list is untouched, in its order and with its numbers.
        repo.setCustomKeys(renamed.map { if (it.id == "c1") it.copy(model = "qwen/qwen4-35b-a3b") else it })
        val afterModel = repo.current().customKeys
        val remodelled = afterModel.first { it.id == "c1" }
        assertNull(remodelled.contract, "the shape goes with the model")
        assertNull(remodelled.pairSeparator, "the marker goes with the model")
        assertNull(remodelled.thinkingMode, "a model change forgets the mechanism found on the old model")
        assertNull(remodelled.thinkingEvidence, "and the verdict that came with it")
        assertFalse(remodelled.thinkingRefused, "and a refusal the new model was never asked about")
        assertEquals(listOf("c2", "c1"), afterModel.map { it.id }, "a model change keeps his order")
        assertEquals(2, remodelled.number, "a model change keeps its number")
        assertEquals("chat_template_kwargs", afterModel.first { it.id == "c2" }.thinkingMode, "the other entry is untouched")
        // Only the address changes, on an entry whose model did not: the mechanism, its verdict, the refusal and the
        // marker go, and his own choice of shape stays.
        val beforeAddress = repo.current().customKeys
        repo.setCustomKeys(
            beforeAddress.map { if (it.id == "c2") it.copy(baseUrl = "https://other.example.com/v1") else it },
        )
        val readdressed = repo.current().customKeys.first { it.id == "c2" }
        assertNull(readdressed.thinkingMode, "an address change forgets the mechanism found on the old server")
        assertNull(readdressed.thinkingEvidence)
        assertFalse(readdressed.thinkingRefused)
        assertNull(readdressed.pairSeparator)
        // A shape the app settled on was found on the old address's model family, so it goes with it. A shape he picked
        // is his own answer about how the page should be asked, and it stays.
        assertNull(readdressed.contract, "a shape the app settled on goes with the address")
        repo.setCustomKeys(repo.current().customKeys.map {
            if (it.id == "c2") it.copy(contract = "PLAIN_INSTRUCTION", contractManual = true) else it
        })
        repo.setCustomKeys(repo.current().customKeys.map {
            if (it.id == "c2") it.copy(baseUrl = "https://third.example.com/v1") else it
        })
        assertEquals("PLAIN_INSTRUCTION", repo.current().customKeys.first { it.id == "c2" }.contract, "his own pick stays")
    }

    /**
     * The lock on the shape: what the sheet shows is pinned when the switch is pressed, and it holds where a shape the
     * app settled on would have been forgotten - a new model, and a new address.
     */
    @Test fun theLockedShapeIsPinnedAndOutlivesAModelOrAnAddressChange() = runBlocking {
        repo.setCustomKeys(listOf(CustomAiEntry("c1", "https://api.example.com/v1", "some/model", 1)))

        repo.setCustomContractLocked("c1", locked = true, shape = "PLAIN_INSTRUCTION")
        val locked = repo.current().customKeys.single()
        assertEquals("PLAIN_INSTRUCTION", locked.contract, "locking pins the shape the sheet was showing")
        assertTrue(locked.contractLocked, "the lock was not stored")

        // A new model: a shape the app settled on goes with it, and a locked one is his own decision about the entry.
        repo.setCustomKeys(repo.current().customKeys.map { it.copy(model = "other/model") })
        assertEquals("PLAIN_INSTRUCTION", repo.current().customKeys.single().contract, "a locked shape survives a new model")
        assertTrue(repo.current().customKeys.single().contractLocked)

        // And a new address.
        repo.setCustomKeys(repo.current().customKeys.map { it.copy(baseUrl = "https://other.example.com/v1") })
        assertEquals(
            "PLAIN_INSTRUCTION",
            repo.current().customKeys.single().contract,
            "a locked shape survives a new address",
        )

        // Unlocking gives the question back and leaves the shape where it is.
        repo.setCustomContractLocked("c1", locked = false)
        val open = repo.current().customKeys.single()
        assertFalse(open.contractLocked, "the lock was not cleared")
        assertEquals("PLAIN_INSTRUCTION", open.contract, "unlocking does not change the shape")
    }

    /**
     * The lock on the header: what the sheet shows is pinned when the switch is pressed, and it holds where a header the
     * app settled on would have been forgotten - a new address, whose server is a different server and may take the key
     * in another header.
     */
    @Test fun theLockedHeaderIsPinnedAndOutlivesAnAddressChange() = runBlocking {
        repo.setCustomKeys(
            listOf(CustomAiEntry("c1", "https://api.example.com/v1", "some/model", 1, auth = CustomAuth.BEARER)),
        )

        repo.setCustomAuthLocked("c1", locked = true, header = CustomAuth.X_API_KEY)
        val locked = repo.current().customKeys.single()
        assertEquals(CustomAuth.X_API_KEY, locked.auth, "locking pins the header the sheet was showing")
        assertTrue(locked.authLocked, "the lock was not stored")

        // An unlocked header goes back to Bearer on a new address, since the old server's answer says nothing about the
        // new one. A locked one is his own decision about the entry, and it stays.
        repo.setCustomKeys(repo.current().customKeys.map { it.copy(baseUrl = "https://other.example.com/v1") })
        assertEquals(CustomAuth.X_API_KEY, repo.current().customKeys.single().auth, "a locked header survives a new address")
        assertTrue(repo.current().customKeys.single().authLocked)

        // Unlocking gives the question back to the app and leaves the header where it is.
        repo.setCustomAuthLocked("c1", locked = false)
        val open = repo.current().customKeys.single()
        assertFalse(open.authLocked, "the lock was not cleared")
        assertEquals(CustomAuth.X_API_KEY, open.auth, "unlocking does not change the header")
    }

    /**
     * A list of models belongs to the entry it was fetched for: an entry that is deleted takes its list with it, so the
     * settings do not keep up to five hundred ids for every entry he has ever removed.
     */
    @Test fun aDeletedEntryTakesItsModelListWithIt() = runBlocking {
        val one = CustomAiEntry("c1", "https://api.example.com/v1", "model-one", 1)
        val two = CustomAiEntry("c2", "https://api.example.com/v1", "model-two", 2)
        repo.setCustomKeys(listOf(one, two))
        repo.setCustomModelList("c1", listOf("model-one", "model-one-large"))
        repo.setCustomModelList("c2", listOf("model-two"))
        assertEquals(setOf("c1", "c2"), repo.current().customModels.keys)

        // The delete: the entry is written away and nothing else is said about it.
        repo.setCustomKeys(listOf(one))
        assertEquals(setOf("c1"), repo.current().customModels.keys)
        assertEquals(listOf("model-one", "model-one-large"), repo.current().customModels["c1"])
    }

    @Test fun aFreshInstallReadsTheDefaults() = runBlocking {
        assertEquals(Settings(), repo.current())
        assertFalse(repo.hasEngineChoice())
        assertFalse(repo.automaticPacksDone())
        assertEquals(0L, repo.updateCheckedAt())
        assertEquals("en", repo.pageTranslateTarget())
        assertEquals(EngineId.GOOGLE, repo.current().readerEngineId)
        assertTrue(repo.current().autoUpdateCheck)
    }

    @Test fun thePrepareAheadScreenBudgetCanBeSetUpToForty() = runBlocking {
        assertEquals(3, repo.current().readerPrefetch)
        repo.setReaderPrefetch(40)
        assertEquals(40, repo.current().readerPrefetch)
        repo.setReaderPrefetch(41)
        assertEquals(40, repo.current().readerPrefetch)
        repo.setReaderPrefetch(-1)
        assertEquals(0, repo.current().readerPrefetch)
    }

    /** The private window's night is a stored choice: it survives a restart, and a value we no longer know opens the default. */
    @Test fun thePrivateWindowNightIsStoredAndComesBack() = runBlocking {
        assertEquals(PrivateWindowTint.NAVY, repo.current().privateWindowTint, "the navy is the default")
        repo.setPrivateWindowTint(PrivateWindowTint.TEAL)
        assertEquals(PrivateWindowTint.TEAL, repo.current().privateWindowTint)
        raw("privateWindowTint", "a-night-that-is-gone")
        assertEquals(PrivateWindowTint.NAVY, repo.current().privateWindowTint, "an unknown id opens the default rather than crashing")
    }

    /** Qwen 2.5 0.5B and Gemma 3 1B were removed on 2026-09-25: a saved choice reads as the default engine. */
    @Test fun aRemovedEngineReadsBackAsTheDefault() = runBlocking {
        for (gone in listOf("QWEN_LOCAL", "GEMMA3_LOCAL", "SOMETHING_NEW")) {
            raw("engineId", gone)
            assertEquals(EngineId.GOOGLE, repo.current().readerEngineId, gone)
            assertEquals(EngineId.GOOGLE, repo.current().batchEngineId, gone)
            assertTrue(repo.hasEngineChoice(), "a choice was made, even if it no longer exists")
        }
        repo.setReaderEngine(EngineId.QWEN15_LOCAL)
        assertEquals(EngineId.QWEN15_LOCAL, repo.current().readerEngineId)
    }

    /**
     * The one engine an older version stored is carried into both choices once, so the update changes nothing: the
     * browsing and the batch engine are what he had, and a later pick of one leaves the other where it was.
     */
    @Test fun theOldSingleEngineSeedsBothChoicesOnce() = runBlocking {
        raw("engineId", EngineId.GEMINI.name)
        assertEquals(EngineId.GEMINI, repo.current().readerEngineId, "read before the split, the old key still answers")
        assertEquals(EngineId.GEMINI, repo.current().batchEngineId)
        repo.splitEngineChoice()
        assertEquals(EngineId.GEMINI, repo.current().readerEngineId)
        assertEquals(EngineId.GEMINI, repo.current().batchEngineId)
        assertTrue(repo.hasEngineChoice())
        // The split ran once: a later pick of one choice is not undone by another start.
        repo.setBatchEngine(EngineId.GOOGLE)
        repo.splitEngineChoice()
        assertEquals(EngineId.GEMINI, repo.current().readerEngineId)
        assertEquals(EngineId.GOOGLE, repo.current().batchEngineId)
    }

    /** Nothing stored at all: the split writes the flag and leaves both defaults alone. */
    @Test fun theSplitWritesNothingOnAFreshInstall() = runBlocking {
        repo.splitEngineChoice()
        assertEquals(EngineId.GOOGLE, repo.current().readerEngineId)
        assertEquals(EngineId.GOOGLE, repo.current().batchEngineId)
        assertFalse(repo.hasEngineChoice())
    }

    /** The two choices are two: setting one never moves the other. */
    @Test fun eachChoiceIsStoredOnItsOwn() = runBlocking {
        repo.setEngine(EngineTarget.BROWSING, EngineId.GOOGLE)
        repo.setEngine(EngineTarget.BATCHES, EngineId.QWEN15_LOCAL)
        assertEquals(EngineId.GOOGLE, repo.current().readerEngineId)
        assertEquals(EngineId.QWEN15_LOCAL, repo.current().batchEngineId)
        repo.setEngine(EngineTarget.BROWSING, EngineId.GEMINI)
        assertEquals(EngineId.GEMINI, repo.current().readerEngineId)
        assertEquals(EngineId.QWEN15_LOCAL, repo.current().batchEngineId, "the batch choice is not touched")
    }

    /**
     * One selected key governs every Custom AI path.
     *
     * Two selections used to exist - one the reader translated with and one a Studio batch did - and the engines list
     * could only mark one of them, so a key he picked for batches left the reader on another one and the screen showed
     * both answers at once. Marwan's call: one key, chosen once, used everywhere.
     */
    @Test fun theSelectedKeyIsTheOnlyPick() = runBlocking {
        val one = CustomAiEntry("c1", "https://one.example/v1", "m-one", 1)
        val two = CustomAiEntry("c2", "https://two.example/v1", "m-two", 2)
        repo.setCustomKeys(listOf(one, two))

        repo.setCustomSelectedKey("c2")

        assertEquals("c2", repo.current().customSelectedId)
        assertEquals("c2", repo.current().customKeyInUse()?.id)
        // The single address and model an older version reads follow the same selection, as they always did.
        assertEquals("https://two.example/v1", repo.current().customBaseUrl)
        assertEquals("m-two", repo.current().modelFor(EngineId.CUSTOM))
    }

    /**
     * A run keeps the key he picked and puts it back when it ends.
     *
     * A run may follow the key that is answering, so he can see which one is working; the key he chose is his, so it is
     * stored before the run starts and restored when the run ends - the stored value survives a killed process, and a
     * chapter that starts later does not overwrite it.
     */
    @Test fun aRunKeepsHisOwnKeyAndPutsItBack() = runBlocking {
        val one = CustomAiEntry("c1", "https://one.example/v1", "m-one", 1)
        val two = CustomAiEntry("c2", "https://two.example/v1", "m-two", 2)
        repo.setCustomKeys(listOf(one, two))
        repo.setCustomSelectedKey("c1")

        repo.rememberCustomSelectionForTheRun()
        // What the run's own ladder does when it moves off a model.
        repo.setCustomSelectedKey("c2")
        // A later chapter of the same run does not overwrite what it started with.
        repo.rememberCustomSelectionForTheRun()
        assertEquals("c2", repo.current().customSelectedId)

        repo.restoreCustomSelection()

        assertEquals("c1", repo.current().customSelectedId, "his own key did not come back")
        assertEquals("m-one", repo.current().modelFor(EngineId.CUSTOM), "the address an older version reads did not follow")
    }

    /** A phone he never picked a key on gets no pick back: the head of his order is a real answer. */
    @Test fun aRunOnAPhoneWithNoPickPutsBackNoPick() = runBlocking {
        val one = CustomAiEntry("c1", "https://one.example/v1", "m-one", 1)
        val two = CustomAiEntry("c2", "https://two.example/v1", "m-two", 2)
        repo.setCustomKeys(listOf(one, two))

        repo.rememberCustomSelectionForTheRun()
        repo.setCustomSelectedKey("c2")
        repo.restoreCustomSelection()

        assertEquals(null, repo.current().customSelectedId, "a pick appeared where he had made none")
    }

    /**
     * A key he picks while a run is going is the one that comes back.
     *
     * The run holds the key he had before it started, but he is still the one who decides: a pick he makes on the screen
     * during a batch replaces what the run is holding, so the end of the run puts back the key he last chose and not the
     * one it started from. The run's own moves never do that - it would be holding its own answer.
     */
    @Test fun aPickHeMakesDuringARunIsTheOneThatComesBack() = runBlocking {
        val one = CustomAiEntry("c1", "https://one.example/v1", "m-one", 1)
        val two = CustomAiEntry("c2", "https://two.example/v1", "m-two", 2)
        val three = CustomAiEntry("c3", "https://three.example/v1", "m-three", 3)
        repo.setCustomKeys(listOf(one, two, three))
        repo.setCustomSelectedKey("c1")

        repo.rememberCustomSelectionForTheRun()
        // The run's ladder moves off a model, then he picks a key himself, then the run moves again.
        repo.setCustomSelectedKey("c2")
        repo.setCustomSelectedKey("c3", hisOwn = true)
        repo.setCustomSelectedKey("c2")

        repo.restoreCustomSelection()

        assertEquals("c3", repo.current().customSelectedId, "the run put back a key he had already replaced")
    }

    /**
     * A run cut short by a killed process keeps the key it was on, and his own still comes back when the run ends.
     *
     * Nothing restores at start-up on purpose: the batch stays resumable, so carrying on continues on the key that was
     * answering. The held key is in the store, not in memory, which is what lets the restarted process put his back.
     */
    @Test fun aRunCutShortByAProcessDeathKeepsItsKeyAndStillPutsHisBack() = runBlocking {
        val one = CustomAiEntry("c1", "https://one.example/v1", "m-one", 1)
        val two = CustomAiEntry("c2", "https://two.example/v1", "m-two", 2)
        repo.setCustomKeys(listOf(one, two))
        repo.setCustomSelectedKey("c1")
        repo.rememberCustomSelectionForTheRun()
        repo.setCustomSelectedKey("c2")

        // The process that comes back reads the same store: the key the run was on, and the held key still in it.
        val restarted = SettingsRepository(store)
        assertEquals("c2", restarted.current().customKeyInUse()?.id, "a start-up restored a key the run was still using")

        restarted.restoreCustomSelection()

        assertEquals("c1", restarted.current().customSelectedId, "the restarted process could not put his own key back")
    }

    /** A restore that names an entry that has gone writes nothing: a selection no row carries is not an answer. */
    @Test fun aRestoreOfAKeyThatIsGoneLeavesTheRunKeyInPlace() = runBlocking {
        val one = CustomAiEntry("c1", "https://one.example/v1", "m-one", 1)
        val two = CustomAiEntry("c2", "https://two.example/v1", "m-two", 2)
        repo.setCustomKeys(listOf(one, two))
        repo.setCustomSelectedKey("c1")

        repo.rememberCustomSelectionForTheRun()
        repo.setCustomSelectedKey("c2")
        // He deletes the key the run was holding while the run is still going.
        repo.setCustomKeys(listOf(two))

        repo.restoreCustomSelection()

        assertEquals("c2", repo.current().customKeyInUse()?.id, "the run's key was replaced by one that has gone")
    }

    /** A key he deletes is forgotten by the selection, so it never points at an entry that has gone. */
    @Test fun deletingTheSelectedKeyClearsThePick() = runBlocking {
        val one = CustomAiEntry("c1", "https://one.example/v1", "m-one", 1)
        val two = CustomAiEntry("c2", "https://two.example/v1", "m-two", 2)
        repo.setCustomKeys(listOf(one, two))
        repo.setCustomSelectedKey("c2")

        repo.setCustomKeys(listOf(one))

        assertEquals(null, repo.current().customSelectedId, "a deleted entry is still the pick")
        assertEquals("c1", repo.current().customKeyInUse()?.id, "the app falls back to the head of his order")
    }

    /** Gloss and Overlay were removed on 2026-10-18: a saved one reads back as the default, Skip. */
    @Test fun aRemovedSoundEffectModeReadsBackAsTheDefault() = runBlocking {
        for (gone in listOf("GLOSS", "OVERLAY")) {
            raw("sfxMode", gone)
            assertEquals(SfxMode.REPLACE, repo.current().sfxMode, gone)
        }
        repo.setSfxMode(SfxMode.SKIP)
        assertEquals(SfxMode.SKIP, repo.current().sfxMode)
    }

    /** A Gemini model the provider now refuses (an old default saved as-is) resolves to the current default. */
    @Test fun aRetiredModelResolvesToTheProvidersDefault() = runBlocking {
        for (gone in Settings.RETIRED_MODELS) {
            repo.setModel(EngineId.GEMINI, gone)
            assertEquals(EngineId.GEMINI.defaultModel, repo.current().modelFor(EngineId.GEMINI), gone)
        }
        repo.setModel(EngineId.GEMINI, "  gemma-3-27b-it ")
        assertEquals("gemma-3-27b-it", repo.current().modelFor(EngineId.GEMINI))
        repo.setModel(EngineId.GEMINI, "   ")
        assertNull(repo.current().models[EngineId.GEMINI], "blank clears the choice")
        assertEquals(EngineId.GEMINI.defaultModel, repo.current().modelFor(EngineId.GEMINI))
    }

    /** The reader's font before the Studio catalogue was a [BubbleFont] name; it reads as that font's catalogue id. */
    @Test fun aFontSavedBeforeTheCatalogueReadsAsItsCatalogueId() = runBlocking {
        raw("bubbleFont", BubbleFont.COMING_SOON.name)
        assertEquals("cat:coming_soon", repo.current().readerFontId)
        repo.setReaderFont("user:abc")
        assertEquals("user:abc", repo.current().readerFontId)
        repo.setReaderFont(null)
        assertNull(repo.current().readerFontId, "Auto wins over the old font once chosen")
    }

    @Test fun unknownStoredValuesFallBackToDefaults() = runBlocking {
        raw("defaultSourceLang", "KLINGON")
        raw("qwenBackend", "NPU")
        raw("appTheme", "neon")
        val s = repo.current()
        assertEquals(Lang.JA, s.defaultSourceLang)
        assertEquals(QwenBackend.AUTO, s.qwenBackend)
        assertEquals(Settings().appTheme, s.appTheme)
    }

    /** Notes never saved read as the default; notes the user cleared stay empty and never come back. */
    @Test fun translationNotesStartWithTheDefaultAndClearedNotesStayEmpty() = runBlocking {
        assertEquals(TranslationNotes.DEFAULT, repo.current().translationNotes)
        assertTrue(TranslationNotes.DEFAULT.length <= TranslationNotes.MAX_CHARS)
        repo.setTranslationNotes("")
        assertEquals("", repo.current().translationNotes)
    }

    /** The new default fits the field it is typed in, with one character to spare. */
    @Test fun theDefaultNotesFitTheField() {
        assertEquals(488, TranslationNotes.DEFAULT.length)
        assertTrue(TranslationNotes.DEFAULT.length < TranslationNotes.MAX_CHARS)
    }

    /** A phone that stored the old default as a value reads the new one; a note he wrote is left exactly as it is. */
    @Test fun aStoredOldDefaultIsMovedToTheNewOneAndAnEditedNoteIsKept() = runBlocking {
        raw("translationNotes", TranslationNotes.PREVIOUS_DEFAULT)
        assertEquals(TranslationNotes.DEFAULT, repo.current().translationNotes)
        val mine = "Keep honorifics.\nNever soften a threat."
        raw("translationNotes", mine)
        assertEquals(mine, repo.current().translationNotes)
    }

    /** What he types comes back byte for byte: apostrophes, newlines and all. */
    @Test fun notesRoundTripThroughTheStoreUnchanged() = runBlocking {
        val mine = "Don't soften it; keep the speaker's gender fixed.\nSecond line, with a comma, and a colon: done."
        repo.setTranslationNotes(mine)
        assertEquals(mine, repo.current().translationNotes)
        assertEquals(mine.length, repo.current().translationNotes.length)
    }

    /** The Studio's default export folder is Downloads (null) until one is picked; null or blank goes back. */
    @Test fun studioExportFolder() = runBlocking {
        assertNull(repo.current().studioExportFolder)
        repo.setStudioExportFolder("content://tree/comics")
        assertEquals("content://tree/comics", repo.current().studioExportFolder)
        repo.setStudioExportFolder(" ")
        assertNull(repo.current().studioExportFolder)
        repo.setStudioExportFolder("content://tree/comics")
        repo.setStudioExportFolder(null)
        assertNull(repo.current().studioExportFolder)
    }

    /** "Only while charging" is off until switched on; the running chapter is kept until the run clears it. */
    @Test fun studioRunSettings() = runBlocking {
        assertFalse(repo.current().studioOnlyWhileCharging)
        repo.setStudioOnlyWhileCharging(true)
        assertTrue(repo.current().studioOnlyWhileCharging)
        assertNull(repo.studioRunChapter())
        repo.setStudioRunChapter(42L)
        assertEquals(42L, repo.studioRunChapter())
        repo.setStudioRunChapter(null)
        assertNull(repo.studioRunChapter())
    }

    /** The heat-and-battery switch is on out of the box, and stays where he put it. */
    @Test fun theAutoPauseSwitchStartsOnAndIsStored() = runBlocking {
        assertTrue(repo.current().studioAutoPause)
        repo.setStudioAutoPause(false)
        assertFalse(repo.current().studioAutoPause)
        repo.setStudioAutoPause(true)
        assertTrue(repo.current().studioAutoPause)
    }

    /** The pause between two pages of a batch: off until he sets one, and kept inside what Settings offers. */
    /**
     * How many lines before a page the engines are given: five until he says otherwise, and kept inside what the row
     * offers. Zero is a real choice - no context block at all - not a broken one.
     */
    @Test fun theContextLinesStartAtFiveAndStayInRange() = runBlocking {
        assertEquals(Settings.CONTEXT_LINES_DEFAULT, repo.current().contextLines)
        repo.setContextLines(8)
        assertEquals(8, repo.current().contextLines)
        repo.setContextLines(40)
        assertEquals(Settings.CONTEXT_LINES.last, repo.current().contextLines, "past the last choice the row offers, it reads as that one")
        repo.setContextLines(-3)
        assertEquals(Settings.CONTEXT_LINES.first, repo.current().contextLines, "below the first, it is none rather than a negative count")
    }

    @Test fun thePageGapIsOffUntilSetAndKeptInRange() = runBlocking {
        assertEquals(0, repo.current().studioPageGapSeconds)
        repo.setStudioPageGapSeconds(2)
        assertEquals(2, repo.current().studioPageGapSeconds)
        repo.setStudioPageGapSeconds(999)
        assertEquals(180, repo.current().studioPageGapSeconds, "past the last choice the row offers, it reads as that one")
        repo.setStudioPageGapSeconds(-1)
        assertEquals(0, repo.current().studioPageGapSeconds, "below the first, it is off rather than a negative wait")
    }

    /**
     * How often that pause comes: after every page until he spaces it out, and kept inside what Settings offers. A count
     * of 0, or a negative one, is a pause after every page rather than a pause that never comes.
     */
    @Test fun thePageGapComesAfterEveryPageUntilSpacedOut() = runBlocking {
        assertEquals(1, repo.current().studioPageGapPages)
        repo.setStudioPageGapPages(4)
        assertEquals(4, repo.current().studioPageGapPages)
        repo.setStudioPageGapPages(9999)
        assertEquals(500, repo.current().studioPageGapPages, "past the last choice the row offers, it reads as that one")
        repo.setStudioPageGapPages(0)
        assertEquals(1, repo.current().studioPageGapPages, "a pause after no pages at all is a pause after every one")
        repo.setStudioPageGapPages(-3)
        assertEquals(1, repo.current().studioPageGapPages, "a negative count waits after every page rather than never")
    }

    /** Threads are Automatic until he picks a count, and Automatic again when he clears it or the count is unusable. */
    @Test fun theCpuThreadCountIsAutomaticUntilChosen() = runBlocking {
        assertNull(repo.current().localCpuThreads)
        repo.setLocalCpuThreads(4)
        assertEquals(4, repo.current().localCpuThreads)
        repo.setLocalCpuThreads(null)
        assertNull(repo.current().localCpuThreads)
        // A stored count the runtime cannot take (a value written by another version) reads as Automatic, not as a crash.
        store.edit { it[intPreferencesKey("localCpuThreads")] = 999 }
        assertNull(repo.current().localCpuThreads)
    }

    @Test fun translationNotesAreTrimmedAndCapped() = runBlocking {
        repo.setTranslationNotes("  " + "n".repeat(TranslationNotes.MAX_CHARS + 50) + "  ")
        assertEquals(TranslationNotes.MAX_CHARS, repo.current().translationNotes.length)
        repo.setTranslationNotes("  Keep honorifics.  ")
        assertEquals("Keep honorifics.", repo.current().translationNotes)
    }

    @Test fun updateSettingsRoundTrip() = runBlocking {
        repo.setAutoUpdateCheck(false)
        repo.setUpdateCheckedAt(42L)
        assertFalse(repo.current().autoUpdateCheck)
        assertEquals(42L, repo.updateCheckedAt())
    }

    /** Set once after the first-start packs: a pack the user deletes later is not fetched again. */
    @Test fun theAutomaticPacksFlagStaysSet() = runBlocking {
        repo.setAutomaticPacksDone()
        assertTrue(repo.automaticPacksDone())
        store.edit { it[booleanPreferencesKey("automaticPacksDone")] = true }
        assertTrue(repo.automaticPacksDone())
    }

    /** The first-start flags start unset and stay set: models queued once, notifications asked once. */
    @Test fun theFirstStartFlagsStaySet() = runBlocking {
        assertFalse(repo.automaticModelsDone())
        assertFalse(repo.notificationsAsked())
        repo.setAutomaticModelsDone()
        repo.setNotificationsAsked()
        assertTrue(repo.automaticModelsDone())
        assertTrue(repo.notificationsAsked())
    }

    /** What Gemini learned about a model is kept per model, never shared with another. */
    @Test fun requestProfilesAreKeptPerModel() = runBlocking {
        repo.setRequestProfile(EngineId.GEMINI, "gemini-flash-latest", "JSON_ONLY")
        assertEquals("JSON_ONLY", repo.requestProfile(EngineId.GEMINI, "gemini-flash-latest"))
        assertNull(repo.requestProfile(EngineId.GEMINI, "gemma-3-27b-it"))
    }

    /**
     * Deleting the reader's font leaves the reader on Auto, not on the font saved before the catalogue existed.
     *
     * The choice was removed from the store, and "never chosen" is spelled by an absent key - which reads as the old
     * `bubbleFont`. A delete therefore changed the lettering to a font from years ago instead of to the default.
     */
    @Test fun forgettingTheChosenFontGoesBackToAuto() = runBlocking {
        raw("bubbleFont", BubbleFont.COMING_SOON.name)
        repo.setReaderFont("user:abc")
        assertEquals("user:abc", repo.current().readerFontId)

        repo.forgetFont("user:abc")

        assertNull(repo.current().readerFontId, "the font saved before the catalogue is not the answer")
    }

    @Test fun fontFavouritesToggleInOrder() = runBlocking {
        repo.toggleFontFavourite("cat:a"); repo.toggleFontFavourite("user:b"); repo.toggleFontFavourite("cat:c")
        repo.toggleFontFavourite("user:b")
        assertEquals(listOf("cat:a", "cat:c"), repo.fontFavourites.first())
    }

    /** From then To picked in quick succession is one change: the pair passed through (KO>EN) is not remembered. */
    @Test fun oneSidedPicksInQuickSuccessionRecordOnePair() = runBlocking {
        var t = 1_000_000L
        repo.now = { t }
        repo.setLanguages(Lang.JA, Lang.EN)
        repo.setSource(Lang.KO)
        t += 5_000
        repo.setTarget(Lang.FR)
        assertEquals(Lang.KO, repo.current().defaultSourceLang)
        assertEquals(Lang.FR, repo.current().defaultTargetLang)
        assertEquals(listOf(Lang.KO to Lang.FR, Lang.JA to Lang.EN), repo.recentPairs.first())
        t += 120_000
        repo.setSource(Lang.ZH)
        assertEquals(listOf(Lang.ZH to Lang.FR, Lang.KO to Lang.FR, Lang.JA to Lang.EN), repo.recentPairs.first(), "a pick much later is a new pair")
    }

    @Test fun settingBothLanguagesRemembersThePairNewestFirst() = runBlocking {
        repo.setLanguages(Lang.JA, Lang.EN)
        repo.setLanguages(Lang.KO, Lang.EN)
        repo.setLanguages(Lang.JA, Lang.EN)
        assertEquals(Lang.JA, repo.current().defaultSourceLang)
        assertEquals(Lang.EN, repo.current().defaultTargetLang)
        assertEquals(listOf(Lang.JA to Lang.EN, Lang.KO to Lang.EN), repo.recentPairs.first())
    }

    @Test fun recentPairsKeepFourAndSkipASameLanguagePairAndBrokenEntries() = runBlocking {
        for (src in listOf(Lang.JA, Lang.KO, Lang.ZH, Lang.ES, Lang.FR)) repo.setLanguages(src, Lang.EN)
        repo.setLanguages(Lang.EN, Lang.EN)
        assertEquals(listOf(Lang.FR, Lang.ES, Lang.ZH, Lang.KO), repo.recentPairs.first().map { it.first })
        raw("recentPairs", "JA>EN XX>EN KO EN>DE")
        assertEquals(listOf(Lang.JA to Lang.EN, Lang.EN to Lang.DE), repo.recentPairs.first())
    }

    @Test fun thePageTranslateTargetIsObservable() = runBlocking {
        assertEquals("en", repo.pageTranslateTargetFlow.first())
        repo.setPageTranslateTarget("de")
        assertEquals("de", repo.pageTranslateTargetFlow.first())
    }

    /** The Mihon folder is remembered until it is forgotten; forgetting it leaves no folder behind at all. */
    @Test fun theMihonFolderIsRememberedUntilItIsForgotten() = runBlocking {
        assertNull(repo.current().mihonTreeUri)
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AMihon"
        repo.setMihonTreeUri(tree)
        assertEquals(tree, repo.current().mihonTreeUri)
        repo.setMihonTreeUri(null)
        assertNull(repo.current().mihonTreeUri)
        repo.setMihonTreeUri("")
        assertNull(repo.current().mihonTreeUri, "a blank folder is no folder")
    }

    /**
     * The save folder and the save format are their own two values: the folder a batch writes into is not the folder it
     * scans (that grant is read-only), and a format nobody chose reads as a folder, which is what Mihon opens by default.
     */
    /** CBZ is the default save format, and the folder is still remembered when he picks it. */
    @Test fun theSaveFolderAndFormatAreRememberedAndDefaultToCBZ() = runBlocking {
        assertNull(repo.current().studioSaveTreeUri)
        assertEquals(SaveFormat.CBZ, repo.current().studioSaveFormat)
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AMihon"
        repo.setStudioSaveTreeUri(tree)
        repo.setStudioSaveFormat(SaveFormat.FOLDER)
        assertEquals(tree, repo.current().studioSaveTreeUri)
        assertEquals(SaveFormat.FOLDER, repo.current().studioSaveFormat)
        assertNull(repo.current().mihonTreeUri, "a save folder never writes the scan folder")
        repo.setStudioSaveTreeUri(null)
        assertNull(repo.current().studioSaveTreeUri)
        assertNull(repo.current().mihonTreeUri, "setting a save folder never wrote the scan folder either")
    }
}
