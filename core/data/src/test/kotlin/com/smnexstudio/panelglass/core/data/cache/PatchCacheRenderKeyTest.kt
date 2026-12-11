package com.smnexstudio.panelglass.core.data.cache

import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** The cache key carries how the page was drawn, so a changed setting cannot be served the old picture. */
class PatchCacheRenderKeyTest {
    @TempDir lateinit var dir: File

    @Test fun theRenderFlagsArePartOfTheKey() {
        val cache = PatchCache(dir)
        val kept = cache.key("h", Lang.JA, Lang.AR, EngineId.GEMINI, 15, "cat:amiri", "abc", "SKIP/OVERLAY/100")
        val replaced = cache.key("h", Lang.JA, Lang.AR, EngineId.GEMINI, 15, "cat:amiri", "abc", "REPLACE/OVERLAY/100")
        assertNotEquals(kept, replaced)
        // The same everything, including the render flags, is the same entry.
        assertEquals(kept, cache.key("h", Lang.JA, Lang.AR, EngineId.GEMINI, 15, "cat:amiri", "abc", "SKIP/OVERLAY/100"))
        // A key written before the render part existed still has a stable shape of its own.
        assertNotEquals(cache.key("h", Lang.JA, Lang.AR, EngineId.GEMINI, 15), kept)
    }

    /** The model a page was translated by is part of the key: another model is another translation. */
    @Test fun theModelIsPartOfTheKey() {
        val cache = PatchCache(dir)
        val flash = cache.key("h", Lang.JA, Lang.AR, EngineId.GEMINI, 15, "cat:amiri", "abc", "SKIP/OVERLAY/100", "gemini-flash-latest|BATCHED")
        val pro = cache.key("h", Lang.JA, Lang.AR, EngineId.GEMINI, 15, "cat:amiri", "abc", "SKIP/OVERLAY/100", "gemini-2.5-pro|BATCHED")
        assertNotEquals(flash, pro)
        // An engine with no model of its own keeps the key it always had.
        assertEquals(cache.key("h", Lang.JA, Lang.AR, EngineId.GOOGLE, 15), cache.key("h", Lang.JA, Lang.AR, EngineId.GOOGLE, 15, model = ""))
    }
}
