package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.CancellationException

/**
 * What one prepare-ahead check found, and the line it writes.
 *
 * [agrees] is the only thing that decides whether the site may prepare pages ahead; [agreement] and [reason] exist so a
 * run on his phone can be read back and so a refusal can say why in one word.
 */
class PrefetchCheckResult(
    val host: String,
    val identity: String,
    val agrees: Boolean,
    val agreement: Float,
    val reason: String,
)

/**
 * Compares the page image translated whole against what the viewport path produced for the same page.
 *
 * This is the ship criterion for the whole prepare-ahead path: a site whose two translations disagree never prefetches
 * and keeps today's spinner. Everything that stops the check from finishing counts as a disagreement, because the cost
 * of a wrong page is his, and a check that could not run has not earned trust.
 */
class PrefetchCheck(
    /** Whether the page image could be obtained at all. A canvas identity, or a failed fetch, is false. */
    private val fetch: suspend (String) -> Boolean,
    /** Translates that page image whole and returns the translated lines, in reading order. */
    private val translateWhole: suspend (String) -> List<String>,
) {
    suspend fun run(host: String, identity: String, viewportText: String): PrefetchCheckResult {
        if (pageImageUrl(identity) == null) {
            return PrefetchCheckResult(host, identity, agrees = false, agreement = 0f, reason = "no-image")
        }
        // A cancellation is not a disagreement. The check runs while he reads, so leaving the reader or closing the
        // window cancels it; reported as a failed fetch or a failed translation, it wrote a permanent "this site never
        // prepares ahead" for a comparison that never ran.
        val fetched = try {
            fetch(identity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (!fetched) {
            return PrefetchCheckResult(host, identity, agrees = false, agreement = 0f, reason = "fetch-failed")
        }
        val lines = try {
            translateWhole(identity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PrefetchCheckResult(host, identity, false, 0f, "translate-failed")
        }
        val whole = lines.joinToString(" ")
        if (whole.isBlank()) {
            return PrefetchCheckResult(host, identity, agrees = false, agreement = 0f, reason = "no-text")
        }
        val agreement = translationAgreement(viewportText, whole)
        return PrefetchCheckResult(host, identity, agrees = prefetchAgrees(viewportText, whole), agreement = agreement, reason = "compared")
    }
}
