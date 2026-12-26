package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The route's addressing segment, learned from the provider's own list and from the endpoint template.
 *
 * Nothing here names a segment: what is learned is whatever every id in a list shares, and what is added back is
 * whatever the template puts in front of the id. A mixed list teaches nothing, and nothing is ever stripped twice.
 */
class RoutePrefixTest {

    private val prefixed = listOf("models/alpha", "models/beta-2")
    private val mixed = listOf("models/alpha", "vendor/beta")
    private val bare = listOf("alpha", "beta")

    @Test
    fun aListWhereEveryIdSharesASegmentTeachesIt() {
        assertEquals("models/", RoutePrefix.learned(prefixed))
        assertEquals("vendor/", RoutePrefix.learned(listOf("vendor/alpha", "vendor/beta")))
    }

    @Test
    fun aMixedListTeachesNothing() {
        assertNull(RoutePrefix.learned(mixed), "a list that disagrees about its shape is evidence about no shape")
        assertNull(RoutePrefix.learned(bare), "a list with no segment teaches no segment")
        assertNull(RoutePrefix.learned(emptyList()), "an empty list teaches nothing")
    }

    @Test
    fun anIdThatIsOnlyTheSegmentIsNotAddressedByIt() {
        // Stripping it would leave an empty id, which is not a model.
        assertNull(RoutePrefix.learned(listOf("models/", "models/x")), "a segment that leaves an id empty is not a prefix")
        assertEquals("models/", RoutePrefix.base("models/", "models/"), "an id that is only the segment is left alone")
    }

    @Test
    fun theStoredFormIsTheIdWithoutThatOneSegment() {
        assertEquals("alpha", RoutePrefix.base("models/alpha", "models/"))
        assertEquals("alpha", RoutePrefix.base("alpha", "models/"), "an id that does not carry it is untouched")
        assertEquals("models/alpha", RoutePrefix.base("models/alpha", null), "with no shape known nothing is stripped")
        // Once only: the interior of an id is never edited, so a second one stays.
        assertEquals("models/alpha", RoutePrefix.base("models/models/alpha", "models/"))
    }

    @Test
    fun whatIsShownIsTheStoredForm() {
        assertEquals("alpha", RoutePrefix.shown("models/alpha", "models/"))
        assertEquals("models/alpha", RoutePrefix.shown("models/alpha", null), "with no shape known he reads what he typed")
    }

    /**
     * The guarantee he asked for: what is sent equals what the provider listed, except where the route's own template
     * re-adds the segment - and then the two are identical again.
     */
    @Test
    fun whatIsSentIsWhatTheProviderListed() {
        // A single-item list, and a list of one publisher's ids: both look prefixed, and neither proves anything.
        val one = listOf("nvidia/some-model")
        val publisher = listOf("google/gemini-3.6-flash", "google/gemini-3.5-flash")
        for (ids in listOf(one, publisher, prefixed, mixed, bare)) {
            for (id in ids) {
                // Message last: three strings in a row are ambiguous between JUnit's two overloads.
                assertEquals(
                    id, RoutePrefix.wireBase(id, RoutePrefix.learned(ids), routeTemplate = null),
                    "the wire was changed for a route with no template of its own: $id",
                )
            }
        }
        // The one route whose template carries a segment: stripping it and letting the template put it back is exact.
        val template = "models/{model}:generateContent"
        val learned = RoutePrefix.learned(prefixed)
        assertEquals("models/", learned)
        for (id in prefixed) {
            val stored = RoutePrefix.wireBase(id, learned, template)
            assertEquals(id, RoutePrefix.addressed(stored, template), "the round trip changed the id: $id")
        }
    }

    @Test
    fun aSegmentTheTemplateDoesNotCarryIsNotStripped() {
        // A publisher's ids learned on a route whose template carries something else: nothing is removed.
        assertEquals("google/gemini-x", RoutePrefix.wireBase("google/gemini-x", "google/", "models/{model}:generateContent"))
    }

    @Test
    fun theSegmentComesFromTheEndpointTemplateAndIsNeverDoubled() {
        val template = "models/{model}:generateContent"
        assertEquals("models/", RoutePrefix.fromTemplate(template))
        assertEquals("models/alpha", RoutePrefix.addressed("alpha", template))
        assertEquals("models/alpha", RoutePrefix.addressed("models/alpha", template), "a segment already there is not doubled")
        assertNull(RoutePrefix.fromTemplate("{model}:generateContent"), "a template with no segment adds none")
        assertEquals("alpha", RoutePrefix.addressed("alpha", "{model}:generateContent"))
    }
}
