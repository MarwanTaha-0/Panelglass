package com.smnexstudio.panelglass.core.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** In-memory store, so the repository runs under plain JUnit. */
private class MemoryStore : DataStore<Preferences> {
    private val state = MutableStateFlow<Preferences>(emptyPreferences())
    override val data: Flow<Preferences> get() = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        state.updateAndGet { transform(it) }
}

/**
 * The header a server taught the app is kept per entry, and forgotten when that entry becomes a different one.
 *
 * A learned header belongs to an address and to a key: a server that took `x-api-key` says nothing about the server he
 * pastes in next, and a new key can be a different gateway. Both resets put the entry back at Bearer, which is what the
 * next test call asks with.
 */
class CustomAuthResetTest {
    private val route = "https://one.example/v1"
    private val other = "https://two.example/v1"

    private fun repo(entries: List<CustomAiEntry>) = SettingsRepository(MemoryStore()).also { r ->
        runBlocking { r.setCustomKeys(entries) }
    }

    private fun entry(base: String = route, auth: CustomAuth = CustomAuth.BEARER) =
        CustomAiEntry("c1", base, "my-model", 1, auth = auth)

    private fun SettingsRepository.auth() = runBlocking { current().customKeys.single().auth }

    @Test
    fun aLearnedHeaderIsStored() {
        val repo = repo(listOf(entry()))
        runBlocking { repo.setCustomAuth("c1", CustomAuth.X_API_KEY) }
        assertEquals(CustomAuth.X_API_KEY, repo.auth())
    }

    /** The same entry saved again with the same address keeps what its server taught. */
    @Test
    fun theSameAddressKeepsItsHeader() {
        val repo = repo(listOf(entry(auth = CustomAuth.X_API_KEY)))
        runBlocking { repo.setCustomKeys(listOf(entry(auth = CustomAuth.X_API_KEY).copy(model = "another-model"))) }
        assertEquals(CustomAuth.X_API_KEY, repo.auth())
    }

    /** A different address is a different server: the header it taught goes, and Bearer is asked first again. */
    @Test
    fun aChangedAddressForgetsTheHeader() {
        val repo = repo(listOf(entry(auth = CustomAuth.X_API_KEY)))
        runBlocking { repo.setCustomKeys(listOf(entry(base = other, auth = CustomAuth.X_API_KEY))) }
        assertEquals(CustomAuth.BEARER, repo.auth())
    }

    /** A new key is a new account or a new gateway: the entry goes back to Bearer, which is what the sheet does. */
    @Test
    fun aNewKeyForgetsTheHeader() {
        val repo = repo(listOf(entry(auth = CustomAuth.X_API_KEY)))
        runBlocking { repo.setCustomAuth("c1", CustomAuth.BEARER) }
        assertEquals(CustomAuth.BEARER, repo.auth())
    }
}
