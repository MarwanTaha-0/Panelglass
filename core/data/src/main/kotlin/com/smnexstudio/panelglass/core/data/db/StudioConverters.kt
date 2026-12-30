package com.smnexstudio.panelglass.core.data.db

import androidx.room.TypeConverter
import com.smnexstudio.panelglass.core.model.AutoGlossary
import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.SfxEdit
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.model.TextRegion
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * JSON columns of the Studio tables. Styles and regions are JSON so fields can be added without a schema change.
 *
 * Every one of them is read inside a [runCatching] and falls back to the empty value. A column damaged by a kill in the
 * middle of a write used to make the query that loads the page throw - every time, so the page could not be opened at
 * all, not even to delete the bubble that was broken.
 */
class StudioConverters {
    @TypeConverter fun stagesToText(v: Set<StudioStage>): String = v.sortedBy { it.ordinal }.joinToString(",") { it.name }
    @TypeConverter fun textToStages(v: String): Set<StudioStage> =
        v.split(',').mapNotNull { n -> StudioStage.entries.firstOrNull { it.name == n } }.toSet()

    @TypeConverter fun polygonToText(v: List<Pt>): String = json.encodeToString(v)
    @TypeConverter fun textToPolygon(v: String): List<Pt> =
        runCatching { json.decodeFromString<List<Pt>>(v) }.getOrDefault(emptyList())

    @TypeConverter fun styleToText(v: BubbleStyle): String = json.encodeToString(v)
    @TypeConverter fun textToStyle(v: String): BubbleStyle = runCatching { json.decodeFromString<BubbleStyle>(v) }.getOrDefault(BubbleStyle())

    @TypeConverter fun regionToText(v: TextRegion?): String? = v?.let { json.encodeToString(it) }
    @TypeConverter fun textToRegion(v: String?): TextRegion? = v?.let { runCatching { json.decodeFromString<TextRegion>(it).upgraded() }.getOrNull() }

    @TypeConverter fun sfxToText(v: SfxEdit?): String? = v?.let { json.encodeToString(it) }
    @TypeConverter fun textToSfx(v: String?): SfxEdit? = v?.let { runCatching { json.decodeFromString<SfxEdit>(retiredSfxModes(it)) }.getOrNull() }

    /**
     * The chapters a glossary row has counted, as JSON: a chapter key is a printed number or a title, so it can hold a
     * comma and a separator that cannot is the only one that reads back.
     *
     * A value that cannot be read comes back as [AutoGlossary.UNKNOWN] rather than as an empty list. Empty means "no
     * chapter counted yet", and a damaged column read that way would count every chapter of the series again. The two
     * marks the app writes are read as themselves.
     */
    @TypeConverter fun chaptersToText(v: List<String>): String = json.encodeToString(v)
    @TypeConverter fun textToChapters(v: String): List<String> = when {
        v.isBlank() -> emptyList()
        v == AutoGlossary.NEVER_RECORDED || v == AutoGlossary.UNKNOWN -> listOf(v)
        else -> runCatching { json.decodeFromString<List<String>>(v) }.getOrElse { listOf(AutoGlossary.UNKNOWN) }
    }

    @TypeConverter fun stringMapToText(v: Map<String, String>): String = json.encodeToString(v)
    @TypeConverter fun textToStringMap(v: String): Map<String, String> =
        runCatching { json.decodeFromString<Map<String, String>>(v) }.getOrDefault(emptyMap())

    @TypeConverter fun stringSetToText(v: Set<String>): String = json.encodeToString(v)
    @TypeConverter fun textToStringSet(v: String): Set<String> =
        runCatching { json.decodeFromString<Set<String>>(v) }.getOrDefault(emptySet())

    @TypeConverter fun stringListToText(v: List<String>): String = json.encodeToString(v)
    @TypeConverter fun textToStringList(v: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(v) }.getOrDefault(emptyList())

    internal companion object {
        /**
         * Gloss and Overlay were removed (2026-10-18): a saved one is read as Replace. Overlay, the old default, was
         * never written, so only an explicit mode needs mapping.
         */
        fun retiredSfxModes(v: String): String = RETIRED_SFX_MODE.replace(v, "\"mode\":\"REPLACE\"")
        private val RETIRED_SFX_MODE = Regex("\"mode\"\\s*:\\s*\"(GLOSS|OVERLAY)\"")

        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
    }
}
