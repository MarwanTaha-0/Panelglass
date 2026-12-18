package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.model.EngineFailure

/**
 * Which failures are worth another try on the *same* engine, and how long to wait. Only transient provider states
 * qualify; everything else surfaces typed at once.
 *
 * A rate limit is the provider's own number: its `Retry-After`, honoured up to [MAX_RATE_LIMIT_DELAY_MS]. A server that
 * says "wait 60 s" and is asked again after 4 s is being hammered, and the 4 s cap this used to have was doing exactly
 * that. A provider that asks for the full ceiling is waited for once and asked once more, and a second refusal is taken
 * as its answer: waiting a minute three times is a run that looks hung.
 *
 * A busy provider is a blip - another model, or another minute, is the fix - so its waits stay short
 * ([MAX_OVERLOAD_DELAY_MS]), which is what keeps the browsing path from sitting on one screen.
 */
object EngineRetry {
    const val MAX_RATE_LIMIT_RETRIES = 3
    const val MAX_OVERLOAD_RETRIES = 2

    /** The longest single wait: a provider's own Retry-After is honoured up to this, never beyond. */
    const val MAX_RATE_LIMIT_DELAY_MS = 60_000L

    /** A busy provider's wait stays short: a screen is being waited on. */
    const val MAX_OVERLOAD_DELAY_MS = 4_000L

    /** Delay before retry number [attempt] (1-based) after [f], or null when [f] is not retried again. */
    fun delayFor(f: EngineFailure, attempt: Int): Long? = when (f) {
        is EngineFailure.RateLimited -> when {
            // A provider asking for half the ceiling or more is answered once: wait what it asked, try once more, and
            // take a second refusal as its answer. Three waits of a minute is a run that looks hung.
            f.retryAfterMs >= MAX_RATE_LIMIT_DELAY_MS / 2 ->
                if (attempt == 1) minOf(f.retryAfterMs, MAX_RATE_LIMIT_DELAY_MS) else null
            attempt <= MAX_RATE_LIMIT_RETRIES -> minOf(f.retryAfterMs * attempt, MAX_RATE_LIMIT_DELAY_MS)
            else -> null
        }
        is EngineFailure.Overloaded ->
            if (attempt <= MAX_OVERLOAD_RETRIES) minOf(f.retryAfterMs * attempt, MAX_OVERLOAD_DELAY_MS) else null
        else -> null
    }
}
