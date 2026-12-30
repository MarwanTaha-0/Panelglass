package com.smnexstudio.panelglass.feature.browser

import android.util.Log
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.prefetchZoomKey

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
 * How much of what he can see the whole-image translation has to contain, 0 to 1.
 *
 * The question this check exists to answer is "did the hidden path read the same page", not "is the page one screen
 * tall". Comparing the viewport's text with the whole image's text for equality asked the second question, and a
 * webtoons or ascans strip - one bubble on screen, ten in the image - could never reach it: the same refusal appeared on
 * every site, with the same sentence, however good both translations were. Containment asks the first: every word he can
 * see has to be in the whole image's translation.
 */
fun containment(viewport: String, whole: String): Float {
    val visible = words(viewport)
    if (visible.isEmpty()) return 0f
    val available = words(whole).groupingBy { it }.eachCount().toMutableMap()
    var matched = 0
    for (w in visible) {
        val n = available[w] ?: continue
        if (n > 0) { matched++; available[w] = n - 1 }
    }
    return matched.toFloat() / visible.size
}

/**
 * Whether the whole-image translation contains what the viewport path produced.
 *
 * [CONTAINMENT_BAR] is three visible words in four, and the tolerance has one reason: the visible side is OCR of a
 * screen capture, and a word it mangles cannot appear in the whole translation however right that translation is. The
 * bar was set from measurements on his own pages, not chosen - see [CONTAINMENT_BAR] for the three numbers. What it cannot absorb: a different image (its words are other words, so the ratio collapses towards zero),
 * a translation that came back empty (nothing to contain anything), and a viewport with no text at all - each is a
 * failure here, not a pass.
 */
fun prefetchContains(viewport: String, whole: String): Boolean {
    if (viewport.isBlank() || whole.isBlank()) return false
    return containment(viewport, whole) >= CONTAINMENT_BAR
}

/**
 * Three visible words in four, and the number is a measurement rather than a preference.
 *
 * The same page, compared with itself through the two paths, scored 0.85 on a real page of his (11 of 13 words, the two
 * lost to OCR on a screen capture). Two pages where the hidden path had read a different picture scored 0.20 (1 of 5)
 * and 0.00 (0 of 22). The distance between "same picture with OCR noise" and "different picture" is therefore wide, and
 * a bar belongs inside it rather than at its edge: 0.75 keeps 0.10 of headroom above the noise floor and 0.55 of margin
 * below the nearest wrong answer. The old 0.90 refused a page whose translation was visibly correct on his screen, which
 * is the failure that costs him the feature while telling him nothing.
 */
const val CONTAINMENT_BAR = 0.75f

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
 * The page image under the middle of the screen now, from the page's own geometry and where he has scrolled to.
 *
 * [rects] are the page's images in page pixels, [scrollY] the offset the page reports at [scale], and [viewportHeight]
 * the height of the screen in device pixels. The last capture's centre image is not this one after a small scroll, and a
 * plan re-aimed from the image the last plan was made for never moves however far he scrolls below the capture
 * threshold: the window is aimed from here instead.
 *
 * Null when the page has told the app nothing about its images, which is the one answer that leaves the caller's own
 * fallback in place rather than aiming a plan at a guess.
 */
internal fun imageAtCentre(
    rects: Map<String, IntRect>,
    scrollY: Int,
    viewportHeight: Int,
    scale: Float,
): String? {
    if (rects.isEmpty() || viewportHeight <= 0 || scale <= 0f) return null
    val centre = (scrollY + viewportHeight / 2f) / scale
    val covering = rects.filterValues { centre >= it.top && centre < it.bottom }
    if (covering.isNotEmpty()) {
        // Two images can cover the middle of the screen where one ends and the next begins, and both hold the middle
        // point itself: weighing each by how far the middle is inside it gave every covering image nothing, so the first
        // one in the map won. What separates them is how much of the visible page each one spans, so the larger one
        // wins, and two of the same size go to the one whose own middle is nearer.
        val top = scrollY / scale
        val bottom = (scrollY + viewportHeight) / scale
        // Its visible height times its own width. The width is the image's, not a clipped part of the screen - where the
        // screen sits across the page is not known here - and it is what separates a page from a narrow strip crossing
        // the middle beside it, which height alone weighed the same.
        fun held(r: IntRect): Float =
            (minOf(r.bottom.toFloat(), bottom) - maxOf(r.top.toFloat(), top)) * r.width
        return covering.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, IntRect>> { held(it.value) }
                    .thenBy { kotlin.math.abs(it.value.centerY - centre) },
            )
            .firstOrNull()?.key
    }
    // Past the end of the page's images (or above the first): the nearest one is where he is looking.
    return rects.minByOrNull { kotlin.math.abs(it.value.centerY - centre) }?.key
}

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
    "prefetch site=$host engine=$engineId scale=${prefetchZoomKey(scale)} agrees=$agrees " +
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
