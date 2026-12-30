package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.IntRect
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
    /** The rect of the page image the identity names, in capture coordinates, and how many viewport regions fell on it. */
    val rect: IntRect? = null,
    val regions: Int = -1,
    /** Words the hidden side produced. Zero means it read nothing, a different fault from reading other words. */
    val hiddenWords: Int = 0,
    /**
     * The first words the hidden side read, so a report says what it saw. A challenge page OCRs into its own sentence
     * ("just a moment..."), which is how a blocked fetch tells itself apart from a picture that was read correctly.
     */
    val hiddenSample: String = "",
    /**
     * Why the hidden side read nothing, when it read nothing: the hidden render's own numbers, or the engine's empty
     * answer, or nothing when the page really has no text. Three different facts that used to arrive as one sentence.
     */
    val noTextCause: String? = null,
    /**
     * The address the bytes actually came from, which is not always [identity].
     *
     * The identity is the page's own name for the image and the key a site's answer is filed under; the fetch follows
     * redirects, so the address that answered can be another host's. Kept beside the identity so a report can tell a
     * verdict about this page from a verdict about wherever the fetch ended up, and kept on every answer that came after
     * a fetch - a page that read no text is still a page whose bytes arrived from somewhere.
     */
    val fetchedUrl: String? = null,
)

/**
 * Why an answer about a page says nothing about the site, or null when it does.
 *
 * A verdict is a fact about a site that outlives the page it was measured on, so only an answer that was really about the
 * site may write one. Three answers are about this second and not about the site: a fetch that failed while the page's
 * images were still arriving, an engine that could not translate the page image at all (a rate limit, a timeout, a spent
 * key), and a "no text" that came from a fault rather than from the page - a render that never finished, a decode that
 * failed, a read served entirely from a cache that keeps no text. Written down, each of them would stand for the site
 * for good, and the reader would be told a site cannot prepare ahead because his connection blinked.
 */
internal fun unmeasuredReason(reason: String, pending: Int, noTextIsFault: Boolean): String? = when {
    (reason == "no-image" || reason == "fetch-failed") && pending > 0 -> "image-still-arriving"
    reason == "translate-failed" -> "engine-could-not-translate"
    reason == "no-text" && noTextIsFault -> "no-text-from-a-fault"
    else -> null
}

/**
 * Whether a full-width strip that produced no text was this second's fault or the page's own answer.
 *
 * The strip path set the fault flag for every one of its causes, so the two that are about the page - lettering gone at
 * the strip's own width, and an engine that found no lines on it - were read as faults too. A check of a page with no
 * text therefore filed nothing, every time, and the site was never judged at all.
 *
 * [cached] is whether any of the strip's windows was replayed from a cache that keeps no text. One is enough to make a
 * blank read no measurement: that window's words were never read, so "the page has no text" would be a verdict written
 * from a page the check only half read. It used to be true only when every window came from the cache, which left the
 * mixed read - some windows cached, some fresh, nothing blank-free between them - filing that verdict.
 */
internal fun stripReadIsFault(moved: Boolean, translated: Boolean, blank: Boolean, cached: Boolean): Boolean =
    moved || !translated || (blank && cached)

/**
 * Whether the strip read had a window the patch cache replayed, which keeps no text.
 *
 * [hits] of [read] windows came from the cache. One is enough: the words of that window were never read, so a blank
 * result is not a reading of the page. The reader asks this rather than counting for itself, so the rule the tests hold
 * is the rule the reader runs.
 */
internal fun readFromCache(hits: Int, read: Int): Boolean = read > 0 && hits > 0

/** Whether every window the strip read came from the patch cache: the engine was never asked about this page. */
internal fun readOnlyFromCache(hits: Int, read: Int): Boolean = read > 0 && hits == read

/**
 * What one check may write down about the site: its own answer, or nothing because the answer was this second's.
 *
 * [NOTHING] is the whole point of the rule. Naming the filing here rather than in four branches of the reader is what
 * makes it testable: a spent key or a rate limit files nothing on the ordinary path and nothing on the hidden window's,
 * while an answer that really was about the site still writes one.
 */
internal enum class PrefetchFiling {
    /** The hidden window's own answer, filed under its own key. */
    OFFSCREEN,
    /** Nothing measured, so nothing filed: the check ran into this second, not into the site. */
    NOTHING,
    /** A page that finished loading and had no image to fetch: the site's own answer, filed as one. */
    NO_FETCH,
    /** A comparison that ran: the site's answer, filed as a refusal or an agreement. */
    AGREEMENT,
}

/**
 * What this check may file against the site, given why it ended and what it was answering about.
 *
 * [hidden] is the hidden window's proof, which is filed under its own key and whose render can fail on its own. A render
 * that never finished and an engine that could not translate are both [PrefetchFiling.NOTHING]: the site was never
 * measured, and a verdict outlives the page it was measured on.
 */
internal fun prefetchFiling(
    reason: String,
    pending: Int,
    noTextIsFault: Boolean,
    hidden: Boolean,
    renderFailed: Boolean,
): PrefetchFiling {
    val unmeasured = unmeasuredReason(reason, pending, noTextIsFault)
    return when {
        // Nothing compared is nothing measured: a middle of the screen that is not on the page image's text, an image
        // still arriving, an engine that could not translate, a render that never finished. None of them may file a
        // refusal about the site, on the hidden window's path or the ordinary one - a verdict outlives the page it was
        // measured on, and nothing here was measured.
        // A hidden render's own failure is the hidden path's answer to give: the flag is read off the bar's detail line,
        // which a fetch that works does not clear, so read on the ordinary path it made a comparison that ran and agreed
        // file nothing - and the site paid for it again on the next page.
        hidden && renderFailed -> PrefetchFiling.NOTHING
        unmeasured != null || reason == "centre-empty" -> PrefetchFiling.NOTHING
        hidden -> PrefetchFiling.OFFSCREEN
        // Only a page whose images had finished says anything about the site.
        (reason == "no-image" || reason == "fetch-failed") && pending == 0 -> PrefetchFiling.NO_FETCH
        else -> PrefetchFiling.AGREEMENT
    }
}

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
    /**
     * Translates that page image whole and returns the translated lines, in reading order.
     *
     * Null is the engine failing to translate the page image at all - a spent key, a rate limit, a timeout. It is its own
     * answer because an empty list is what a page with no text looks like, and the two are not the same fact: the first
     * is this second's fault, the second is the page's own answer. Read as one, a rate-limited check wrote a permanent
     * refusal against the site.
     */
    private val translateWhole: suspend (String) -> List<String>?,
    /** One line per comparison, so a real rejection can be told apart from an OCR miss on his phone. */
    private val log: (String) -> Unit = {},
    /**
     * Why the last whole-page run produced no text, asked only when it produced none.
     *
     * "The page image had no text" was one sentence for three facts: a hidden render that drew nothing usable, an engine
     * that answered with nothing, and a page that really has no text. Only the last is about the site, and the other two
     * are faults the report has to name.
     */
    private val noTextCause: () -> String? = { null },
) {
    private fun rectText(rect: IntRect?): String =
        rect?.let { "${it.left},${it.top},${it.width}x${it.height}" } ?: "-"

    suspend fun run(
        host: String,
        identity: String,
        viewportText: String,
        /** The rect of the page image the identity names, in capture coordinates, and the regions that fell on it. */
        rect: IntRect? = null,
        regions: Int = -1,
        /** The address the bytes came from, when the caller followed the fetch: see [PrefetchCheckResult.fetchedUrl]. */
        fetchedUrl: () -> String? = { null },
    ): PrefetchCheckResult {
        // Nothing of the viewport lies on the page image the check is aimed at: the middle of the screen is on a logo,
        // a credits strip or the gap between two slices. That is not a comparison and not a pass - a 0 of 0 would read
        // as a failure of the check - so it says so and files nothing against the site.
        if (regions == 0) {
            log("compare host=$host rect=${rectText(rect)} regions=0 -> not compared")
            return PrefetchCheckResult(
                host, identity, agrees = false, agreement = 0f, reason = "centre-empty", rect = rect, regions = 0,
            )
        }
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
            // The address it tried still goes with the answer: a fetch that failed after a redirect has an address that
            // answered it, and a report that names the page the bytes came from is the one that can be acted on.
            return PrefetchCheckResult(
                host, identity, agrees = false, agreement = 0f, reason = "fetch-failed",
                fetchedUrl = runCatching { fetchedUrl() }.getOrNull(),
            )
        }
        // Asked straight after this check's own fetch, and only then: the address that answered belongs to this fetch, and
        // a trace read before the check started named whatever had been fetched last - possibly another page's.
        val from = runCatching { fetchedUrl() }.getOrNull()
        val lines = try {
            translateWhole(identity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PrefetchCheckResult(host, identity, false, 0f, "translate-failed", fetchedUrl = from)
        }
        if (lines == null) {
            // The engine could not translate the page image at all. Named as its own reason, never as a page that read
            // nothing: the first files no verdict, and the second is the site's own answer.
            log("compare host=$host engine could not translate the page image")
            return PrefetchCheckResult(
                host, identity, agrees = false, agreement = 0f, reason = "translate-failed", fetchedUrl = from,
            )
        }
        val whole = lines.joinToString(" ")
        if (whole.isBlank()) {
            val cause = runCatching { noTextCause() }.getOrNull()
            log("compare host=$host no-text cause=${cause ?: "none"}")
            return PrefetchCheckResult(
                host, identity, agrees = false, agreement = 0f, reason = "no-text", noTextCause = cause,
                fetchedUrl = from,
            )
        }
        val agreement = containment(viewportText, whole)
        val visible = viewportText.split(Regex("[^\\p{L}\\p{N}]+")).count { it.isNotEmpty() }
        val hidden = whole.split(Regex("[^\\p{L}\\p{N}]+")).count { it.isNotEmpty() }
        val matched = Math.round(agreement * visible)
        log(
            "compare host=$host rect=${rectText(rect)} regions=$regions visible=$visible matched=$matched " +
                "ratio=${"%.3f".format(agreement)} bar=$CONTAINMENT_BAR",
        )
        return PrefetchCheckResult(
            host, identity, agrees = prefetchContains(viewportText, whole), agreement = agreement, reason = "compared",
            visibleWords = visible, matchedWords = matched, rect = rect, regions = regions, hiddenWords = hidden,
            hiddenSample = whole.split(Regex("\\s+")).take(12).joinToString(" "), fetchedUrl = from,
        )
    }
}
