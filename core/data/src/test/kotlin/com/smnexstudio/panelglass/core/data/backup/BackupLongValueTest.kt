package com.smnexstudio.panelglass.core.data.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A backup's long values, which are lists written as one JSON string.
 *
 * The restore used to cut every string setting at 512 characters. The list of servers he added is one JSON string, so a
 * list of more than a few servers came back as a broken fragment, read with `runCatching` into an empty list: he restored
 * a backup and his servers were silently gone. A value that cannot be written now is refused and named, never cut.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupLongValueTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun settings() = SettingsRepository(MemoryDataStore())

    /** A list of [n] servers as the app stores it: one JSON string, well over 512 characters for a handful. */
    private fun servers(n: Int): String = (1..n).joinToString(",", "[", "]") { i ->
        """{"id":"c$i","baseUrl":"https://server$i.example.invalid/v1","model":"some-long-model-name-$i","allowThinking":true}"""
    }

    @Test fun aListOfServersComesBackWhole() = runBlocking {
        val list = servers(6)
        assertTrue("the fixture is longer than the old cut", list.length > SettingsRepository.MAX_SETTING_CHARS)
        val to = settings()
        val refused = to.restoreSettings(mapOf("customKeys" to list))
        assertEquals("nothing was refused", emptyList<String>(), refused)
        assertEquals("every server came back", 6, to.current().customKeys.size)
    }

    @Test fun aValueTooLongForItsSettingIsRefusedAndNamedRatherThanCut() = runBlocking {
        val to = settings()
        val huge = "x".repeat(SettingsRepository.MAX_LONG_SETTING_CHARS + 1)
        val refused = to.restoreSettings(mapOf("customKeys" to huge, "defaultSourceLang" to "EN"))
        assertEquals("the refused setting is named", listOf("customKeys"), refused)
        assertEquals("and the ordinary setting beside it was written", "EN", to.current().defaultSourceLang.name)
        assertEquals("nothing half-written", 0, to.current().customKeys.size)
    }

    @Test fun anOrdinarySettingIsStillCappedAndRefusedRatherThanCut() = runBlocking {
        val to = settings()
        val long = "e".repeat(SettingsRepository.MAX_SETTING_CHARS + 1)
        val refused = to.restoreSettings(mapOf("defaultSourceLang" to long))
        assertEquals(listOf("defaultSourceLang"), refused)
    }
}
