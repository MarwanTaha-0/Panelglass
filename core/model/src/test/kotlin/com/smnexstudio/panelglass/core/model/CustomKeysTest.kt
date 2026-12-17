package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * His own Custom AI keys as a model: which failures may hand over to the next key, the names by position, and the
 * delete's rule for who takes over.
 *
 * The classification is checked one failure per row, including a failure nobody classified: the point of the list is
 * that a status code added later switches nothing, so a row for an unrecognised failure is what keeps that true.
 */
class CustomKeysTest {
    private val three = listOf(
        CustomAiEntry("c1", "https://one.example/v1", "m-one"),
        CustomAiEntry("c2", "https://two.example/v1", "m-two"),
        CustomAiEntry("c3", "https://three.example/v1", "m-three"),
    )

    @Test
    fun onlyAKeyTheProviderRefusesOrOneWhoseQuotaIsSpentMayHandOver() {
        val rows = listOf(
            // About the key: the next one may be tried.
            EngineFailure.MissingKey(EngineId.CUSTOM) to true,
            EngineFailure.QuotaExceeded(EngineId.CUSTOM) to true,
            // Everything else would fail the same way on every key.
            EngineFailure.RateLimited(EngineId.CUSTOM) to false,
            EngineFailure.Overloaded(EngineId.CUSTOM, reason = "HTTP 503") to false,
            EngineFailure.Malformed(EngineId.CUSTOM) to false,
            EngineFailure.Network(EngineId.CUSTOM, NetworkKind.TIMEOUT) to false,
            EngineFailure.Network(EngineId.CUSTOM, NetworkKind.UNREACHABLE) to false,
            EngineFailure.ModelMissing(EngineId.CUSTOM) to false,
            EngineFailure.PackMissing(EngineId.CUSTOM, listOf("ja")) to false,
            EngineFailure.Unavailable(EngineId.CUSTOM, "HTTP 404") to false,
            // A failure nothing decided about - a status code nobody classified, a shape added later - switches nothing.
            EngineFailure.Unavailable(EngineId.CUSTOM, "HTTP 418") to false,
            EngineFailure.Unavailable(EngineId.CUSTOM, "Something new") to false,
            EngineFailure.CustomKeysExhausted(EngineId.CUSTOM) to false,
        )
        for ((failure, maySwitch) in rows) {
            assertEquals(maySwitch, failure.maySwitchKey, "$failure")
        }
    }

    @Test
    fun theNameAPersonSeesFollowsThePosition() {
        assertEquals("Custom AI 1", CustomAiEntry.label(0))
        assertEquals("Custom AI 30", CustomAiEntry.label(29))
        // Deleting the first renames the ones after it: the number is the position, never the id.
        val afterDelete = three.drop(1)
        assertEquals(listOf("Custom AI 1", "Custom AI 2"), afterDelete.indices.map { CustomAiEntry.label(it) })
    }

    @Test
    fun aNewEntryTakesTheLowestFreeId() {
        assertEquals("c1", CustomAiEntry.nextId(emptyList()))
        assertEquals("c4", CustomAiEntry.nextId(three))
        // A gap left by a delete is filled, while the ids of the entries that stayed do not move.
        assertEquals("c2", CustomAiEntry.nextId(listOf(three[0], three[2])))
        assertEquals(30, CustomAiEntry.MAX)
    }

    @Test
    fun theEntryInUseIsTheSelectedOneOrTheHeadOfTheOrder() {
        val s = Settings(customKeys = three)
        assertEquals("c1", s.customKeyInUse()?.id)
        assertEquals("c3", s.copy(customSelectedId = "c3").customKeyInUse()?.id)
        // A selection that no longer names an entry (a restore, a delete) reads as the head rather than as nothing.
        assertEquals("c1", s.copy(customSelectedId = "c9").customKeyInUse()?.id)
        assertNull(Settings().customKeyInUse())
    }

    @Test
    fun deletingTheEntryInUseHandsOverToTheNextOneInHisOrder() {
        val s = Settings(customKeys = three)
        // The middle one: the next one after it takes over.
        assertEquals("c3", s.customSuccessor("c2")?.id)
        // The last one: there is no next, so the one before it takes over.
        assertEquals("c2", s.customSuccessor("c3")?.id)
        // The head: the second one takes over.
        assertEquals("c2", s.customSuccessor("c1")?.id)
        // An entry that is not in the list at all.
        assertNull(s.customSuccessor("c9"))
        // The only one: nothing is left, which is what the confirmation says before it is confirmed.
        assertNull(Settings(customKeys = listOf(three[0])).customSuccessor("c1"))
    }

    @Test
    fun aKeyBeforeThePointerIsDeletedWithoutMovingIt() {
        // The rule the delete follows: the pointer names an entry, so removing a different one cannot move it.
        val s = Settings(customKeys = three, customSelectedId = "c3")
        val rest = s.customKeys.filterNot { it.id == "c1" }
        assertEquals("c3", s.copy(customKeys = rest).customKeyInUse()?.id)
        // And the names renumber around it: what was the third is now the second.
        assertEquals("Custom AI 2", CustomAiEntry.label(rest.indexOfFirst { it.id == "c3" }))
    }
}
