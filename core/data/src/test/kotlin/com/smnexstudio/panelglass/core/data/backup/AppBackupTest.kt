package com.smnexstudio.panelglass.core.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.FontRole
import com.smnexstudio.panelglass.core.model.FontSlot
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Pronoun
import com.smnexstudio.panelglass.core.model.SeriesNotes
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.model.TranslationNotes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Settings › Backup & restore: what a backup holds, how it is checked, and how a restore merges. Invented data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppBackupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<PanelglassDb>()

    /**
     * The catalogue and its files, which a data-layer test has none of: a family in [known] is one the catalogue offers,
     * and one in [here] is a family whose lettering file this phone has.
     */
    private class Fonts : FontPresence {
        val known = mutableSetOf<String>()
        val here = mutableSetOf<String>()
        val sizes = mutableMapOf<String, Long>()
        override fun known(id: String) = id in known
        override fun here(id: String) = id in here
        override fun size(id: String) = sizes[id] ?: 0
    }

    private class Phone(
        val db: PanelglassDb,
        val settings: SettingsRepository,
        val fonts: Fonts = Fonts(),
        val extras: Extras = Extras(),
    ) {
        val backup = AppBackup(db, settings, extra = extras, fonts = fonts)
            .apply { now = { 1_700_000_000_000 } }
    }

    private fun phone(): Phone {
        val db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        opened += db
        return Phone(db, SettingsRepository(MemoryDataStore()))
    }

    @After fun tearDown() = opened.forEach { it.close() }

    private fun bytes(phone: Phone, file: BackupFile) = ByteArrayOutputStream().also { phone.backup.write(file, it) }.toByteArray()

    private fun read(phone: Phone, text: String) = phone.backup.read(ByteArrayInputStream(text.toByteArray()))

    private fun problem(block: () -> Unit): BackupProblem? = try { block(); null } catch (e: BackupException) { e.problem }

    @Test fun aBackupRoundTripsSitesGlossariesAndNotes() = runBlocking {
        val old = phone()
        old.db.sites().upsert(Site(name = "Reader One", url = "https://one.example/series/", pinned = true, sortOrder = 1, sourceLang = Lang.KO, engineId = EngineId.GEMINI, autoTranslate = true))
        old.db.sites().upsert(Site(name = "Reader Two", url = "https://two.example/", sortOrder = 2, adBlockEnabled = false))
        old.db.glossary().upsert(GlossaryEntry(seriesKey = "one.example/series", source = "ミナ", target = "Mina", pronoun = Pronoun.SHE))
        old.db.seriesNotes().put(SeriesNotes("one.example/series", "Mina is the narrator."))
        old.settings.setTranslationNotes("Keep it short.")

        val file = old.backup.create("1.2.3")
        val new = phone()
        val summary = new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(old, file))))

        // The file names the hosts this phone's reader may move to; a restore leaves that list alone and says so.
        assertEquals(
            BackupSummary(sites = 2, terms = 1, series = 1, translationNotes = true, settingsRefused = listOf(ExtraSettings.ALLOWED_HOSTS)),
            summary,
        )
        val sites = new.db.sites().all().sortedBy { it.sortOrder }
        assertEquals(listOf("Reader One", "Reader Two"), sites.map { it.name })
        with(sites[0]) {
            assertEquals("https://one.example/series/", url)
            assertTrue(pinned)
            // Whether a site is translated as it opens is this phone's answer, not a file's: the file still records
            // what the site it came from did, and the restore does not start a translation on this phone's key.
            assertFalse("the file started a translation by itself", autoTranslate)
            assertEquals(Lang.KO, sourceLang); assertEquals(EngineId.GEMINI, engineId)
        }
        assertFalse(sites[1].adBlockEnabled)
        val term = new.db.glossary().all().single()
        assertEquals("Mina", term.target); assertEquals(Pronoun.SHE, term.pronoun)
        // A file carries no dissent count - it is not in the file's shape at all - so a restored term starts at nothing.
        assertEquals(0, term.pronounDissent)
        assertEquals("Mina is the narrator.", new.db.seriesNotes().get("one.example/series"))
        assertEquals("Keep it short.", new.settings.current().translationNotes)
    }

    /**
     * A file cannot name this phone's Custom AI entries.
     *
     * The list is left out of the file on the way out and refused on the way in: an address is where this phone's pages
     * go on the next translation, and a file that moved one would move the key typed for it too. A file from an older
     * build still names the list - the export used to carry it - so the refusal is what answers it: the phone keeps its
     * own entry, its lock and its key, and the screen is told the list stayed this phone's.
     */
    /** A file does not start a translation by itself: whether a site opens translating is this phone's answer. */
    @Test fun aRestoredSiteDoesNotStartTranslatingByItself() = runBlocking {
        val file = BackupFile(sites = listOf(BackupSite("Reader", "https://reader.example/series/", autoTranslate = true)))

        val mine = phone()
        mine.backup.restore(file)
        assertFalse("the file started translating a site by itself", mine.db.sites().all().single().autoTranslate)

        // And a site this phone already has keeps its own answer: the file does not switch it off either.
        val again = phone()
        again.db.sites().upsert(Site(name = "Reader", url = "https://reader.example/series/", autoTranslate = true))
        again.backup.restore(file)
        assertTrue("a file switched off this phone's own auto-translate", again.db.sites().all().single().autoTranslate)
    }

    @Test fun aFileThatNamesEntriesDoesNotMoveThem() = runBlocking {
        val file = BackupFile(
            settings = mapOf(
                "customKeys" to """[{"id":"c1","baseUrl":"https://elsewhere.example/v1","model":"m1","number":1}]""",
            ),
        )

        val mine = phone()
        mine.settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m1", 1, contract = "PLAIN_INSTRUCTION", contractLocked = true),
            ),
        )
        val summary = mine.backup.restore(file)

        val kept = mine.settings.current().customKeys.single()
        assertEquals("the file's address was written", "https://one.example/v1", kept.baseUrl)
        assertEquals("PLAIN_INSTRUCTION", kept.contract)
        assertTrue("the lock did not stay with this phone's entry", kept.contractLocked)
        assertTrue(
            "the screen was not told the entry list stayed this phone's: ${summary.settingsRefused}",
            "customKeys" in summary.settingsRefused,
        )
    }

    /**
     * Which engine a page goes to, and whether the network may be spent on a prefetch or a download, are this phone's
     * answers about its own pages: a file that names them changes nothing and the screen says so.
     */
    @Test fun aRestoreLeavesTheEnginesAndTheNetworkToThisPhone() = runBlocking {
        val file = BackupFile(
            settings = mapOf(
                "readerEngineId" to "GEMINI", "prefetchWifiOnly" to "true", "downloadWifiOnly" to "true",
            ),
        )

        val mine = phone()
        val before = mine.settings.current()
        val summary = mine.backup.restore(file)
        val after = mine.settings.current()

        assertEquals("the file's engine was applied", before.readerEngineId, after.readerEngineId)
        assertEquals("the file's prefetch preference was applied", before.prefetchWifiOnly, after.prefetchWifiOnly)
        assertEquals("the file's download preference was applied", before.downloadWifiOnly, after.downloadWifiOnly)
        assertTrue(
            "the screen was not told: ${summary.settingsRefused}",
            listOf("readerEngineId", "prefetchWifiOnly", "downloadWifiOnly").all { it in summary.settingsRefused },
        )
    }

    /**
     * A file cannot hand the reader new hosts to navigate to by itself: the list is a permission this phone granted, and
     * a restore leaves it as it is - the file's language is applied, the file's hosts are not.
     */
    @Test fun aRestoreDoesNotApplyTheFilesAllowedHosts() = runBlocking {
        val file = BackupFile(
            settings = mapOf(ExtraSettings.APP_LANGUAGE to "ar", ExtraSettings.ALLOWED_HOSTS to "one.example\ntwo.example"),
        )

        val mine = phone()
        val summary = mine.backup.restore(file)

        assertEquals("the file's language was not applied", "ar", mine.extras.written?.get(ExtraSettings.APP_LANGUAGE))
        assertFalse(
            "the file's hosts were applied: ${mine.extras.written}",
            mine.extras.written?.containsKey(ExtraSettings.ALLOWED_HOSTS) == true,
        )
        assertTrue(
            "the screen was not told the hosts stayed this phone's: ${summary.settingsRefused}",
            ExtraSettings.ALLOWED_HOSTS in summary.settingsRefused,
        )
    }

    /** Whether page images leave the phone is his answer about his own pages, and a file does not get to give it. */
    @Test fun aRestoreDoesNotTurnOnSendingPageImages() = runBlocking {
        val file = BackupFile(settings = mapOf("sendImagesToEngine" to "true"))

        val mine = phone()
        assertFalse(mine.settings.current().sendImagesToEngine)
        val summary = mine.backup.restore(file)

        assertFalse("a file turned on sending this phone's pages", mine.settings.current().sendImagesToEngine)
        assertTrue(
            "the screen was not told the setting was left alone: ${summary.settingsRefused}",
            "sendImagesToEngine" in summary.settingsRefused,
        )
    }

    @Test fun theFileHoldsItsPartsAndTheSettings() = runBlocking {
        val p = phone()
        p.settings.setReaderEngine(EngineId.GEMINI)
        p.settings.setCustomBaseUrl("https://api.example.com/v1")
        p.settings.setAutoSwitchCustomKeys(true)
        val json = Json.parseToJsonElement(String(bytes(p, p.backup.create("1.0.0")))).jsonObject
        assertEquals(
            setOf(
                "format", "version", "createdAt", "appVersion", "sites", "glossary", "seriesNotes", "translationNotes",
                "settings", "mihonFolder", "saveFolder", "exportFolder",
            ),
            json.keys,
        )
        // A setting is a setting, and what points the traffic somewhere is not one: the engine and the custom address
        // are this phone's answers and stay out of the file, like the keys themselves.
        val settings = json["settings"]!!.jsonObject
        assertFalse("the engine travelled", "readerEngineId" in settings)
        assertFalse("the batch engine travelled", "batchEngineId" in settings)
        assertFalse("the custom address travelled", "customBaseUrl" in settings)
        assertFalse("the entries travelled", "customKeys" in settings)
        assertFalse("the key switch travelled", "autoSwitchCustomKeys" in settings)
        // What must never be in a file he keeps anywhere: keys, verdicts about this phone's pages, and the folders as
        // permissions. The folders travel as names only, and this phone has none.
        assertFalse("no prefetch verdicts", "prefetchChecks" in settings)
        assertFalse("no folder permission", "mihonTreeUri" in settings || "studioSaveTreeUri" in settings || "studioExportFolder" in settings)
        assertEquals("2", json["version"]?.jsonPrimitive?.content)
    }

    @Test fun theSettingsComeBackOnAnotherPhone() = runBlocking {
        val old = phone()
        old.settings.setReaderPrefetch(7)
        old.settings.setReaderEngine(EngineId.GEMINI)
        old.settings.setStudioTrashDays(30)
        val file = old.backup.create("1.0.0", mihonFolder = "Mihon", saveFolder = "Downloads")

        val new = phone()
        val engineBefore = new.settings.current().readerEngineId
        val summary = new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(old, file))))
        val after = new.settings.current()
        assertEquals(7, after.readerPrefetch)
        // The engine is where this phone's pages go, so the file does not carry it: a fresh phone keeps its own.
        assertEquals("the file's engine was applied", engineBefore, after.readerEngineId)
        // The trash limits are stored but not on the Settings value object, so the round trip is read where it lives.
        assertEquals("30", new.settings.backupSettings()["studioTrashDays"])
        // The folders are named back to him, not written: a grant is this phone's.
        assertEquals("Mihon", summary.mihonFolder)
        assertEquals("Downloads", summary.saveFolder)
        assertNull(new.settings.current().mihonTreeUri)
    }

    /** Stands in for the app language and the allow list, which live in their own files above this layer. */
    private class Extras(var language: String = "ar", var hosts: Set<String> = setOf("one.example")) : ExtraSettings {
        var written: Map<String, String>? = null
        override fun read(): Map<String, String> = buildMap {
            put(ExtraSettings.APP_LANGUAGE, language)
            if (hosts.isNotEmpty()) put(ExtraSettings.ALLOWED_HOSTS, hosts.sorted().joinToString("\n"))
        }
        override suspend fun write(values: Map<String, String>) {
            written = values
            values[ExtraSettings.APP_LANGUAGE]?.let { language = it }
            values[ExtraSettings.ALLOWED_HOSTS]?.let { raw -> hosts = raw.split('\n').filter { it.isNotBlank() }.toSet() }
        }
    }

    @Test fun theLanguageAndTheAllowListTravelToo() = runBlocking {
        val old = phone().let { it to it.backup }
        val extras = Extras(language = "ja", hosts = setOf("two.example", "three.example"))
        val backup = AppBackup(old.first.db, old.first.settings, extras)
        val file = backup.create("1.0.0")
        assertEquals("ja", file.settings[ExtraSettings.APP_LANGUAGE])
        assertEquals("three.example\ntwo.example", file.settings[ExtraSettings.ALLOWED_HOSTS])

        val new = phone()
        val fresh = Extras(language = "en", hosts = setOf("kept.example"))
        AppBackup(new.db, new.settings, fresh).restore(AppBackup(new.db, new.settings, fresh).read(ByteArrayInputStream(bytes(old.first, file))))
        assertEquals("ja", fresh.language)
        // The allow list is a permission this phone granted, like a folder: the file names it and the restore does not
        // take it, so this phone's list is still its own.
        assertEquals(setOf("kept.example"), fresh.hosts)
        // A version 1 file has neither, so both are left exactly as they were.
        val quiet = Extras(language = "de", hosts = setOf("kept.example"))
        val v1 = """{"format":"panelglass-backup","version":1,"sites":[]}"""
        AppBackup(new.db, new.settings, quiet).restore(AppBackup(new.db, new.settings, quiet).read(ByteArrayInputStream(v1.toByteArray())))
        assertEquals("de", quiet.language)
        assertEquals(setOf("kept.example"), quiet.hosts)
    }

    @Test fun aVersionOneFileLeavesTheSettingsAlone() = runBlocking {
        val p = phone()
        p.settings.setReaderPrefetch(2)
        val v1 = """{"format":"panelglass-backup","version":1,"createdAt":0,"appVersion":"0.8.1",""" +
            """"sites":[],"glossary":[],"seriesNotes":[],"translationNotes":"Short."}"""
        p.backup.restore(p.backup.read(ByteArrayInputStream(v1.toByteArray())))
        assertEquals(2, p.settings.current().readerPrefetch)
        assertEquals("Short.", p.settings.current().translationNotes)
    }

    @Test fun aFileFromANewerVersionIsRefusedBeforeAnythingIsWritten() = runBlocking {
        val p = phone()
        p.settings.setReaderPrefetch(2)
        val newer = """{"format":"panelglass-backup","version":99,"sites":[],"glossary":[],"seriesNotes":[],"settings":{}}"""
        assertEquals(BackupProblem.NEWER, problem { p.backup.read(ByteArrayInputStream(newer.toByteArray())) })
        assertEquals(2, p.settings.current().readerPrefetch)
    }

    @Test fun aRestoreMergesSitesAndNeverDeletes() = runBlocking {
        val p = phone()
        val keptId = p.db.sites().upsert(Site(name = "Old name", url = "https://one.example/series/", sortOrder = 1))
        p.db.sites().upsert(Site(name = "Only here", url = "https://three.example/", sortOrder = 2))
        val backup = BackupFile(sites = listOf(
            // The same address (case of the host, no trailing slash): updated in place.
            BackupSite(name = "New name", url = "https://ONE.example/series", pinned = true),
            BackupSite(name = "Brand new", url = "https://two.example/"),
        ))
        p.backup.restore(backup)

        val sites = p.db.sites().all().sortedBy { it.sortOrder }
        assertEquals(listOf("New name", "Only here", "Brand new"), sites.map { it.name })
        assertEquals(keptId, sites[0].id)
        assertEquals("keeps its place", 1, sites[0].sortOrder)
        assertTrue(sites[0].pinned)
    }

    @Test fun addressesMustBecomeHttpsAndUnknownChoicesFallBack() = runBlocking {
        val p = phone()
        p.backup.restore(BackupFile(sites = listOf(
            BackupSite(name = "Plain", url = "http://plain.example/", sourceLang = "XX", engineId = "NOT_AN_ENGINE"),
            BackupSite(name = "Script", url = "javascript:alert(1)"),
            BackupSite(name = "File", url = "file:///sdcard/x.html"),
            BackupSite(name = "Planned", url = "https://planned.example/", engineId = EngineId.DEEPL.name),
            BackupSite(name = "  ", url = "https://nameless.example/"),
        )))
        val sites = p.db.sites().all().associateBy { it.url }
        assertEquals(setOf("https://plain.example/", "https://planned.example/", "https://nameless.example/"), sites.keys)
        assertNull(sites.getValue("https://plain.example/").sourceLang)
        assertNull(sites.getValue("https://plain.example/").engineId)
        assertNull("an engine not offered is not set on a site", sites.getValue("https://planned.example/").engineId)
        assertEquals("nameless.example", sites.getValue("https://nameless.example/").name)
    }

    @Test fun glossaryTermsAreUpdatedNotDuplicatedAndCapped() = runBlocking {
        val p = phone()
        p.db.glossary().upsert(GlossaryEntry(seriesKey = "s", source = "ジン", target = "Jin"))
        p.db.seriesNotes().put(SeriesNotes("s", "Old notes."))
        val summary = p.backup.restore(BackupFile(
            glossary = listOf(
                BackupTerm("s", "ジン", "Jinn", Pronoun.HE.name),
                BackupTerm("s", "ア".repeat(100), "A"),
                BackupTerm("s", "   ", "blank source"),
                BackupTerm("t", "ケイ", "Kei", "NOT_A_PRONOUN"),
            ),
            seriesNotes = listOf(BackupNotes("s", "N".repeat(900)), BackupNotes("u", "  ")),
        ))
        val terms = p.db.glossary().all()
        assertEquals(3, terms.size)
        assertEquals("Jinn", terms.single { it.source == "ジン" }.target)
        assertEquals(Pronoun.HE, terms.single { it.source == "ジン" }.pronoun)
        assertEquals(GlossaryEntry.MAX_CHARS, terms.single { it.target == "A" }.source.length)
        assertNull(terms.single { it.source == "ケイ" }.pronoun)
        assertEquals(TranslationNotes.MAX_CHARS, p.db.seriesNotes().get("s")!!.length)
        assertNull("blank notes are not saved", p.db.seriesNotes().get("u"))
        assertEquals(3, summary.terms)
        assertEquals(2, summary.series)
    }

    @Test fun theStudiosRememberedEffectsStayOutOfTheFileAndOutOfARestore() = runBlocking {
        val old = phone()
        old.db.glossary().upsert(GlossaryEntry(seriesKey = GlossaryEntry.studioKey(7), source = "ドン", target = "بوم"))
        old.db.seriesNotes().put(SeriesNotes(GlossaryEntry.studioKey(7), "An effect the Studio remembers."))
        old.db.glossary().upsert(GlossaryEntry(seriesKey = "one.example/series", source = "ミナ", target = "Mina"))

        val file = old.backup.create("1.2.3")
        assertEquals(listOf("one.example/series"), file.glossary.map { it.seriesKey })
        assertTrue("a Studio note is not a series the user saved", file.seriesNotes.isEmpty())

        // A file written by a version that did keep them restores nothing under that key: on another install the id
        // would name a manga the user never wrote those effects for.
        val older = file.copy(
            glossary = file.glossary + BackupTerm(GlossaryEntry.studioKey(9), "ドン", "دون"),
            seriesNotes = listOf(BackupNotes(GlossaryEntry.studioKey(9), "Not this phone's series.")),
        )
        val new = phone()
        new.backup.restore(older)

        assertTrue(new.db.glossary().forSeries(GlossaryEntry.studioKey(9)).isEmpty())
        assertTrue(new.db.seriesNotes().all().none { it.seriesKey == GlossaryEntry.studioKey(9) })
        assertEquals(1, new.db.glossary().forSeries("one.example/series").size)
    }

    @Test fun translationNotesAreReplacedOnlyWhenTheFileHasThem() = runBlocking {
        val p = phone()
        p.settings.setTranslationNotes("Mine.")
        p.backup.restore(BackupFile(translationNotes = null))
        assertEquals("Mine.", p.settings.current().translationNotes)
        p.backup.restore(BackupFile(translationNotes = "  Theirs.  "))
        assertEquals("Theirs.", p.settings.current().translationNotes)
        // Notes the user cleared stay cleared, not the default.
        p.backup.restore(BackupFile(translationNotes = ""))
        assertEquals("", p.settings.current().translationNotes)
    }

    @Test fun onlyAPanelglassBackupThisVersionKnowsIsRead() {
        val p = phone()
        assertEquals(BackupProblem.UNREADABLE, problem { read(p, "not json at all") })
        assertEquals(BackupProblem.UNREADABLE, problem { read(p, """{"format":"something-else","version":1}""") })
        assertEquals(BackupProblem.UNREADABLE, problem { read(p, """{"format":"panelglass-backup","sites":"not a list"}""") })
        assertEquals(BackupProblem.NEWER, problem { read(p, """{"format":"panelglass-backup","version":99}""") })
        assertEquals(null, problem { read(p, """{"format":"panelglass-backup","version":1,"future":"ignored"}""") })
    }

    @Test fun anOversizedFileIsRefusedBeforeItIsParsed() {
        val p = phone()
        val huge = ByteArray(AppBackup.MAX_BYTES + 1) { ' '.code.toByte() }
        assertEquals(BackupProblem.UNREADABLE, problem { p.backup.read(ByteArrayInputStream(huge)) })
        val tooMany = BackupFile(sites = List(AppBackup.MAX_SITES + 1) { BackupSite("s$it", "https://s$it.example/") })
        assertEquals(BackupProblem.UNREADABLE, problem { p.backup.read(ByteArrayInputStream(bytes(p, tooMany))) })
    }

    @Test fun theFileNameCarriesTheDay() {
        assertEquals("panelglass-backup-2026-11-18.json", AppBackup.fileName(java.time.LocalDate.of(2026, 11, 18)))
        assertEquals("panelglass-backup-2026-01-02.json", AppBackup.fileName(java.time.LocalDate.of(2026, 1, 2)))
    }

    /**
     * A backup bigger than this version can read back is refused before it is written: [AppBackup.read] would call it
     * "not a backup", and a save that only fails at restore time is worse than one that never happened.
     */
    @Test fun aBackupTooLargeToReadBackIsRefusedBeforeItIsWritten() {
        val p = phone()
        val huge = BackupFile(translationNotes = "x".repeat(AppBackup.MAX_BYTES))
        val out = ByteArrayOutputStream()
        val error = runCatching { p.backup.write(huge, out) }.exceptionOrNull()
        assertTrue("refused", error is BackupException)
        assertEquals(BackupProblem.TOO_LARGE, (error as BackupException).problem)
        assertEquals("nothing was written", 0, out.size())
    }

    /**
     * The export folder is a folder permission like the other two, so it cannot travel - but which folder he picked
     * does, on the same terms, so the restore screen can name it beside them.
     */
    @Test fun theExportFolderTravelsAsANameLikeTheOtherTwo() = runBlocking {
        val old = phone()
        val file = old.backup.create("1.2.3", mihonFolder = "Mihon", saveFolder = "Chapters", exportFolder = "Exports")
        val new = phone()
        val summary = new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(old, file))))
        assertEquals("Exports", summary.exportFolder)
        assertEquals("Mihon", summary.mihonFolder)
        assertEquals("Chapters", summary.saveFolder)
        assertNull("no folder permission is restored", new.settings.current().studioExportFolder)
    }

    /**
     * A backup carries no font files, so a pick naming a catalogue family this phone has not downloaded cannot letter a
     * page: it is cleared to Auto and offered back - family and lettering - so the restore screen can ask about it.
     */
    @Test fun aCatalogueFontThisPhoneDoesNotHaveIsClearedAndOfferedBack() = runBlocking {
        val old = phone()
        old.settings.setFontFor(FontRole.DIALOGUE, "cat:amiri")
        val new = phone().also { it.fonts.known += "cat:amiri"; it.fonts.sizes["cat:amiri"] = 431_116 }
        val summary = new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(old, old.backup.create("1.2.3")))))
        assertEquals(1, summary.fontsMissing)
        assertEquals(
            "the entry carries the size the screen shows before the tap",
            listOf(RestoredFont("cat:amiri", FontSlot.DIALOGUE, downloadable = true, size = 431_116)),
            summary.pendingFonts,
        )
        assertNull(new.settings.current().fontDialogue)
        assertEquals("the list outlives the screen", summary.pendingFonts, new.settings.restoredFontsPending.first())
    }

    /** A bundled family is a file the app ships, so there is nothing to fetch and nothing to ask: the pick stands. */
    @Test fun aBundledFamilyNeedsNoFileAndKeepsItsPick() = runBlocking {
        val old = phone()
        old.settings.setReaderFont("cat:lalezar")
        old.settings.setFontFor(FontRole.DIALOGUE, "cat:tajawal")
        val new = phone().also { it.fonts.known += setOf("cat:lalezar", "cat:tajawal"); it.fonts.here += setOf("cat:lalezar", "cat:tajawal") }
        val summary = new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(old, old.backup.create("1.2.3")))))
        assertEquals(0, summary.fontsMissing)
        assertTrue(summary.pendingFonts.isEmpty())
        assertEquals("cat:lalezar", new.settings.current().readerFontId)
        assertEquals("cat:tajawal", new.settings.current().fontDialogue)
        assertTrue(new.settings.restoredFontsPending.first().isEmpty())
    }

    /**
     * A `user:` font is a file on the phone that made the backup, and a backup carries no files: the pick is cleared and
     * listed, with the one thing this phone cannot do about it said plainly.
     */
    @Test fun aFontHeAddedOnTheOtherPhoneIsClearedAndListedAsNotDownloadable() = runBlocking {
        val old = phone()
        old.settings.setReaderFont("user:missing")
        old.settings.setFontFor(FontRole.CAPTION, "user:missing")
        val new = phone()
        val summary = new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(old, old.backup.create("1.2.3")))))
        assertEquals("two picks, one font: each lettering is its own answer", 2, summary.fontsMissing)
        assertEquals(
            listOf(
                RestoredFont("user:missing", FontSlot.READER, downloadable = false),
                RestoredFont("user:missing", FontSlot.CAPTION, downloadable = false),
            ),
            summary.pendingFonts,
        )
        assertNull(new.settings.current().readerFontId)
        assertNull(new.settings.current().fontCaption)
    }

    /** An id no catalogue knows has nothing to offer, so it is cleared and left off the list rather than dangled. */
    @Test fun aCatalogueIdNoCatalogueKnowsIsClearedAndNotOffered() = runBlocking {
        val old = phone()
        old.settings.setFontFor(FontRole.SFX, "cat:dropped_from_a_later_version")
        val new = phone()
        val summary = new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(old, old.backup.create("1.2.3")))))
        assertEquals(0, summary.fontsMissing)
        assertTrue(summary.pendingFonts.isEmpty())
        assertNull(new.settings.current().fontSfx)
    }

    /** A second file replaces the first one's list: the picks it describes are the ones just written, not the old ones. */
    @Test fun aSecondRestoreReplacesTheListInsteadOfAddingToIt() = runBlocking {
        val first = phone().also { it.settings.setFontFor(FontRole.DIALOGUE, "cat:amiri") }
        val second = phone().also { it.settings.setFontFor(FontRole.SFX, "cat:handjet") }
        val new = phone().also { it.fonts.known += setOf("cat:amiri", "cat:handjet") }
        new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(first, first.backup.create("1.2.3")))))
        assertEquals(1, new.settings.restoredFontsPending.first().size)
        new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(second, second.backup.create("1.2.3")))))
        assertEquals(listOf(RestoredFont("cat:handjet", FontSlot.SFX, downloadable = true)), new.settings.restoredFontsPending.first())
    }

    /** A backup made here with every font on the phone restores with nothing to ask about. */
    @Test fun aRestoreWithEveryFontHereLeavesNothingPending() = runBlocking {
        val old = phone()
        old.settings.setReaderFont("cat:amiri")
        old.settings.setFontFor(FontRole.DIALOGUE, "cat:amiri")
        old.settings.setFontFor(FontRole.SFX, "cat:lalezar")
        old.settings.setFontFor(FontRole.CAPTION, "cat:noto_naskh_arabic")
        val all = setOf("cat:amiri", "cat:lalezar", "cat:noto_naskh_arabic")
        val new = phone().also { it.fonts.known += all; it.fonts.here += all }
        val summary = new.backup.restore(new.backup.read(ByteArrayInputStream(bytes(old, old.backup.create("1.2.3")))))
        assertEquals(0, summary.fontsMissing)
        assertTrue(summary.pendingFonts.isEmpty())
        assertTrue(new.settings.restoredFontsPending.first().isEmpty())
        assertEquals("cat:amiri", new.settings.current().fontDialogue)
        assertEquals("cat:amiri", new.settings.current().readerFontId)
    }
}
