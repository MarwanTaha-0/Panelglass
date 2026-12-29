package com.smnexstudio.panelglass.core.data.backup

import android.content.Context
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * The acceptance test for the widened backup: every setting the file carries, set to a value that is not its default,
 * exported, restored onto a phone that has none of it, and compared key by key.
 *
 * The comparison is on the stored values themselves, so a setting that comes back at its default fails, and so does one
 * that comes back as a different type (an int written back as a string reads differently here). Every failure names the
 * setting it is about. The two settings that live outside the DataStore - the UI language and the allowed hosts - go
 * through the same trip, as do the two folder names, which come back as names rather than as grants.
 *
 * The values are seeded where the app reads them rather than through each setter, so this covers the keys the file is
 * meant to carry rather than the setters a screen happens to have. Names the app would reject are still carried here:
 * the file stores what the app stores, and what a screen offers is the settings tests' business, not this one's.
 *
 * The four font picks are the exception, and they are the app's own bundled families: a restore clears a pick naming a
 * font this phone cannot draw (that has its own test in AppBackupTest), so a made-up id here would come back as Auto and
 * this test would be measuring the clearing rather than the round trip.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRoundTripTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<PanelglassDb>()

    private fun db(): PanelglassDb =
        Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build().also { opened += it }

    @After fun tearDown() = opened.forEach { it.close() }

    /** The fonts this phone can draw: the app's bundled families, which need no file of their own. */
    private class Bundled : FontPresence {
        private val ids = setOf("cat:tajawal", "cat:lalezar")
        override fun known(id: String) = id in ids
        override fun here(id: String) = id in ids
        override fun size(id: String) = 0L
    }

    /** Stands in for the two settings kept in their own files above the data layer. */
    private class Extras(var language: String, var hosts: Set<String>) : ExtraSettings {
        override fun read(): Map<String, String> = buildMap {
            put(ExtraSettings.APP_LANGUAGE, language)
            if (hosts.isNotEmpty()) put(ExtraSettings.ALLOWED_HOSTS, hosts.sorted().joinToString("\n"))
        }
        override suspend fun write(values: Map<String, String>) {
            values[ExtraSettings.APP_LANGUAGE]?.let { language = it }
            values[ExtraSettings.ALLOWED_HOSTS]?.let { raw -> hosts = raw.split('\n').filter { it.isNotBlank() }.toSet() }
        }
    }

    /** The store the app reads, with every setting the file carries set to something that is not its default. */
    private suspend fun seed(store: MemoryDataStore) {
        store.updateData {
            val p = mutablePreferencesOf()
            for ((key, value) in STRINGS) p[stringPreferencesKey(key)] = value
            for ((key, value) in INTS) p[intPreferencesKey(key)] = value
            for ((key, value) in BOOLS) p[booleanPreferencesKey(key)] = value
            p
        }
    }

    @Test fun everyBackedUpSettingComesBackOnAFreshInstall() = runBlocking {
        val before = MemoryDataStore()
        seed(before)
        val phoneA = AppBackup(db(), SettingsRepository(before), Extras("ar", setOf("one.example", "two.example")), fonts = Bundled())
        val settingsA = SettingsRepository(before).backupSettings()
        // The file carries every key this test seeded except the ones a file may not carry - everything that points the
        // app's traffic somewhere or widens what it may do - so a setting added to the export without a value here still
        // fails below.
        assertEquals(
            STRINGS.keys + INTS.keys + BOOLS.keys - NOT_CARRIED,
            settingsA.keys - setOf(ExtraSettings.APP_LANGUAGE, ExtraSettings.ALLOWED_HOSTS),
        )
        for (name in NOT_CARRIED) {
            assertTrue("$name travelled in a file", name !in settingsA)
        }

        val file = phoneA.create("0.8.2", mihonFolder = "Mihon", saveFolder = "Downloads")
        val bytes = ByteArrayOutputStream().also { phoneA.write(file, it) }.toByteArray()

        // A fresh install: an empty store, a new database, and neither of the two files the extras live in.
        val after = MemoryDataStore()
        val extras = Extras("en", emptySet())
        val phoneB = AppBackup(db(), SettingsRepository(after), extras, fonts = Bundled())
        val summary = phoneB.restore(phoneB.read(ByteArrayInputStream(bytes)))

        val settingsB = SettingsRepository(after).backupSettings()
        for ((key, value) in settingsA) {
            assertEquals("$key did not come back", value, settingsB[key])
        }
        assertEquals("the file brought settings this phone did not have", settingsA.keys, settingsB.keys)
        // The two that live outside the DataStore: the language travels, and the allow list - a permission this phone
        // granted, like the folders - is named in the file and left as this phone had it.
        assertEquals("ar", extras.language)
        assertEquals(setOf<String>(), extras.hosts)
        // And the folders, which come back as names to pick again rather than as grants.
        assertEquals("Mihon", summary.mihonFolder)
        assertEquals("Downloads", summary.saveFolder)
        assertTrue("no folder permission is restored", SettingsRepository(after).current().mihonTreeUri == null)
    }

    /**
     * The entry list is not in a file: a server and the shape and header typed for it are where this phone's pages go,
     * so the export leaves them out and a file that still names them is refused rather than written.
     */
    @Test fun theEntryListStaysThisPhones() = runBlocking {
        val before = MemoryDataStore()
        SettingsRepository(before).setCustomKeys(
            listOf(
                CustomAiEntry(
                    "c1", "https://api.example.com/v1", "some/model", 1,
                    contract = "PLAIN_INSTRUCTION", contractLocked = true,
                    auth = CustomAuth.X_API_KEY, authLocked = true,
                ),
            ),
        )
        val phoneA = AppBackup(db(), SettingsRepository(before), Extras("ar", emptySet()), fonts = Bundled())
        assertTrue("the entries travelled in a file", "customKeys" !in SettingsRepository(before).backupSettings())
        val bytes = ByteArrayOutputStream()
            .also { phoneA.write(phoneA.create("0.9.2", mihonFolder = null, saveFolder = null), it) }
            .toByteArray()

        val after = MemoryDataStore()
        val phoneB = AppBackup(db(), SettingsRepository(after), Extras("en", emptySet()), fonts = Bundled())
        val summary = phoneB.restore(phoneB.read(ByteArrayInputStream(bytes)))

        assertTrue("a file's entries were written", SettingsRepository(after).current().customKeys.isEmpty())
        assertTrue("the screen was not told: ${summary.settingsRefused}", "customKeys" in summary.settingsRefused)
    }

    private companion object {
        /**
         * What a file may not carry: the engine, its address and its key, the switch that moves between keys, and the
         * three answers about what the app may do with the phone's network.
         */
        val NOT_CARRIED = setOf(
            "readerEngineId", "batchEngineId", "customBaseUrl", "autoSwitchCustom",
            "translateOnOpen", "adBlockDefault", "prefetchWifiOnly", "downloadWifiOnly",
        )

        val STRINGS = mapOf(
            "defaultSourceLang" to "KO",
            "defaultTargetLang" to "FR",
            "readerEngineId" to "GEMINI",
            "batchEngineId" to "DEEPL",
            "readerFont" to "cat:tajawal",
            "fontDialogue" to "cat:tajawal",
            "fontCaption" to "cat:tajawal",
            "fontSfx" to "cat:lalezar",
            "sfxMode" to "WHOLE_WORD",
            "freeTextMode" to "FREE",
            "contextMode" to "WHOLE",
            "appTheme" to "paper_ink",
            "privateWindowTint" to "DARK",
            "pageTranslateTarget" to "JA",
            "studioExportFormat" to "CBZ",
            "studioExportQuality" to "HIGH",
            "studioExportContent" to "TRANSLATED",
            "studioSaveFormat" to "FOLDER",
            "qwenBackend" to "GGUF",
            "customBaseUrl" to "https://api.example.com/v1",
            "fontFavourites" to "font-a font-b",
        )
        val INTS = mapOf(
            "patchQuality" to 91,
            "pagePixelBudget" to 12_000_000,
            "localCpuThreads" to 6,
            "studioPageGap" to 5,
            "studioPageGapPages" to 4,
            "pageCacheMb" to 150,
            "readerPrefetch" to 7,
            "studioTrashDays" to 30,
            "studioTrashCapMb" to 900,
            "contextLines" to 7,
        )
        val BOOLS = mapOf(
            "adBlockDefault" to false,
            "hideAdBoxesDefault" to false,
            "themeChosen" to true,
            "prefetchWifiOnly" to false,
            "translateOnOpen" to true,
            "autoUpdateCheck" to false,
            "downloadWifiOnly" to true,
            "studioOnlyWhileCharging" to true,
            "studioAutoPause" to false,
        )
    }
}
