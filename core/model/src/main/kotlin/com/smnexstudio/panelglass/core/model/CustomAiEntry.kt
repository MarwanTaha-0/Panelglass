package com.smnexstudio.panelglass.core.model

import kotlinx.serialization.Serializable

/**
 * One of the user's own OpenAI-compatible servers: the "Custom AI" engine, which he may keep up to [MAX] of.
 *
 * [id] is what the key store and the selection name, and it never changes. The number a person sees is the entry's
 * position in his order ([label]), so deleting one renumbers the ones after it.
 */
@Serializable
data class CustomAiEntry(
    val id: String,
    val baseUrl: String,
    val model: String,
) {
    companion object {
        /** How many of his own keys the Custom AI engine may hold. */
        const val MAX = 30

        /** How many model ids one entry's list keeps: a server with hundreds still gives a dropdown you can use. */
        const val MAX_MODELS = 500

        /** The id the single Custom AI of an older version becomes. */
        const val FIRST_ID = "c1"

        /** The name a person sees for the entry at [index] in his order: "Custom AI 3" for the third. */
        fun label(index: Int): String = "Custom AI ${index + 1}"

        /**
         * An id no entry in [entries] uses: the lowest free number, so a deleted entry's id can be used again while the
         * blobs of the ones still in the list are untouched. Ids never move, which is what the key store and the
         * selection name; only the numbers people read follow position.
         */
        fun nextId(entries: List<CustomAiEntry>): String {
            val used = entries.map { it.id }.toSet()
            var n = 1
            while ("c$n" in used) n++
            return "c$n"
        }
    }
}
