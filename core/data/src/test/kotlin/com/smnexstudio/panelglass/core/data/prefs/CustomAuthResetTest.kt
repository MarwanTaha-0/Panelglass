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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory store, so the repository runs under plain JUnit. */
private class AuthMemoryStore : DataStore<Preferences> {
    private val state = MutableStateFlow<Preferences>(emptyPreferences())
    override val data: Flow<Preferences> get() = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        state.updateAndGet { transform(it) }
}

/**
 * The header a server takes the key in is kept per entry, and forgotten when that entry becomes a different one.
 *
 * A learned header belongs to an address and to a key: a server that took `x-api-key` says nothing about the server he
 * pastes in next, and a new key can be a different gateway. Both resets put the entry back at Bearer, which is what the
 * next test call asks with. A header he picked himself is kept the same way, and forgotten the same way: it is his
 * answer about one server, not about the next one.
 */
class CustomAuthResetTest {
    private val route = "https://one.example/v1"
    private val other = "https://two.example/v1"

    private fun repo(entries: List<CustomAiEntry>) = SettingsRepository(AuthMemoryStore()).also { r ->
        runBlocking { r.setCustomKeys(entries) }
    }

    private fun entry(base: String = route, auth: CustomAuth = CustomAuth.BEARER, manual: Boolean = false) =
        CustomAiEntry("c1", base, "my-model", 1, auth = auth, authManual = manual)

    private fun SettingsRepository.entryNow() = runBlocking { current().customKeys.single() }

    @Test
    fun aLearnedHeaderIsStored() {
        val repo = repo(listOf(entry()))
        runBlocking { repo.setCustomAuth("c1", CustomAuth.X_API_KEY, manual = false) }
        assertEquals(CustomAuth.X_API_KEY, repo.entryNow().auth)
        assertFalse("a learned header was recorded as his own pick", repo.entryNow().authManual)
    }

    /** Azure OpenAI's `api-key` is a third shape, learned and stored like the other two. */
    @Test
    fun theAzureHeaderIsStoredToo() {
        val repo = repo(listOf(entry()))
        runBlocking { repo.setCustomAuth("c1", CustomAuth.API_KEY, manual = false) }
        assertEquals(CustomAuth.API_KEY, repo.entryNow().auth)
    }

    /** A header he picked in the sheet is marked as his, so the test call uses it instead of asking the server. */
    @Test
    fun aPickedHeaderIsRecordedAsHis() {
        val repo = repo(listOf(entry()))
        runBlocking { repo.setCustomAuth("c1", CustomAuth.API_KEY) }
        assertEquals(CustomAuth.API_KEY, repo.entryNow().auth)
        assertTrue("his pick was not recorded as one", repo.entryNow().authManual)
    }

    /** The same entry saved again with the same address keeps what its server taught, and what he picked. */
    @Test
    fun theSameAddressKeepsItsHeader() {
        val repo = repo(listOf(entry(auth = CustomAuth.X_API_KEY)))
        runBlocking { repo.setCustomKeys(listOf(entry(auth = CustomAuth.X_API_KEY).copy(model = "another-model"))) }
        assertEquals(CustomAuth.X_API_KEY, repo.entryNow().auth)

        val picked = repo(listOf(entry(auth = CustomAuth.API_KEY, manual = true)))
        runBlocking { picked.setCustomKeys(listOf(entry(auth = CustomAuth.API_KEY, manual = true).copy(model = "m2"))) }
        assertEquals(CustomAuth.API_KEY, picked.entryNow().auth)
        assertTrue("his pick was dropped by a save that changed only the model", picked.entryNow().authManual)
    }

    /** A different address is a different server: the header it taught goes, and Bearer is asked first again. */
    @Test
    fun aChangedAddressForgetsTheHeader() {
        val repo = repo(listOf(entry(auth = CustomAuth.X_API_KEY)))
        runBlocking { repo.setCustomKeys(listOf(entry(base = other, auth = CustomAuth.X_API_KEY))) }
        assertEquals(CustomAuth.BEARER, repo.entryNow().auth)
    }

    /** A new address takes his own pick with it too: the pick was about the server it was made on. */
    @Test
    fun aChangedAddressForgetsAPickedHeader() {
        val repo = repo(listOf(entry(auth = CustomAuth.API_KEY, manual = true)))
        runBlocking { repo.setCustomKeys(listOf(entry(base = other, auth = CustomAuth.API_KEY, manual = true))) }
        assertEquals(CustomAuth.BEARER, repo.entryNow().auth)
        assertFalse("his pick survived a new address", repo.entryNow().authManual)
    }

    /** A new key is a new account or a new gateway: the entry goes back to Bearer, which is what the sheet does. */
    @Test
    fun aNewKeyForgetsTheHeader() {
        val repo = repo(listOf(entry(auth = CustomAuth.X_API_KEY)))
        runBlocking { repo.setCustomAuth("c1", CustomAuth.BEARER, manual = false) }
        assertEquals(CustomAuth.BEARER, repo.entryNow().auth)
    }

    /** And a new key forgets his pick as well, so the next test call learns the header again from Bearer. */
    @Test
    fun aNewKeyForgetsAPickedHeader() {
        val repo = repo(listOf(entry(auth = CustomAuth.API_KEY, manual = true)))
        runBlocking { repo.setCustomAuth("c1", CustomAuth.BEARER, manual = false) }
        assertEquals(CustomAuth.BEARER, repo.entryNow().auth)
        assertFalse("his pick survived a new key", repo.entryNow().authManual)
    }

    /** Writing the same value twice is not a change, and the entry is left as it is. */
    @Test
    fun recordingTheSameHeaderTwiceChangesNothing() {
        val repo = repo(listOf(entry(auth = CustomAuth.API_KEY, manual = true)))
        runBlocking { repo.setCustomAuth("c1", CustomAuth.API_KEY, manual = true) }
        assertEquals(CustomAuth.API_KEY, repo.entryNow().auth)
        assertTrue(repo.entryNow().authManual)
    }
}
