package com.smnexstudio.panelglass.core.data.prefs

import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.secure.BlobCrypto
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The start that turns an older version's single Custom AI into his first entry.
 *
 * The fixture is a real old state: the address, the model and the key are written the way that version wrote them -
 * through the same repository and key store, under the same keys - so what is migrated is what an updating phone holds,
 * not a hand-built shape that happens to match. The start runs the two steps in order ([SettingsRepository.
 * migrateCustomKeysOnce], then [SecureKeyStore.adoptLegacyCustomKey]) and every one of them is run twice here, because a
 * phone that dies halfway through a start must not lose his key on the way back.
 */
class CustomKeysMigrationTest {
    private val store = MemoryDataStore()
    private val settings = SettingsRepository(store)
    private val keys = SecureKeyStore(store, PlainCrypto)

    /** Reversible "encryption": the real store needs AndroidKeyStore, which the JVM lacks. */
    private object PlainCrypto : BlobCrypto {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(blob: String) = blob.reversed()
    }

    /** An install from before the list: one address, one model, one key. */
    private suspend fun oldInstall() {
        settings.setCustomBaseUrl("https://api.deepseek.com/v1")
        settings.setModel(EngineId.CUSTOM, "deepseek-chat")
        keys.set(EngineId.CUSTOM, "sk-old-key")
    }

    private suspend fun start() {
        settings.migrateCustomKeysOnce()
        keys.adoptLegacyCustomKey(CustomAiEntry.FIRST_ID)
    }

    @Test
    fun hisExistingServerBecomesTheFirstEntryAndKeepsItsKey() = runBlocking {
        oldInstall()
        assertTrue(settings.needsCustomKeyMigration())

        start()

        val s = settings.current()
        assertEquals(listOf(CustomAiEntry("c1", "https://api.deepseek.com/v1", "deepseek-chat", 1)), s.customKeys)
        assertEquals("c1", s.customSelectedId)
        assertEquals("c1", s.customKeyInUse()?.id)
        // The key moved to the entry's own blob, and the old name no longer holds it.
        assertEquals("sk-old-key", keys.getCustom("c1"))
        assertNull(keys.get(EngineId.CUSTOM))
        // The address and model stay where the older version kept them, so nothing that reads them sees a change.
        assertEquals("https://api.deepseek.com/v1", s.customBaseUrl)
        assertEquals("deepseek-chat", s.modelFor(EngineId.CUSTOM))
        assertFalse(settings.needsCustomKeyMigration())
    }

    @Test
    fun runningTheStartAgainChangesNothing() = runBlocking {
        oldInstall()
        start()
        val first = settings.current()

        start()
        start()

        assertEquals(first.customKeys, settings.current().customKeys)
        assertEquals("c1", settings.current().customSelectedId)
        assertEquals("sk-old-key", keys.getCustom("c1"))
    }

    @Test
    fun anInstallThatNeverSetAServerGetsNoEntry() = runBlocking {
        // A key with no address is not a server to call, so there is nothing to become an entry.
        keys.set(EngineId.CUSTOM, "sk-old-key")
        start()
        assertTrue(settings.current().customKeys.isEmpty())
        assertNull(settings.current().customSelectedId)
        assertFalse(settings.needsCustomKeyMigration())
    }

    @Test
    fun aListThatIsAlreadyThereIsLeftAlone() = runBlocking {
        val mine = listOf(
            CustomAiEntry("c1", "https://one.example/v1", "m-one"),
            CustomAiEntry("c2", "https://two.example/v1", "m-two"),
        )
        settings.setCustomKeys(mine)
        settings.setCustomSelectedKey("c2")
        oldInstall()

        start()

        // His list and his choice are untouched...
        assertEquals(CustomAiEntry.numbered(mine), settings.current().customKeys)
        assertEquals("c2", settings.current().customSelectedId)
        // ...and the one key the older version kept moves onto the first entry, which had none. The move only fills an
        // entry that has no key, so it can never overwrite one of his.
        assertEquals("sk-old-key", keys.getCustom("c1"))
        assertNull(keys.get(EngineId.CUSTOM))
    }

    @Test
    fun theAddressAndModelOfAnOlderVersionFollowTheEntryInUse() = runBlocking {
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c2")
        assertEquals("https://two.example/v1", settings.current().customBaseUrl)
        assertEquals("m-two", settings.current().modelFor(EngineId.CUSTOM))

        // Deleting the one in use leaves the head, and the single address describes that one rather than the deleted one.
        settings.setCustomKeys(listOf(CustomAiEntry("c1", "https://one.example/v1", "m-one")))
        assertNull(settings.current().customSelectedId)
        assertEquals("https://one.example/v1", settings.current().customBaseUrl)
        assertEquals("m-one", settings.current().modelFor(EngineId.CUSTOM))
    }

    @Test
    fun turningAutoSwitchOnPutsThePointerBackAtTheHead() = runBlocking {
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one"),
                CustomAiEntry("c2", "https://two.example/v1", "m-two"),
            ),
        )
        settings.setCustomSelectedKey("c2")
        assertEquals("c2", settings.current().customKeyInUse()?.id)

        settings.setAutoSwitchCustomKeys(true)

        assertNull(settings.current().customSelectedId)
        assertEquals("c1", settings.current().customKeyInUse()?.id)
        assertTrue(settings.current().autoSwitchCustomKeys)
    }

    /** The second selection an older version kept, written the way that version wrote it. */
    private suspend fun legacyBatchPick(id: String) {
        store.edit { it[stringPreferencesKey("batchCustomSelectedId")] = id }
    }

    private suspend fun twoEntries() {
        settings.setCustomKeys(
            listOf(
                CustomAiEntry("c1", "https://one.example/v1", "m-one", 1),
                CustomAiEntry("c2", "https://two.example/v1", "m-two", 2),
            ),
        )
    }

    /**
     * An install that picked a key for batches keeps that key as the one selection.
     *
     * Two selections used to exist - one the reader translated with and one a Studio batch did - and the engines list
     * could only mark one of them, so a key he picked for batches left the reader on another one. Marwan's call: one
     * key. The batch's pick wins because it is the one the work was done with.
     */
    @Test
    fun theBatchesPickBecomesTheOneSelection() = runBlocking {
        oldInstall()
        start()
        twoEntries()
        settings.setCustomSelectedKey("c1")
        legacyBatchPick("c2")

        settings.migrateCustomSelectionOnce()

        assertEquals("c2", settings.current().customSelectedId, "the batch's pick did not become the selection")
        assertEquals(
            "m-two",
            settings.current().modelFor(EngineId.CUSTOM),
            "the single address an older version reads did not follow the selection",
        )
        assertNull(
            store.data.first()[stringPreferencesKey("batchCustomSelectedId")],
            "the second selection is still stored",
        )
    }

    /** A phone that never picked a key for batches keeps the key it read with. */
    @Test
    fun anInstallWithNoBatchPickKeepsTheKeyItReadsWith() = runBlocking {
        oldInstall()
        start()
        twoEntries()
        settings.setCustomSelectedKey("c2")

        settings.migrateCustomSelectionOnce()

        assertEquals("c2", settings.current().customSelectedId)
    }

    /** A batch pick whose entry has gone is not written: the head of his order answers, as a missing pick always did. */
    @Test
    fun aBatchPickWhoseEntryHasGoneIsNotWritten() = runBlocking {
        oldInstall()
        start()
        twoEntries()
        settings.setCustomSelectedKey("c1")
        legacyBatchPick("c9")

        settings.migrateCustomSelectionOnce()

        assertEquals("c1", settings.current().customSelectedId, "a deleted entry's id became the selection")
        assertEquals("c1", settings.current().customKeyInUse()?.id)
    }

    /** The merge is once per install: a later start never moves his selection again. */
    @Test
    fun theMergeRunsOnce() = runBlocking {
        oldInstall()
        start()
        twoEntries()
        settings.setCustomSelectedKey("c1")
        legacyBatchPick("c2")
        settings.migrateCustomSelectionOnce()
        assertEquals("c2", settings.current().customSelectedId)

        legacyBatchPick("c1")
        settings.migrateCustomSelectionOnce()

        assertEquals("c2", settings.current().customSelectedId, "the merge ran twice and moved his selection")
    }

}
