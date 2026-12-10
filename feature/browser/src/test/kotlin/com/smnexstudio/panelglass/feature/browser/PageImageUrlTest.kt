package com.smnexstudio.panelglass.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which identities name a page image that can be fetched, and which do not. */
class PageImageUrlTest {

    @Test fun anImageUrlIsFetchable() {
        assertEquals(
            "https://cdn.example/ch1/003.jpg",
            pageImageUrl("https://cdn.example/ch1/003.jpg"),
        )
    }

    @Test fun aCanvasIdentityIsNotFetchable() {
        // A site that draws into a canvas has no bytes to fetch, so the viewport path stays in charge there.
        assertNull(pageImageUrl("canvas#2"))
        assertNull(pageImageUrl("canvas#0"))
    }

    @Test fun aBlobOrDataUrlIsNotFetchable() {
        assertNull(pageImageUrl("blob:https://site.example/1234"))
        assertNull(pageImageUrl("data:image/png;base64,iVBORw0KGgo="))
    }

    @Test fun aPathWithNoSchemeIsNotFetchable() {
        assertNull(pageImageUrl("/ch1/003.jpg"))
        assertNull(pageImageUrl(""))
        assertNull(pageImageUrl("   "))
    }

    @Test fun surroundingSpaceIsIgnored() {
        assertEquals("https://cdn.example/a.png", pageImageUrl("  https://cdn.example/a.png  "))
    }
}
