package com.smnexstudio.panelglass.feature.settings

import android.app.ActivityManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.EngineTarget
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.TranslationContract
import com.smnexstudio.panelglass.core.render.StudioFonts
import com.smnexstudio.panelglass.core.model.UserFont
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Settings' engine choice: explicit, never switched behind the user's back (CLAUDE.md › Engines). A keyed engine without
 * a key opens its sheet and leaves the selection alone; saving the key there completes it. The HTTP client fails every
 * request, so nothing here can reach a provider. Robolectric (JUnit 4 via vintage); the main dispatcher is unconfined.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
/**
 * The Try line names the engine once: a key of his own is already named after it, another engine's name adds something.
 */
class TryViaLineTest {
    @Test fun aCustomKeyIsNotPrecededByItsOwnEngineName() {
        assertEquals(
            "Custom AI 2 · gpt-4.1-mini · 412 ms",
            tryViaLine("Custom AI", "Custom AI 2", "gpt-4.1-mini", 412),
        )
    }

    @Test fun anotherEnginesNameIsKept() {
        assertEquals("Google Translate · 412 ms", tryViaLine("Google Translate", null, null, 412))
        assertEquals("Qwen · Custom AI 1 · qwen3 · 412 ms", tryViaLine("Qwen", "Custom AI 1", "qwen3", 412))
    }

    @Test fun aKeyThatIsNotNamedAfterItsEngineKeepsBoth() {
        assertEquals("Gemma · Local key · gemma-3 · 412 ms", tryViaLine("Gemma", "Local key", "gemma-3", 412))
    }
}

class SettingsViewModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rig: SettingsRig
    private val settings get() = rig.settings
    private val registry get() = rig.registry
    private val attempted get() = rig.attempted

    private val main = UnconfinedTestDispatcher()

    @Before fun setUp() {
        Dispatchers.setMain(main)
        rig = SettingsRig(context)
    }

    @After fun tearDown() {
        rig.close()
        // Everything the rig started is cancelled, but a continuation already queued still has to run: the test
        // dispatcher's queue first (that is where a ViewModel's scope dispatches), then the Android main looper. Left
        // queued, either one dispatches into a dispatcher that is being swapped back and fails with "Dispatchers.Main
        // is used concurrently with setting it", which is the race that made this class fail now and then.
        main.scheduler.runCurrent()
        main.scheduler.advanceUntilIdle()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // A cancellation is not an end. A coroutine the rig started can be suspended on a background dispatcher and
        // come back to Main afterwards; if Main is swapped back to the real one before it does, the swap itself throws
        // "Dispatchers.Main is used concurrently with setting it", which is how this class failed now and then on a
        // different test every time. So the queue keeps running until every scope has actually finished.
        runBlocking {
            var waited = 0L
            while (rig.anyRunning() && waited < 5_000L) {
                main.scheduler.runCurrent()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                delay(2)
                waited += 2
            }
        }
        Dispatchers.resetMain()
    }

    private fun vm() = rig.vm()

    private suspend fun engineBecomes(id: EngineId) = withTimeout(5_000) { settings.settings.first { it.readerEngineId == id } }

    private suspend fun batchEngineBecomes(id: EngineId) = withTimeout(5_000) { settings.settings.first { it.batchEngineId == id } }

    @Test fun aKeyedEngineWithoutAKeyOpensItsSheetAndKeepsTheSelection() = runBlocking<Unit> {
        val vm = vm()
        vm.selectEngine(EngineTarget.BROWSING, EngineId.GEMINI).join()
        assertEquals(EngineId.GEMINI, vm.needsKey.value)
        assertEquals(EngineId.GOOGLE, settings.current().readerEngineId)
    }

    @Test fun savingTheKeyFromThatSheetCompletesTheSelection() = runBlocking<Unit> {
        val vm = vm()
        vm.selectEngine(EngineTarget.BROWSING, EngineId.GEMINI).join()
        vm.saveEngineConfig(EngineId.GEMINI, "invented-key", "gemini-flash-latest")
        engineBecomes(EngineId.GEMINI)
        assertTrue(registry.hasKey(EngineId.GEMINI))
        assertEquals("gemini-flash-latest", settings.current().modelFor(EngineId.GEMINI))
        assertNull(vm.needsKey.value)
    }

    /** Closing the sheet first (or only changing the model) is not a choice of engine. */
    @Test fun aSheetClosedWithoutAKeySelectsNothing() = runBlocking<Unit> {
        val vm = vm()
        vm.selectEngine(EngineTarget.BROWSING, EngineId.GEMINI).join()
        vm.clearNeedsKey()
        vm.saveEngineConfig(EngineId.GEMINI, null, "gemini-flash-latest")
        withTimeout(5_000) { settings.settings.first { it.models[EngineId.GEMINI] == "gemini-flash-latest" } }
        assertEquals(EngineId.GOOGLE, settings.current().readerEngineId)
    }

    @Test fun anEngineThatNeedsNoKeyIsSelectedAtOnce() = runBlocking<Unit> {
        val vm = vm()
        vm.selectEngine(EngineTarget.BROWSING, EngineId.QWEN15_LOCAL).join()
        assertEquals(EngineId.QWEN15_LOCAL, settings.current().readerEngineId)
        assertNull(vm.needsKey.value)
    }

    /** The two choices are two: picking a batch engine leaves the browsing engine where it was, and the other way round. */
    @Test fun theBatchChoiceIsNotTheBrowsingChoice() = runBlocking<Unit> {
        val vm = vm()
        vm.selectEngine(EngineTarget.BATCHES, EngineId.QWEN15_LOCAL).join()
        batchEngineBecomes(EngineId.QWEN15_LOCAL)
        assertEquals("the reader's engine is untouched", EngineId.GOOGLE, settings.current().readerEngineId)
        vm.selectEngine(EngineTarget.BROWSING, EngineId.GOOGLE).join()
        assertEquals("the batch engine is untouched", EngineId.QWEN15_LOCAL, settings.current().batchEngineId)
    }

    /** A keyed batch engine with no key asks for the key, and saving it completes the batch choice, not the browsing one. */
    @Test fun aKeyedBatchEngineCompletesTheBatchChoice() = runBlocking<Unit> {
        val vm = vm()
        vm.selectEngine(EngineTarget.BATCHES, EngineId.GEMINI).join()
        assertEquals(EngineId.GEMINI, vm.needsKey.value)
        vm.saveEngineConfig(EngineId.GEMINI, "invented-key", "gemini-flash-latest")
        batchEngineBecomes(EngineId.GEMINI)
        assertEquals("saving a key does not move the reader's engine", EngineId.GOOGLE, settings.current().readerEngineId)
    }

    /**
     * A press in the list sets the one key the app translates with, and puts the batch engine on Custom AI.
     *
     * Two selections used to exist and the list could only mark one of them: the tick said one key while the engine row
     * named another. Marwan's call: one key, for the reader's pages and a batch alike. The browsing engine is his own
     * setting and a Custom AI press does not touch it.
     */
    @Test fun pickingACustomEntrySetsTheOneKeyAndTheBatchesEngine() = runBlocking<Unit> {
        val vm = vm()
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        registry.setCustomKey("c2", "invented-key")
        vm.selectCustomEntry("c2")
        withTimeout(5_000) { while (settings.current().customSelectedId != "c2") delay(10) }
        assertEquals("the app translates with the entry he picked", "c2", settings.current().customKeyInUse()?.id)
        batchEngineBecomes(EngineId.CUSTOM)
        assertEquals("a Custom AI pick moved the browsing engine", EngineId.GOOGLE, settings.current().readerEngineId)
    }

    /**
     * Auto-switch neither locks the pick nor moves it.
     *
     * The lock existed while a pick moved the reader's key and the switch owned that pointer. There is one selection
     * now, and the switch only lets the key ring walk his order when a key refuses - it never writes the selection.
     */
    @Test fun autoSwitchDoesNotLockThePick() = runBlocking<Unit> {
        val vm = vm()
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        registry.setCustomKey("c1", "invented-key")
        settings.setAutoSwitchCustomKeys(true)
        vm.selectCustomEntry("c2")
        withTimeout(5_000) { while (settings.current().customSelectedId != "c2") delay(10) }
        assertEquals("c2", settings.current().customKeyInUse()?.id)
    }

    /**
     * The Try box asks the key he selected, and says which key answered.
     *
     * It sent no entry at all, so the key ring fell back to whatever selection it found and the line under the box named
     * the engine's mirrored model: the box answered about one key while the list above it ticked another.
     */
    @Test fun theTryBoxAsksTheSelectedKey() = runBlocking<Unit> {
        val vm = vm()
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one", 1),
                // The shape is his own pick, so the box asks this one and the reply below is the only one it can be
                // reading: the ladder that walks the other shapes would spend the one answer on a second request and
                // report a network failure instead of what answered.
                CustomAiEntry(
                    "c2", "https://two.example/v1", "m-two", 2,
                    contract = TranslationContract.PLAIN_INSTRUCTION.name, contractManual = true,
                ),
            ),
        )
        registry.setCustomKey("c1", "invented-key")
        registry.setCustomKey("c2", "invented-key")
        settings.setCustomSelectedKey("c2")
        settings.setBatchEngine(EngineId.CUSTOM)
        vm.selectEngine(EngineTarget.BATCHES, EngineId.CUSTOM).join()
        vm.setTryInput("invented line")
        // One answer for the one line the box sends, in the target language, so the box also reports what answered
        // rather than only that it failed.
        rig.replies += 200 to """{"choices":[{"message":{"content":"an invented line"}}]}"""
        attempted.clear()

        vm.tryTranslate()

        val s = withTimeout(5_000) { vm.tryState.first { !it.running && (it.output != null || it.failure != null) } }
        assertTrue("the box never asked a server: ${s.failure}", attempted.isNotEmpty())
        assertEquals("the box asked a key that is not the one he selected", listOf("two.example"), attempted.distinct())
        val via = s.via.orEmpty()
        // The line names the engine that answered, not the row he pressed: it used to read "Preferred engine for
        // batches" about a call Custom AI answered. The engine is named once - the key's own name already carries it.
        val engineName = com.smnexstudio.panelglass.core.model.EngineId.CUSTOM.displayName
        assertTrue("the line does not start with the key that answered: $via", via.startsWith("Custom AI 2"))
        assertEquals(
            "the engine is named more than once in the line: $via",
            1,
            Regex(Regex.escape(engineName)).findAll(via).count(),
        )
        assertTrue("the line does not name the key that answered: $via", via.contains("Custom AI 2"))
        assertTrue("the line does not name the key's model: $via", via.contains("m-two"))
    }

    /** Try answers about the choice he picked last: the batch engine can be checked without changing what the reader uses. */
    @Test fun theTryBoxTestsTheChoiceLastPicked() = runBlocking<Unit> {
        val vm = vm()
        vm.setTryInput("invented line")
        assertEquals("browsing until he picks anything", EngineTarget.BROWSING, vm.tryTarget)
        vm.tryTranslate()
        withTimeout(5_000) { vm.tryState.first { !it.running && it.output != null } }

        vm.selectEngine(EngineTarget.BATCHES, EngineId.GOOGLE).join()
        assertEquals(EngineTarget.BATCHES, vm.tryTarget)
        assertEquals(EngineId.GOOGLE, vm.engineFor(EngineTarget.BATCHES))
        vm.tryTranslate()
        val s = withTimeout(5_000) { vm.tryState.first { !it.running && it.output != null } }
        assertEquals("EN(invented line)", s.output)
    }

    /** The selection is left alone; it resolves to MissingKey until a key is saved again. */
    @Test fun removingAKeyKeepsTheSelection() = runBlocking<Unit> {
        val vm = vm()
        registry.setKey(EngineId.GEMINI, "invented-key")
        vm.selectEngine(EngineTarget.BROWSING, EngineId.GEMINI).join()
        engineBecomes(EngineId.GEMINI)
        vm.removeKey(EngineId.GEMINI)
        withTimeout(5_000) { while (registry.hasKey(EngineId.GEMINI)) kotlinx.coroutines.yield() }
        assertEquals(EngineId.GEMINI, settings.current().readerEngineId)
    }

    @Test fun plannedEnginesAndModelsThisPhoneCannotHoldAreNotOffered() {
        val am = context.getSystemService(ActivityManager::class.java)
        shadowOf(am).setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 4L shl 30 })
        val small = vm().engines
        assertTrue(small.all { it.offered })
        assertFalse("Gemma 4 needs 8 GB", EngineId.GEMMA4_LOCAL in small)
        assertTrue(EngineId.GOOGLE in small && EngineId.GEMINI in small && EngineId.QWEN15_LOCAL in small)
        shadowOf(am).setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 12L shl 30 })
        assertTrue(EngineId.GEMMA4_LOCAL in vm().engines)
    }

    /** The Try box with a keyed engine and no key: a typed failure, no request, no other engine. */
    @Test fun theTryBoxWithoutAKeyFailsTypedWithoutARequest() = runBlocking<Unit> {
        settings.setReaderEngine(EngineId.GEMINI)
        val vm = vm()
        vm.setTryInput("invented line")
        vm.tryTranslate()
        val s = withTimeout(5_000) { vm.tryState.first { !it.running && it.failure != null } }
        assertEquals(EngineFailure.MissingKey(EngineId.GEMINI), s.failure)
        assertTrue(attempted.isEmpty())
    }

    @Test fun theTryBoxTranslatesWithTheSelectedOnDeviceEngine() = runBlocking<Unit> {
        val vm = vm()
        vm.setTryInput("invented line")
        vm.tryTranslate()
        val s = withTimeout(5_000) { vm.tryState.first { !it.running && it.output != null } }
        assertEquals("EN(invented line)", s.output)
        assertTrue(s.via!!.endsWith(" ms"))
        assertTrue("Google Translate is on-device", attempted.isEmpty())
    }

    /**
     * What the Try box showed belongs to the model it ran with: saving another model clears it and leaves the box ready
     * to run again, and Cancel always returns the box to ready.
     */
    @Test fun savingAnotherModelClearsTheTryBoxAndCancelStopsIt() = runBlocking<Unit> {
        val vm = vm() // the rig builds its registry here
        registry.setKey(EngineId.GEMINI, "invented-key")
        settings.setReaderEngine(EngineId.GEMINI)
        vm.setTryInput("invented line")
        vm.tryTranslate()
        val failed = withTimeout(5_000) { vm.tryState.first { !it.running && it.failure != null } }
        assertTrue("got ${failed.failure}", failed.failure is EngineFailure.Network)

        vm.saveEngineConfig(EngineId.GEMINI, null, "gemini-3.5-flash-lite")
        assertNull(vm.tryState.value.failure)
        assertFalse(vm.tryState.value.running)

        vm.cancelTry()
        assertFalse(vm.tryState.value.running)
        assertEquals("invented line", vm.tryState.value.input)
    }

    @Test fun swapTradesTheLanguagesAndRemembersThePair() = runBlocking<Unit> {
        val vm = vm()
        vm.setLanguages(Lang.JA, Lang.EN).join()
        vm.swapLanguages().join()
        assertEquals(Lang.EN, settings.current().defaultSourceLang)
        assertEquals(Lang.JA, settings.current().defaultTargetLang)
        assertEquals(listOf(Lang.EN to Lang.JA, Lang.JA to Lang.EN), settings.recentPairs.first())
    }

    @Test fun aTargetTheReaderCannotReadIsNotSwappedIn() = runBlocking<Unit> {
        val vm = vm()
        vm.setLanguages(Lang.JA, Lang.HI).join()
        assertFalse(vm.canSwap(settings.current()))
        vm.swapLanguages().join()
        assertEquals(Lang.JA, settings.current().defaultSourceLang)
        assertEquals(Lang.HI, settings.current().defaultTargetLang)
    }

    @Test fun updatingTheBlockListsSaysWhetherItWorked() = runBlocking<Unit> {
        val vm = vm()
        vm.updateBlockLists()
        withTimeout(5_000) { vm.blockListUpdate.first { it == BlockListUpdate.DONE } }
        rig.blockListsUpdate = false
        vm.updateBlockLists()
        withTimeout(5_000) { vm.blockListUpdate.first { it == BlockListUpdate.FAILED } }
        assertEquals(2, rig.blockListUpdates)
    }

    @Test fun cancellingAnUpdateAsksTheFetchThatIsRunningToStop() = runBlocking<Unit> {
        // The row's Cancel reaches the fetch rather than the screen: what stops is the download, and it stops between
        // sources so the list already cached stays whole.
        val vm = vm()
        rig.blockListHold = CompletableDeferred()
        vm.updateBlockLists()
        withTimeout(5_000) { vm.blockListUpdate.first { it == BlockListUpdate.RUNNING } }
        val stop = rig.lastStop
        assertNotNull("the update was handed a stop it can read", stop)
        vm.cancelBlockListUpdate()
        assertTrue("the fetch sees the ask", stop!!.asked())
        rig.blockListHold!!.complete(Unit)
    }

    @Test fun aStoppedUpdateIsToldApartFromAFailedOne() = runBlocking<Unit> {
        // His own tap is not the network failing: the row says the update stopped and his lists are as they were,
        // where a broken fetch would say it failed.
        val vm = vm()
        rig.blockListsUpdate = false
        val hold = CompletableDeferred<Unit>().also { rig.blockListHold = it }
        vm.updateBlockLists()
        withTimeout(5_000) { vm.blockListUpdate.first { it == BlockListUpdate.RUNNING } }
        vm.cancelBlockListUpdate()
        hold.complete(Unit)
        withTimeout(5_000) { while (vm.blockListUpdate.value == BlockListUpdate.RUNNING) delay(10) }
        assertEquals(BlockListUpdate.STOPPED, vm.blockListUpdate.value)
    }

    @Test fun theGlossaryIsCountedAcrossSeries() = runBlocking<Unit> {
        val vm = vm()
        rig.glossary.upsert(GlossaryEntry(seriesKey = "a.example/one", source = "Aki", target = "Aki"))
        rig.glossary.upsert(GlossaryEntry(seriesKey = "a.example/one", source = "Mori", target = "Forest"))
        rig.glossary.upsert(GlossaryEntry(seriesKey = "b.example/two", source = "Sora", target = "Sky"))
        val summary = withTimeout(5_000) { vm.glossarySummary.first { it.terms == 3 } }
        assertEquals(2, summary.series)
    }

    /**
     * The fonts are part of the figure, in all three places their bytes can sit: a downloaded family, his own font, and
     * the leftover of a download that never finished. A count that missed one would show a font as absent while its
     * bytes sat on the phone.
     */
    @Test fun theFontsAreMeasuredWhereverTheirBytesAre() = runBlocking<Unit> {
        val catalogue = java.io.File(context.filesDir, "fonts/catalogue/amiri").apply { mkdirs() }
        java.io.File(catalogue, "Amiri-Regular.ttf").writeBytes(ByteArray(4_096))
        // An install that failed after its transfer: the part file it left beside the family.
        java.io.File(catalogue, "incoming.part").writeBytes(ByteArray(1_024))
        val mine = java.io.File(context.filesDir, "fonts/user").apply { mkdirs() }
        java.io.File(mine, "0123.ttf").writeBytes(ByteArray(2_048))
        // A file with no row is not a font he has: the count reads the rows, and the bytes read the folder.
        rig.db.userFonts().upsert(UserFont("user:0123", "Mine", "Mine", mapOf("regular" to "0123.ttf")))

        val vm = vm()
        vm.loadStorage().join()
        val st = withTimeout(5_000) { vm.storage.first { it != null } }!!
        assertEquals("both fonts and the leftover", 4_096L + 1_024L + 2_048L, st.fonts)
        assertEquals("one downloaded family and one of his own", 2, st.fontCount)
        assertTrue("the total has to carry them", st.total >= st.fonts)
    }

    /**
     * Deleting a downloaded family from the Storage list removes its files and forgets the pick that named it, and the
     * page's number drops to what is left: the list and the figure are one measurement.
     */
    @Test fun deletingADownloadedFamilyTakesItsBytesAndItsPickAway() = runBlocking<Unit> {
        StudioFonts.init(context)
        val family = java.io.File(context.filesDir, "fonts/catalogue/amiri").apply { mkdirs() }
        val installed = java.io.File(family, "Amiri-Regular.ttf").apply { writeBytes(ByteArray(4_096)) }
        rig.settings.setFontFor(FontRole.DIALOGUE, "cat:amiri")
        val vm = vm()
        vm.loadStorage().join()

        val row = withTimeout(5_000) { vm.fontStorage.first { it.isNotEmpty() } }.single { it.kind == FontStorageKind.FAMILY }
        assertEquals("cat:amiri", row.id)
        assertEquals(4_096L, row.bytes)

        vm.deleteFontRow(row)
        val after = withTimeout(5_000) { vm.storage.first { it != null && it.fonts == 0L } }!!
        assertEquals(0L, after.fonts)
        assertEquals(0, after.fontCount)
        assertFalse("the family's file has to go", installed.exists())
        assertNull("the pick that named it cannot survive it", rig.settings.current().fontDialogue)
    }

    /**
     * The two places an unfinished download leaves bytes: the part file inside a family's folder, and the staging copy
     * Android's downloader wrote outside internal storage. Both are listed as leftovers and both can be deleted from
     * here, because nothing else would ever remove them.
     */
    @Test fun theLeftoversOfAnUnfinishedDownloadAreListedAndDeletable() = runBlocking<Unit> {
        StudioFonts.init(context)
        val family = java.io.File(context.filesDir, "fonts/catalogue/amiri").apply { mkdirs() }
        val inside = java.io.File(family, "incoming.part").apply { writeBytes(ByteArray(1_000)) }
        val staged = java.io.File(java.io.File(context.getExternalFilesDir(null), "font-downloads/amiri"), "Amiri-Regular.ttf.part")
            .apply { parentFile!!.mkdirs(); writeBytes(ByteArray(500)) }
        val vm = vm()
        vm.loadStorage().join()

        val leftovers = withTimeout(5_000) { vm.fontStorage.first { it.isNotEmpty() } }.filter { it.kind == FontStorageKind.LEFTOVER }
        assertEquals("one inside the family's folder and one staged", 2, leftovers.size)
        leftovers.forEach { vm.deleteFontRow(it) }

        withTimeout(5_000) { while (vm.fontStorage.value.any { it.kind == FontStorageKind.LEFTOVER }) delay(20) }
        assertFalse("the part file inside the folder", inside.exists())
        assertFalse("the staged copy", staged.exists())
    }

    /**
     * His own font counts and deletes here, and the families the app ships never appear: they are part of the app, not
     * something he can delete to save room.
     */
    @Test fun hisOwnFontIsListedAndTheBundledFamiliesAreNot() = runBlocking<Unit> {
        StudioFonts.init(context)
        val mine = java.io.File(context.filesDir, "fonts/user").apply { mkdirs() }
        java.io.File(mine, "0123.ttf").writeBytes(ByteArray(2_048))
        rig.db.userFonts().upsert(UserFont("user:0123", "Mine", "Mine", mapOf("regular" to "0123.ttf")))
        val vm = vm()
        vm.loadStorage().join()

        val rows = withTimeout(5_000) { vm.fontStorage.first { it.isNotEmpty() } }
        assertEquals(listOf("user:0123"), rows.map { it.id })
        assertEquals(2_048L, rows.single().bytes)
        assertTrue(
            "a bundled family is the app, not his storage",
            rows.none { it.id == "cat:tajawal" || it.id == "cat:lalezar" },
        )

        vm.deleteFontRow(rows.single())
        withTimeout(5_000) { while (vm.fontStorage.value.isNotEmpty()) delay(20) }
        assertFalse(java.io.File(mine, "0123.ttf").exists())
        assertTrue(rig.db.userFonts().all().isEmpty())
    }

    /**
     * A family this build's catalogue no longer carries still has its bytes on the phone, so the row is real and the
     * delete has to reach it. It used to resolve the id through the catalogue and do nothing at all, which left a row
     * that could never be removed by the one action it offered.
     */
    @Test fun aFamilyTheCatalogueDroppedIsDeletedFromTheList() = runBlocking<Unit> {
        StudioFonts.init(context)
        val family = java.io.File(context.filesDir, "fonts/catalogue/dropped_family").apply { mkdirs() }
        val installed = java.io.File(family, "Dropped-Regular.ttf").apply { writeBytes(ByteArray(3_000)) }
        rig.settings.setReaderFont("cat:dropped_family")
        val vm = vm()
        vm.loadStorage().join()

        val row = withTimeout(5_000) { vm.fontStorage.first { it.isNotEmpty() } }.single()
        assertEquals("cat:dropped_family", row.id)
        assertEquals(FontStorageKind.FAMILY, row.kind)

        vm.deleteFontRow(row)
        withTimeout(5_000) { while (vm.fontStorage.value.isNotEmpty()) delay(20) }
        assertFalse("the family's file has to go", installed.exists())
        assertNull("the pick that named it cannot survive it", rig.settings.current().readerFontId)
        assertNull("nothing failed, so nothing is reported", vm.fontDeleteFailed.value)
    }

    /** When the bytes cannot all be removed, the sheet says which font it was: a tap that leaves something behind, silently, is not an answer. */
    @Test fun aDeleteThatCannotRemoveTheFilesNamesTheFontItCouldNot() = runBlocking<Unit> {
        StudioFonts.init(context)
        val family = java.io.File(context.filesDir, "fonts/catalogue/dropped_family").apply { mkdirs() }
        java.io.File(family, "Dropped-Regular.ttf").writeBytes(ByteArray(3_000))
        // A directory inside the family's folder: `delete()` refuses a non-empty one, which is a delete that fails
        // without needing the test to run as a user whose permissions can be changed.
        java.io.File(family, "stuck").apply { mkdirs(); java.io.File(this, "file.ttf").writeBytes(ByteArray(8)) }
        val vm = vm()
        vm.loadStorage().join()

        val row = withTimeout(5_000) { vm.fontStorage.first { it.isNotEmpty() } }.single()
        vm.deleteFontRow(row)
        val named = withTimeout(5_000) { vm.fontDeleteFailed.first { it != null } }
        assertEquals("the failure has to name the row the tap was on", row.title, named)
    }

    @Test fun storageIsMeasuredFromThePhone() = runBlocking<Unit> {
        val vm = vm()
        vm.loadStorage().join()
        val st = withTimeout(5_000) { vm.storage.first { it != null } }!!
        assertEquals(0L, st.cache)
        assertEquals(st.models + st.packs + st.studio + st.cache + st.browsing + st.fonts, st.total)
        assertEquals(st.packCount * StorageSummary.PACK_BYTES, st.packs)
    }

    /**
     * The figure at the top of the page is honest about the reader's browsing data: it is measured and added, not left
     * out of a total that used to read low by however much browsing had put on the phone.
     */
    @Test fun theReaderSBrowsingDataIsPartOfTheFigure() = runBlocking<Unit> {
        rig.browsingBytes = 7_000_000
        val vm = vm()
        vm.loadStorage().join()
        val st = withTimeout(5_000) { vm.storage.first { it != null } }!!
        assertEquals(7_000_000L, st.browsing)
        assertEquals(st.models + st.packs + st.studio + st.cache + st.browsing + st.fonts, st.total)
    }

    /**
     * Settings › Storage › Browsing data: the row runs the reader's own wipe once, and says it went all the way when the
     * store reports nothing left behind.
     */
    @Test fun clearingBrowsingDataRunsTheWipeAndSaysItCleared() = runBlocking<Unit> {
        val vm = vm()
        vm.clearBrowsingData().join()
        assertEquals(1, rig.browsingWipes)
        assertEquals(BrowsingWipe.CLEARED, vm.browsingWipe.value)
    }

    /**
     * A surface the phone would not clear is not a crash and not a success: the row has to be able to say that some of
     * it stayed, which is the whole reason the store counts its failures instead of throwing the first one.
     */
    @Test fun aWipeThePhoneOnlyPartlyClearedIsNotReportedAsCleared() = runBlocking<Unit> {
        rig.browsingKept = 1
        val vm = vm()
        vm.clearBrowsingData().join()
        assertEquals(BrowsingWipe.PARTIAL, vm.browsingWipe.value)
    }
}
