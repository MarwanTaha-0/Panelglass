package com.smnexstudio.panelglass.core.data.di

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A settings file the platform cannot parse.
 *
 * Every screen reads its settings from this one store, so a file that threw on read threw for all of them: the app
 * opened on a crash it could not get out of, on every launch, until the user cleared its data. The store's own
 * corruption handler is what answers that - the unreadable file is replaced with an empty one and the app runs on the
 * defaults, which is what a phone with no settings file has.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsStoreCorruptionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun aDamagedSettingsFileOpensOnTheDefaultsAndStillTakesAWrites() = runBlocking<Unit> {
        val file = context.preferencesDataStoreFile("settings")
        file.parentFile?.mkdirs()
        // Not a preferences file: the bytes a kill in the middle of a write can leave behind.
        file.writeBytes(byteArrayOf(0x7f, 0x00, 0x01, 0x02, 0x03, 0x04))

        val store = DataModule.dataStore(context)

        assertTrue("a damaged file was read as settings", store.data.first().asMap().isEmpty())
        store.edit { it[stringPreferencesKey("defaultSourceLang")] = "KO" }
        assertEquals("KO", store.data.first()[stringPreferencesKey("defaultSourceLang")])
    }
}
