package com.smnexstudio.panelglass.core.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.smnexstudio.panelglass.core.model.CustomAiEntry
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
 * The shape a route teaches is kept per route, and the ids already saved for that route are brought into base form once.
 *
 * A route that has taught nothing keeps its ids exactly as they were typed, and an entry saved for another address is
 * never touched by one route's shape.
 */
class CustomRoutePrefixTest {

    private val route = "https://one.example/v1"
    private val other = "https://two.example/v1"

    private fun repo(entries: List<CustomAiEntry>) = SettingsRepository(MemoryStore()).also { r ->
        runBlocking { r.setCustomKeys(entries) }
    }

    private fun entry(id: String, model: String, base: String = route) = CustomAiEntry(id, base, model, 1)

    /** The only route whose template puts the segment back: there, and only there, saved ids become base form. */
    private val template = "models/{model}:generateContent"

    @Test
    fun aSegmentTheRoutesOwnTemplateCarriesRewritesItsSavedIdsToBaseForm() = runBlocking {
        val r = repo(listOf(entry("a", "models/alpha"), entry("b", "models/beta")))
        r.setCustomRoutePrefix(route, "models/", routeTemplate = template)

        val s = r.current()
        assertEquals(mapOf(route to "models/"), s.customRoutePrefixes)
        assertEquals(
            "the ids saved for this route were not brought into base form",
            listOf("alpha", "beta"), s.customKeys.map { it.model },
        )
    }

    /**
     * A compatible route has no template of its own, so nothing is rewritten: stripping there would change which model
     * is called. The learned segment is still kept, for the list's display only.
     */
    @Test
    fun aRouteWithNoTemplateKeepsEveryIdExactlyAsItWas() = runBlocking {
        val r = repo(listOf(entry("a", "models/alpha"), entry("b", "vendor/beta", other)))
        r.setCustomRoutePrefix(route, "models/")

        val s = r.current()
        assertEquals(listOf("models/alpha", "vendor/beta"), s.customKeys.map { it.model })
        assertEquals("the segment is kept for the display", mapOf(route to "models/"), s.customRoutePrefixes)
        assertEquals("only the route that taught a shape has one", setOf(route), s.customRoutePrefixes.keys)
    }

    @Test
    fun aRouteThatTaughtNothingKeepsItsIdsAsTheyWere() = runBlocking {
        val r = repo(listOf(entry("a", "models/alpha")))
        // No shape learned: nothing is rewritten, and nothing is stored.
        assertEquals(emptyMap<String, String>(), r.current().customRoutePrefixes)
        assertEquals(listOf("models/alpha"), r.current().customKeys.map { it.model })
    }

    @Test
    fun learningTheSameShapeAgainChangesNothing() = runBlocking {
        val r = repo(listOf(entry("a", "models/alpha")))
        r.setCustomRoutePrefix(route, "models/", routeTemplate = template)
        val once = r.current()
        r.setCustomRoutePrefix(route, "models/", routeTemplate = template)
        val twice = r.current()
        assertEquals(once.customKeys, twice.customKeys)
        assertEquals(once.customRoutePrefixes, twice.customRoutePrefixes)
    }
}
