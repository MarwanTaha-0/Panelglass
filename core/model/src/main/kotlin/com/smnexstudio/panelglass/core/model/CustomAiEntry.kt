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
    /**
     * The number in its name, stored with the entry so that moving it in the order never renames it: the model and the
     * name travel together and the list he arranged still reads Custom AI 1, 2, 3 wherever he put them. It is rewritten
     * only on delete, when the rest compact in their numeric order. Zero only in data written before this rule.
     */
    val number: Int = 0,
    /**
     * Which header this entry's server wants the key in.
     *
     * Bearer is the OpenAI convention and the default, and it stays until the server itself says otherwise: the app asks
     * the entry's own model list with Bearer, then `x-api-key`, then `api-key`, and only a 401 or a 403 moves it on to
     * the next. What the server took is remembered here, so no later request asks twice, and the sheet shows it and lets
     * him change it.
     */
    val auth: CustomAuth = CustomAuth.BEARER,
    /**
     * Whether [auth] is his own pick rather than what a server taught.
     *
     * A pick is his answer about his own gateway, so the test call uses it as it stands instead of probing; the probe
     * comes back when the key or the address changes, because a new key or a new server can be a different gateway.
     */
    val authManual: Boolean = false,
    /**
     * Whether the header in [auth] is locked: the key travels in that header and in no other.
     *
     * Unlocked, the app answers for the entry - it asks the entry's own model list with Bearer, then `x-api-key`, then
     * `api-key`, and adopts whichever the server takes, and a refusal on a saved key is asked again the same way.
     * Locked, his pick is final: the header he chose is the one sent, nothing is probed, and a server that refuses it is
     * reported as a refusal with the lock named, so the lock can be opened instead of the app choosing over him.
     */
    val authLocked: Boolean = false,
    /**
     * Whether this entry's model may spend the reply on its own thinking.
     *
     * Off by default: a translation needs no reasoning, and on a model that thinks first the reasoning is billed against
     * the same output ceiling as the answer, which is how a five-line page was cut at a 420-token cap. On, the request
     * carries no thinking field at all, so the provider does what it does by default.
     */
    val allowThinking: Boolean = false,
    /**
     * Whether this entry's server refused the thinking-off field with a 400. Remembered per entry so the sheet can say
     * so once instead of the app discovering it on every call: the switch is drawn dead there, with the reason, while
     * the drop-and-retry stays underneath for the calls themselves.
     */
    val thinkingRefused: Boolean = false,
    /**
     * The field that actually turned this entry's thinking off, as "key=<json>" - found once, by trying the mechanisms
     * its provider offers until one is accepted and the reply comes back with no reasoning in it. Every later call
     * sends this one and probes nothing. [THINKING_REFUSED] means every mechanism was tried and the model kept thinking.
     */
    val thinkingMode: String? = null,
    /**
     * How the mechanism in [thinkingMode] was judged, because "off" is two different things. [THINKING_CONFIRMED] means
     * the provider's own reply reported no reasoning at all - a number it sent, and that number was zero.
     * [THINKING_UNVERIFIED] means the field was accepted and the reply said nothing either way, which is not the same
     * as off: the app asked, and the provider never answered the question. Null when nothing has been decided.
     */
    val thinkingEvidence: String? = null,
    /**
     * The shape this entry's model is asked in, once it has been decided - by the family table, by the guard moving it
     * on after a refused answer, or by him in the sheet. Null means "not decided yet": the table answers for the model,
     * and the guard may move it on once.
     */
    val contract: String? = null,
    /**
     * Whether [contract] is the shape he picked in the sheet, rather than one the app settled on by itself.
     *
     * It decides two things. A shape he picked is never moved on: the app asks the page in it and reports what came back,
     * because he can see the entry and change it himself. And a shape the app settled on is dropped when the address
     * changes, since a different server is a different model family, while his own pick survives an address change.
     * A model change clears the shape either way: the table answers for the new id.
     */
    val contractManual: Boolean = false,
    /**
     * Whether the shape in [contract] is locked: the page is asked in that shape and in no other.
     *
     * Unlocked, the app decides for itself - the family table answers for the model, and a shape the guard refuses is
     * moved on to the next one. Locked, the sheet's choice is final: nothing is detected from the model's name, nothing
     * is swapped, no alternative is tried, and a page the shape cannot carry is reported as the shape's failure rather
     * than answered by another one. His answer about his own server, kept with the entry like the header it takes.
     */
    val contractLocked: Boolean = false,
    /**
     * The marker the pair contract puts between a page's lines, once the probe has found one that survives a round trip
     * on this entry's model: see [PairSeparator]. Null means not decided yet - the next page tries the candidates in
     * their order. Set, the page is one call with this marker and nothing is probed.
     */
    val pairSeparator: String? = null,
) {
    companion object {
        /** How many of his own keys the Custom AI engine may hold. */
        const val MAX = 30

        /** How many model ids one entry's list keeps: a server with hundreds still gives a dropdown you can use. */
        const val MAX_MODELS = 500

        /** The id the single Custom AI of an older version becomes. */
        const val FIRST_ID = "c1"

        /** [thinkingMode] when every mechanism was tried and the model went on thinking anyway. */
        const val THINKING_REFUSED = "refused"

        /** [thinkingEvidence] when the provider's reply reported no reasoning: a zero it sent itself. */
        const val THINKING_CONFIRMED = "confirmed"

        /** [thinkingEvidence] when the reply said nothing about reasoning: the field was accepted, nothing more. */
        const val THINKING_UNVERIFIED = "unverified"

        /**
         * The marker a remembered per-model control carries when the model accepted the field and went on thinking.
         *
         * It is not [THINKING_REFUSED] - the server took the field, so sending it again costs nothing - and it is not a
         * control that worked. The page sends that one field and takes the answer as it comes, which is one request
         * instead of a walk it has already lost.
         */
        const val THINKING_STILL = "still"

        /** The name a person sees for a key with this number: "Custom AI 3". */
        fun label(number: Int): String = "Custom AI ${number.coerceAtLeast(1)}"

        /**
         * The list with its numbers made dense, 1..n, assigned in numeric order: used when the list is read (old data has
         * no numbers at all) and after a delete, so the numbers never have holes. The sequence itself is left alone.
         */
        fun numbered(entries: List<CustomAiEntry>): List<CustomAiEntry> {
            if (entries.isEmpty()) return entries
            val order = entries.withIndex()
                .sortedWith(compareBy({ if (it.value.number > 0) it.value.number else Int.MAX_VALUE }, { it.index }))
                .map { it.value.id }
            val numbers = order.withIndex().associate { (i, id) -> id to i + 1 }
            return entries.map { it.copy(number = numbers[it.id] ?: it.number) }
        }

        /** The number a key added now takes: one past the highest, so an old gap is never reused by a new name. */
        fun nextNumber(entries: List<CustomAiEntry>): Int = (entries.maxOfOrNull { it.number } ?: 0) + 1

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

/**
 * How a Custom AI server wants the key, in the order the app tries them.
 *
 * The `Authorization: Bearer` header OpenAI documents comes first and is what every entry starts with; `x-api-key` is
 * what a few gateways want instead, and `api-key` is Azure OpenAI's own header. The declaration order is the order of
 * the attempts, so a server that takes any of them is learned in at most three requests. `x-goog-api-key` is not here:
 * Google's request shape is a different one, and it has its own engine in the app.
 */
@Serializable
enum class CustomAuth { BEARER, X_API_KEY, API_KEY }
