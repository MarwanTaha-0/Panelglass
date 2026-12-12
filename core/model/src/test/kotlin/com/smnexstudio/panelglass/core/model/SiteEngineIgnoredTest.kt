package com.smnexstudio.panelglass.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A site's own engine is kept and deliberately not applied - the owner's call of 2026-12-11, no site chooses its
 * engine - and this test is here so a later reader does not wire it back up as a tidy-up.
 *
 * The field is not dead code: it is stored, it travels in a backup, and [Site.engineId] says where the decision was
 * made. What it must not do is decide which engine a page translates with; the languages a site carries still do.
 */
class SiteEngineIgnoredTest {
    private val site = Site(
        name = "Reader",
        url = "https://reader.example/",
        sourceLang = Lang.KO,
        targetLang = Lang.FR,
        engineId = EngineId.GEMINI,
    )

    @Test fun aSitesOwnEngineIsNotThePagesEngine() {
        val settings = Settings(readerEngineId = EngineId.QWEN15_LOCAL)
        assertEquals(EngineId.QWEN15_LOCAL, settings.resolve(site).engineId)
        assertEquals(EngineId.QWEN15_LOCAL, settings.resolve(null).engineId)
    }

    /** The batch choice is the Studio's; a page he is reading is never translated with it. */
    @Test fun theBatchChoiceIsNotThePagesEngine() {
        val settings = Settings(readerEngineId = EngineId.GOOGLE, batchEngineId = EngineId.GEMINI)
        assertEquals(EngineId.GOOGLE, settings.resolve(site).engineId)
        assertEquals(EngineId.GOOGLE, settings.resolve(null).engineId)
    }

    @Test fun aSitesOwnLanguagesStillAre() {
        val cfg = Settings(defaultSourceLang = Lang.JA, defaultTargetLang = Lang.EN).resolve(site)
        assertEquals(Lang.KO, cfg.src)
        assertEquals(Lang.FR, cfg.tgt)
    }
}
