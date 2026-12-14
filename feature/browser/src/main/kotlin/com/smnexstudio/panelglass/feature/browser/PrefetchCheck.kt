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
    /** Words OCR'd from the viewport, the words of those the whole translation had, and the bar they were held to. */
    val visibleWords: Int = 0,
    val matchedWords: Int = 0,
    val bar: Float = CONTAINMENT_BAR,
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
    /** One line per comparison, so a real rejection can be told apart from an OCR miss on his phone. */
    private val log: (String) -> Unit = {},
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
        val agreement = containment(viewportText, whole)
        val visible = viewportText.split(Regex("[^\\p{L}\\p{N}]+")).count { it.isNotEmpty() }
        val matched = Math.round(agreement * visible)
        log("compare host=$host visible=$visible matched=$matched ratio=${"%.3f".format(agreement)} bar=$CONTAINMENT_BAR")
        return PrefetchCheckResult(
            host, identity, agrees = prefetchContains(viewportText, whole), agreement = agreement, reason = "compared",
            visibleWords = visible, matchedWords = matched,
        )
    }
}
