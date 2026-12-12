package com.smnexstudio.panelglass.feature.browser

import android.util.Log
import com.smnexstudio.panelglass.core.model.prefetchScaleKey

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

/**
 * The threshold [prefetchAgrees] holds both translations to: nineteen words in twenty. It is a measured starting point,
 * not a number to bend: real agreement per site is logged so it can be reported before it is changed.
 */
const val AGREEMENT_BAR = 0.95f

private fun words(s: String): List<String> =
    s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/**
 * Whether an offscreen render of a page may be trusted, given what that page said about itself and how its text compared
 * with the viewport path.
 *
 * A page that reports itself hidden is not drawn: Chrome does not call requestAnimationFrame for a backgrounded page,
 * and a scrambled-tile reader draws on exactly that, so its offscreen render can be blank or half finished. So the
 * visibility answer is checked first and nothing else matters if it is not "visible", and a render that cannot say what
 * it is counts as hidden rather than as visible.
 */
fun offscreenRenderTrustworthy(visibility: String, agrees: Boolean): Boolean =
    visibility.trim().equals("visible", ignoreCase = true) && agrees

/**
 * Whether a page's image may come from a hidden render instead of the fetch that is used today.
 *
 * Three things have to hold, and any one of them failing keeps today's path, which is the path the site was proven on:
 * the identity has to be an http(s) page a second WebView can load at all, the render has to have finished, and the page
 * has to say it was drawn and say something. An empty page is what a blank render looks like, and translating it would
 * put nothing on his page while still costing a translation call.
 */
fun offscreenRenderUsable(identity: String, visibility: String?, text: String?): Boolean =
    pageImageUrl(identity) != null && visibility != null && text != null &&
        offscreenRenderTrustworthy(visibility, agrees = text.isNotBlank())

/**
 * The one line the app writes per checked site, so a run on his phone can be read back.
 *
 * It goes to Logcat under [PREFETCH_LOG_TAG]: `adb logcat -s PanelglassPrefetch` on a phone with USB debugging, and
 * Android Studio's Logcat filtered on the same tag. Nothing else is written, so the line is easy to find.
 */
const val PREFETCH_LOG_TAG = "PanelglassPrefetch"

/**
 * The text of that line, with the engine and zoom the check ran under, so a number can be judged against the config it
 * belongs to. Western digits always: a phone set to Arabic would otherwise write the agreement in Arabic-Indic digits.
 */
fun prefetchLogLine(host: String, engineId: String, scale: Float, agrees: Boolean, agreement: Float, pages: Int): String =
    "prefetch site=$host engine=$engineId scale=${prefetchScaleKey(scale)} agrees=$agrees " +
        "agreement=" + String.format(java.util.Locale.ROOT, "%.3f", agreement) + " pages=$pages"

/** Writes the check's result to [PREFETCH_LOG_TAG] and returns the line, so a test can assert what was logged. */
fun logPrefetchVerdict(
    host: String,
    engineId: String,
    scale: Float,
    agrees: Boolean,
    agreement: Float,
    pages: Int,
): String {
    val line = prefetchLogLine(host, engineId, scale, agrees, agreement, pages)
    Log.i(PREFETCH_LOG_TAG, line)
    return line
}

/**
 * What the reader bar offers for the hidden window on this site, engine and zoom.
 *
 * [NONE] everywhere prepare-ahead already works, so the bar there is exactly what it was. [OFFERED] only on a site with
 * nothing to fetch, which is the one case the hidden window changes anything. [DRAWN] once its proof passed, [REFUSED]
 * after one that failed, so the bar can say so instead of offering it again.
 *
 * [TESTING] is the proof running: the bar's slot shows a small spinner there, in the icon's own size, so the row cannot
 * move while it runs and he can see that the tap did something.
 *
 * [WORKING] is the only state that claims the path is doing something, and it is not reached by tapping: it arrives when
 * a page drawn in the hidden window is actually the page on screen, so the control turning solid is evidence rather than
 * a receipt for the tap. [DRAWN] therefore stays drawn as "offered and proven" until then.
 */
enum class HiddenWindowOffer { NONE, OFFERED, QUEUED, TESTING, DRAWN, WORKING, REFUSED }
