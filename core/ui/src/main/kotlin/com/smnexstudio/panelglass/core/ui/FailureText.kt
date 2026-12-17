package com.smnexstudio.panelglass.core.ui

import android.content.Context
import android.util.Log
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.NetworkKind

/**
 * What a failed call says, in the UI's language: the same words in Settings' Try box, the reader's bar and the key
 * sheet, and specific about the cause (busy, too slow, no secure connection, model not offered) so the user knows
 * whether to wait, pick another model or fix a setting. [packNames] names ML Kit language tags for
 * [EngineFailure.PackMissing]; [inReader] words an overload for a screen that translates as it scrolls.
 *
 * The reason a call failed is English, written by the engine layer or by the provider itself. One this file knows is
 * said in the UI's language; any other - the provider's own sentence, a class name - goes to the log and the screen
 * says only that the engine is unavailable, so no English reaches a screen in Japanese.
 */
fun EngineFailure.message(context: Context, packNames: (List<String>) -> String, inReader: Boolean = false): String {
    val name = engine.uiName(context)
    fun plain(res: Int) = context.getString(res, name)
    fun reasoned(res: Int, reason: String): String {
        val known = knownReason(context, reason)
        if (known == null && reason.isNotEmpty()) Log.w(TAG, "$engine failed: $reason")
        return plain(res).let { if (known.isNullOrEmpty()) it else context.getString(R.string.error_with_reason, it, known) }
    }
    return when (this) {
        is EngineFailure.MissingKey -> plain(R.string.error_needs_key)
        is EngineFailure.ModelMissing -> context.getString(R.string.error_model_missing)
        is EngineFailure.PackMissing -> context.getString(R.string.error_pack_missing, packNames(tags))
        is EngineFailure.QuotaExceeded -> plain(R.string.error_quota)
        // His own keys, all of them. One key's own reason is that key's reason, and saying it is the whole story; with
        // several, the screen says they all failed and each key's reason goes to the log, where a bug report finds it.
        is EngineFailure.CustomKeysExhausted -> if (keys.size == 1) {
            keys.first().failure.message(context, packNames, inReader)
        } else {
            keys.forEach { Log.w(TAG, "${it.label} failed: ${it.failure}") }
            plain(R.string.error_all_custom_keys)
        }
        is EngineFailure.RateLimited -> plain(R.string.error_rate_limited)
        is EngineFailure.Overloaded ->
            if (inReader) plain(R.string.error_overloaded_scroll) else reasoned(R.string.error_overloaded, reason)
        is EngineFailure.Malformed -> plain(R.string.error_malformed)
        is EngineFailure.Network -> plain(when (kind) {
            NetworkKind.TIMEOUT -> R.string.error_too_long
            NetworkKind.SECURE -> R.string.error_secure
            NetworkKind.UNREACHABLE -> R.string.error_network
        })
        is EngineFailure.Unavailable -> when {
            isModelNotFound -> plain(R.string.error_model_not_found)
            // The pipeline's watchdog: a stage ran past its limit.
            reason.startsWith("Watchdog") -> plain(R.string.error_too_long)
            else -> reasoned(R.string.error_unavailable, reason)
        }
    }
}

private const val TAG = "EngineFailure"

/** The provider's status code, when that is all the reason says: "HTTP 403", "HTTP 503: model is busy". */
private val HTTP_CODE = Regex("""^HTTP (\d{3})""")

/** `No model named "gemini-9" for this key; try gemini-2.5-flash`. */
private val MODEL_NOT_NAMED = Regex("^No model named \"([^\"]+)\"")

/** `Needs 8 GB of RAM`: an on-device model this phone is too small for, named by the memory it asks for. */
private val NEEDS_RAM = Regex("""^Needs (\d+) GB of RAM$""")

/** `gemini-2.5-flash stopped at the reply cap of 8192 tokens (MAX_TOKENS): …`: the page holds more text than one call. */
private val REPLY_CAP = Regex("^(.+?) stopped at the reply cap of (\\d+) tokens")

/** `gemini-2.5-flash blocked this page (SAFETY)`: the provider's own filter refused the page. */
private val BLOCKED_PAGE = Regex("^(.+?) blocked this page \\(([A-Z_]+)\\)")

/** `3 pages in a row could not be translated`: the run stopped because the engine kept failing. */
private val PAGES_IN_A_ROW = Regex("^(\\d+) pages in a row could not be translated$")

/**
 * A reason the engine layer writes, in the UI's language; null when it is the provider's own text or a class name, which
 * no translation would keep honest.
 */
private fun knownReason(context: Context, reason: String): String? {
    if (reason.isEmpty()) return null
    HTTP_CODE.find(reason)?.let { return westernDigits(context.getString(R.string.reason_http, it.groupValues[1].toInt())) }
    MODEL_NOT_NAMED.find(reason)?.let { return context.getString(R.string.reason_model_not_named, it.groupValues[1]) }
    NEEDS_RAM.find(reason)?.let { return context.getString(R.string.model_needs_ram, it.groupValues[1].toInt()) }
    REPLY_CAP.find(reason)?.let { return westernDigits(context.getString(R.string.reason_reply_cap, it.groupValues[1], it.groupValues[2].toInt())) }
    BLOCKED_PAGE.find(reason)?.let { return context.getString(R.string.reason_blocked, it.groupValues[1], it.groupValues[2]) }
    PAGES_IN_A_ROW.find(reason)?.let { return westernDigits(context.getString(R.string.reason_pages_in_a_row, it.groupValues[1].toInt())) }
    return when {
        reason == "No model configured" -> context.getString(R.string.reason_no_model)
        reason == "No server address configured" -> context.getString(R.string.reason_no_server)
        reason == "Unknown engine" -> context.getString(R.string.reason_unknown_engine)
        reason.startsWith("Not offered yet") -> context.getString(R.string.reason_not_offered)
        reason == "Translation failed" -> context.getString(R.string.error_translation_failed)
        reason == "Language pack download failed" -> context.getString(R.string.reason_pack_failed)
        reason == "Out of memory" -> context.getString(R.string.reason_out_of_memory)
        reason == "Same source and target language" -> context.getString(R.string.reason_same_language)
        reason == "Storage full" -> context.getString(R.string.reason_storage_full)
        reason == "Sound effect changed while cleaning" -> context.getString(R.string.studio_clean_input_changed)
        reason == "Bubble changed while translating" -> context.getString(R.string.studio_bubble_edit_changed)
        reason == "No replacement translation returned" -> context.getString(R.string.studio_no_bubble_translation)
        reason == "Unreadable page" -> context.getString(R.string.studio_error_unreadable)
        reason == "The clean layer could not be written" -> context.getString(R.string.reason_clean_failed)
        reason == "reply too large" -> context.getString(R.string.reason_reply_too_large)
        reason == "Unexpected error" -> context.getString(R.string.reason_unexpected)
        reason.startsWith("On-device model failed") || reason.startsWith("LiteRT-LM") ->
            context.getString(R.string.reason_model_load_failed)
        else -> null
    }
}
