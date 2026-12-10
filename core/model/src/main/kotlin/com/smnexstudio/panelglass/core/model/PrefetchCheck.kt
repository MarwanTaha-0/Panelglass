package com.smnexstudio.panelglass.core.model

import java.util.Locale

/** Whether a site's pages may be prepared ahead by image identity, or must keep today's viewport translation. */
enum class PrefetchVerdict { UNCHECKED, TRUSTED, REJECTED }

/** The zoom a check is filed under, to two places: a check at 1.0 says nothing about 1.4. */
fun prefetchScaleKey(scale: Float): String = String.format(Locale.ROOT, "%.2f", scale)

/**
 * One recorded check, as it is stored: site, the engine it ran on, the zoom, and whether it agreed.
 *
 * The engine and zoom are part of the record because the comparison depends on them: a site checked with one model
 * and read later with another is not evidence any more, so it is checked again instead of reusing an old answer.
 */
fun prefetchEntry(host: String, engineId: String, scale: Float, agrees: Boolean): String =
    "$host|$engineId|${prefetchScaleKey(scale)}|" + if (agrees) "pass" else "fail"

/**
 * The verdict for [host] on [engineId] at [scale], from every check the app has recorded.
 *
 * A record made under a different engine or zoom is ignored, which leaves the site [UNCHECKED]: it gets checked once
 * more, and a site rejected under an old model can come back after a model change instead of being dead forever.
 */
fun prefetchVerdict(checks: Set<String>, host: String, engineId: String, scale: Float): PrefetchVerdict {
    if (host.isBlank()) return PrefetchVerdict.UNCHECKED
    val scaleKey = prefetchScaleKey(scale)
    var verdict = PrefetchVerdict.UNCHECKED
    for (entry in checks) {
        val parts = entry.split('|')
        if (parts.size != 4) continue
        if (parts[0] != host || parts[1] != engineId || parts[2] != scaleKey) continue
        // A failure wins over a pass on the same config: a doubt about his page beats a saved frame.
        if (parts[3] == "fail") return PrefetchVerdict.REJECTED
        if (parts[3] == "pass") verdict = PrefetchVerdict.TRUSTED
    }
    return verdict
}
