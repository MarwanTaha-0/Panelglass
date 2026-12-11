package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Prepares the pages below the one he is reading, so scrolling down finds a translated page instead of a spinner.
 *
 * The unit is the page image, not the viewport: he scrolls inside a chapter, so the queue works through the next images
 * in the same chapter, in document order, strictly one at a time. It never includes the page on screen, because that
 * page is being translated by the viewport path and its cache key must not be touched from here. Anything already in
 * the cache is skipped rather than translated again.
 *
 * The whole run is cancelled when he leaves the chapter or the site, and a new run always replaces the old one, so the
 * queue can never be working on a chapter he has moved away from.
 */
class PrepareAheadQueue(
    /** Whether this page identity is already translated and stored, in which case there is nothing to do for it. */
    private val cached: (String) -> Boolean,
    /**
     * Whether the queue may work now. Asked again for every page, because the connection can change while a chapter is
     * being read: a run that started on Wi-Fi stops where it is instead of finishing its list on mobile data.
     */
    private val allowed: () -> Boolean = { true },
    /** Translates one page identity and stores the result. Called one page at a time, in order. */
    private val translate: suspend (String) -> Unit,
) {
    private var chapter: String? = null
    private var job: Job? = null

    /**
     * The identities a run should work through: the pages after [current] in this chapter, up to [limit] of them, minus
     * anything already cached. An unknown [current], or [limit] of zero, means nothing to prepare.
     */
    fun pagesBelow(pages: List<String>, current: String?, limit: Int): List<String> {
        if (limit <= 0 || current == null) return emptyList()
        val at = pages.indexOf(current)
        if (at < 0) return emptyList()
        return pages.drop(at + 1).take(limit).filterNot(cached)
    }

    /**
     * Starts preparing the pages below [current]. Calling this for the same chapter replaces the run in progress, which
     * is what a scroll does: the queue re-aims at what is now below the screen instead of finishing pages he has passed.
     */
    fun start(scope: CoroutineScope, chapter: String, pages: List<String>, current: String?, limit: Int) {
        cancel()
        this.chapter = chapter
        val work = pagesBelow(pages, current, limit)
        if (work.isEmpty()) return
        job = scope.launch {
            for (identity in work) {
                ensureActive()
                // Per page, not once at the start: the phone can drop off Wi-Fi in the middle of a chapter, and the
                // pages he has not reached yet are the ones that would be paid for out of his mobile data.
                if (!allowed()) return@launch
                runCatching { translate(identity) }
            }
        }
    }

    /** Stops the run in progress, for leaving the chapter, leaving the site, or turning the setting off. */
    fun cancel() {
        job?.cancel()
        job = null
        chapter = null
    }

    // Unused in the app: only a test asks. Kept as the queue's own report of what it is working on.
    /** The chapter a run is preparing for, or null when nothing is running. */
    fun preparingFor(): String? = if (job?.isActive == true) chapter else null
}
