package com.smnexstudio.panelglass.feature.browser

import android.util.Log

/**
 * Whether a site's pages may be prepared ahead by image identity, or must keep today's viewport translation.
 *
 * A site starts [UNCHECKED] and stays there until the app has compared both paths on one of its real pages. Only
 * [TRUSTED] prefetches, so nothing unverified is ever drawn over his art: an unchecked site costs him the spinner it
 * costs today, and a rejected one keeps it.
 */
enum class PrefetchVerdict { UNCHECKED, TRUSTED, REJECTED }

/** The verdict for [host] from what the app has recorded. A host on both lists counts as rejected. */
fun prefetchVerdict(trusted: Set<String>, rejected: Set<String>, host: String): PrefetchVerdict = when {
    host.isBlank() -> PrefetchVerdict.UNCHECKED
    host in rejected -> PrefetchVerdict.REJECTED
    host in trusted -> PrefetchVerdict.TRUSTED
    else -> PrefetchVerdict.UNCHECKED
}

/**
 * How much of two translations agree, 0 to 1, counting whole words so a reordered line still counts and a changed
 * number does not. Case, spacing and punctuation are ignored because OCR at two resolutions never reproduces them
 * exactly, and those differences cannot put a wrong word on his page.
 */
fun translationAgreement(viewport: String, prefetched: String): Float {
    val a = words(viewport)
    val b = words(prefetched)
    if (a.isEmpty() || b.isEmpty()) return 0f
    val left = a.groupingBy { it }.eachCount().toMutableMap()
    var shared = 0
    for (w in b) {
        val n = left[w] ?: continue
        if (n > 0) { shared++; left[w] = n - 1 }
    }
    return shared.toFloat() / maxOf(a.size, b.size)
}

/**
 * Whether the page image translated whole by identity says the same thing as the viewport capture of the same region.
 *
 * The bar is high on purpose: at 0.95 the two paths may differ by one word in twenty, which is OCR noise on the same
 * art. One changed word in ten is a different sentence on his page, which he told us is worse than a spinner.
 * Anything that cannot be compared, including an empty side, is a disagreement rather than a pass.
 */
fun prefetchAgrees(viewport: String, prefetched: String): Boolean {
    if (viewport.isBlank() || prefetched.isBlank()) return false
    return translationAgreement(viewport, prefetched) >= AGREEMENT_BAR
}

/** The threshold [prefetchAgrees] holds both translations to: nineteen words in twenty. */
const val AGREEMENT_BAR = 0.95f

private fun words(s: String): List<String> =
    s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/**
 * The one line the app writes per checked site, so a run on his phone can be read back.
 *
 * It goes to Logcat under [PREFETCH_LOG_TAG]: `adb logcat -s PanelglassPrefetch` on a phone with USB debugging, and
 * Android Studio's Logcat filtered on the same tag. Nothing else is written, so the line is easy to find.
 */
const val PREFETCH_LOG_TAG = "PanelglassPrefetch"

/**
 * The text of that line. Western digits always: a phone set to Arabic would otherwise write the agreement in
 * Arabic-Indic digits, which is the one thing the app never shows.
 */
fun prefetchLogLine(host: String, agrees: Boolean, agreement: Float, pages: Int): String =
    "prefetch site=$host agrees=$agrees agreement=" + String.format(java.util.Locale.ROOT, "%.3f", agreement) + " pages=$pages"

/** Writes the check's result to [PREFETCH_LOG_TAG] and returns the line, so a test can assert what was logged. */
fun logPrefetchVerdict(host: String, agrees: Boolean, agreement: Float, pages: Int): String {
    val line = prefetchLogLine(host, agrees, agreement, pages)
    Log.i(PREFETCH_LOG_TAG, line)
    return line
}
