package com.smnexstudio.panelglass.core.ocr

/**
 * When a model that failed to load may be tried again.
 *
 * Both ONNX detectors used to set `initialized = true` before the attempt, so one failure (an out-of-memory session, a
 * failed asset copy) turned the detector off for the life of the process: the page fell back to ML Kit alone and
 * nothing could bring the model back but a restart. A failed load is remembered with its time and tried again on a
 * later page, not on every page.
 */
internal object RetryGate {
    /** How long after a failed load the next page may try again. */
    const val MIN_GAP_MS = 30_000L

    /** Whether a load may be attempted now, given when the last one was (0: never attempted). */
    fun shouldAttempt(now: Long, lastAttemptAt: Long, minGapMs: Long = MIN_GAP_MS): Boolean =
        lastAttemptAt == 0L || now - lastAttemptAt >= minGapMs
}
