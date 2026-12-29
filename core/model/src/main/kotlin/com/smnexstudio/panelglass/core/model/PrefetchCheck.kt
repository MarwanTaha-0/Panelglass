package com.smnexstudio.panelglass.core.model

import java.util.Locale

/** Whether a site's pages may be prepared ahead by image identity, or must keep today's viewport translation. */
enum class PrefetchVerdict { UNCHECKED, TRUSTED, REJECTED }

/**
 * The zoom a check is filed under: a band, not the number.
 *
 * Marwan's call: a site proven at one zoom is proven for the zooms around it, so a pinch inside a band asks for no new
 * check and a site's answer accumulates in the band instead of a record per hundredth. Three bands - below 1, from 1 up
 * to and including 2, and above 2 - so 1.0 and 2.0 themselves belong to the middle one, and 0.99 and 2.01 are each in a
 * band of their own. The band is what a verdict is filed under; the zoom's own number is still what a running proof
 * compares against, see [prefetchZoomKey].
 */
fun prefetchScaleKey(scale: Float): String = when {
    scale < 1f -> "zoom-lt1"
    scale <= 2f -> "zoom-1to2"
    else -> "zoom-gt2"
}

/**
 * The zoom as its own number, to two places.
 *
 * For comparing two readings of the same screen - the zoom a proof started at against the zoom now, a stored sample's
 * scale against the screen's - where a change inside one band still means the capture no longer matches.
 */
fun prefetchZoomKey(scale: Float): String = String.format(Locale.ROOT, "%.2f", scale)

/**
 * One recorded check, as it is stored: site, the engine it ran on, the zoom, and whether it agreed.
 *
 * The engine and zoom are part of the record because the comparison depends on them: a site checked with one model
 * and read later with another is not evidence any more, so it is checked again instead of reusing an old answer.
 */
fun prefetchEntry(host: String, engineId: String, scale: Float, agrees: Boolean): String =
    "$host|$engineId|${prefetchScaleKey(scale)}|" + if (agrees) "pass" else "fail"

/**
 * The record for a site whose pages have no image to fetch at all: a canvas the site draws into, or a page with no
 * image under the middle of the screen.
 *
 * It is a third answer, not a failure of the comparison: prepare-ahead by image identity cannot run here at all, which
 * is a different thing to him than a site whose images were fetched and disagreed, and it is the one case where the
 * reader can offer to draw the page in a hidden window instead.
 */
fun noFetchEntry(host: String, engineId: String, scale: Float): String =
    "$host|$engineId|${prefetchScaleKey(scale)}|nofetch"

/**
 * The hidden-window path's own record, filed under the same site, engine and zoom as the identity one and told apart by
 * its word.
 *
 * It has to be a separate verdict because it answers a different question: the identity check asks whether a page image
 * of this site says what his screen says, and this one asks whether a page *drawn in a hidden window* says the same. A
 * site can pass the first and fail the second, and a failure here must never quietly disable the identity path he
 * already has.
 */
fun offscreenEntry(host: String, engineId: String, scale: Float, agrees: Boolean): String =
    "$host|$engineId|${prefetchScaleKey(scale)}|" + (if (agrees) "offscreen-pass" else "offscreen-fail")

/**
 * The verdict for [host] on [engineId] at [scale], from every check the app has recorded.
 *
 * A record made under a different engine or zoom is ignored, which leaves the site [UNCHECKED]: it gets checked once
 * more, and a site rejected under an old model can come back after a model change instead of being dead forever.
 */
fun prefetchVerdict(checks: Set<String>, host: String, engineId: String, scale: Float): PrefetchVerdict =
    // A site with nothing to fetch prepares nothing either, so it reads as REJECTED here; [prefetchCannotFetch] is what
    // tells the two apart, and it is the one the reader offers the hidden window on.
    verdictOf(checks, host, engineId, scale, pass = "pass", fail = setOf("fail", "nofetch"))

/**
 * Whether [host] at [engineId] and [scale] has no image to fetch at all, which is the only case where the hidden window
 * can help and the only case the reader offers it in.
 */
fun prefetchCannotFetch(checks: Set<String>, host: String, engineId: String, scale: Float): Boolean {
    if (host.isBlank()) return false
    val scaleKey = prefetchScaleKey(scale)
    return checks.any {
        val parts = it.split('|')
        parts.size == 4 && parts[0] == host && parts[1] == engineId && parts[2] == scaleKey && parts[3] == "nofetch"
    }
}

/**
 * The verdict for the hidden-window path on [host] on [engineId] at [scale], from the checks recorded for it.
 *
 * Same rules as [prefetchVerdict], which is why they share one reader: a record made under another engine or zoom is not
 * evidence, and a failure on this config beats a pass.
 */
fun offscreenVerdict(checks: Set<String>, host: String, engineId: String, scale: Float): PrefetchVerdict =
    verdictOf(checks, host, engineId, scale, pass = "offscreen-pass", fail = setOf("offscreen-fail"))

private fun verdictOf(
    checks: Set<String>,
    host: String,
    engineId: String,
    scale: Float,
    pass: String,
    fail: Set<String>,
): PrefetchVerdict {
    if (host.isBlank()) return PrefetchVerdict.UNCHECKED
    val scaleKey = prefetchScaleKey(scale)
    var verdict = PrefetchVerdict.UNCHECKED
    for (entry in checks) {
        val parts = entry.split('|')
        if (parts.size != 4) continue
        if (parts[0] != host || parts[1] != engineId || parts[2] != scaleKey) continue
        // A failure wins over a pass on the same config: a doubt about his page beats a saved frame.
        if (parts[3] in fail) return PrefetchVerdict.REJECTED
        if (parts[3] == pass) verdict = PrefetchVerdict.TRUSTED
    }
    return verdict
}
