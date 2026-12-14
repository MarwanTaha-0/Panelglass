package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.PrefetchVerdict

/**
 * Why prepare-ahead is not preparing the pages below the screen, in the reader's own words.
 *
 * The feature has five gates in front of it and each one used to be a silent `return`: pages ahead at zero, a metered
 * connection with Wi-Fi only on, a site whose check has not run at this zoom yet, a site whose images cannot be fetched,
 * a site whose images disagreed with the screen. A reader with all of them shut looked exactly like a broken feature,
 * which is what it was reported as. [PREPARING] is the only answer that is not a reason.
 */
enum class PrefetchWhy {
    PREPARING, OFF_IN_SETTINGS, NETWORK, UNCHECKED, REJECTED, CANNOT_FETCH,
    START_TRANSLATION, CHECK_PENDING, READING_CHAPTER, NO_CHAPTER_IMAGES, NO_CURRENT_IMAGE,
    NO_PAGES_LEFT, WAITING_FOR_SCROLL, HIDDEN_FAILED, PAGE_FAILED, READY,
    /** Pages are queued for preparation and none of them has come back yet. Not the same as preparing one. */
    QUEUED,
    /** No work is pending and no prepared bubbles have been placed to announce. */
    IDLE,
}

/**
 * The one gate that is holding prepare-ahead back, in the order the reader passes them.
 *
 * Kept as a function of its inputs rather than read off the view model so the order is testable: the first gate that is
 * shut is the one he is told about, because that is the one he can do something about first.
 */
internal fun prefetchReason(
    pagesAhead: Int,
    networkAllowed: Boolean,
    verdict: PrefetchVerdict,
    cannotFetch: Boolean,
): PrefetchWhy = when {
    pagesAhead <= 0 -> PrefetchWhy.OFF_IN_SETTINGS
    !networkAllowed -> PrefetchWhy.NETWORK
    // Nothing to fetch is its own answer, and a different thing to him than a site whose images disagreed.
    cannotFetch -> PrefetchWhy.CANNOT_FETCH
    verdict == PrefetchVerdict.REJECTED -> PrefetchWhy.REJECTED
    verdict == PrefetchVerdict.UNCHECKED -> PrefetchWhy.UNCHECKED
    else -> PrefetchWhy.PREPARING
}
