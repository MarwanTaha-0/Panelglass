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
    START_TRANSLATION, CHECK_PENDING, READING_CHAPTER,
    /**
     * The reader is reading the whole chapter for its text, or its page is off screen: prepare-ahead waits, and the bar
     * says why instead of leaving the last line standing.
     */
    SCANNING,
    NO_CHAPTER_IMAGES, NO_CURRENT_IMAGE,
    NO_PAGES_LEFT, HIDDEN_FAILED, PAGE_FAILED, READY,
    /** Pages are queued for preparation and none of them has come back yet. Not the same as preparing one. */
    QUEUED,
    /** No work is pending and no prepared bubbles have been placed to announce. */
    IDLE,
}

/**
 * Whether the bar offers `Check again` in this state.
 *
 * Every state where prepare-ahead is stopped by something that can be asked about again: a stored answer that said no
 * (a refusal, a site with no image to fetch, a hidden window that failed), a check that never ran, and a page that
 * could not be prepared. A state that is working, or one he set himself (off, Wi-Fi only), is not a question.
 */
internal fun offersCheckAgain(why: PrefetchWhy?): Boolean = when (why) {
    PrefetchWhy.REJECTED, PrefetchWhy.CANNOT_FETCH, PrefetchWhy.HIDDEN_FAILED,
    PrefetchWhy.UNCHECKED, PrefetchWhy.PAGE_FAILED,
    -> true
    else -> false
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

/**
 * The state a capture leaves when the reader is busy with something that is not preparing ahead.
 *
 * A whole-page scan, and a page that is off screen, both stop prepare-ahead before any page is looked at. They used to
 * write a phone-log line and leave the bar saying whatever it last said, so a reader reading the chapter looked like a
 * reader with prepare-ahead doing nothing. Null when neither is the case, which leaves the caller's own gates to decide.
 *
 * [onScreen] is the reader's own answer to whether the page is in front of him. The line says the chapter is being read
 * now, and a page that is off screen is not being read in front of anybody: said there, it claimed a scan of a screen he
 * had left. The wait is still a wait - the caller stops the plan either way - it is the claim that is constrained.
 */
internal fun prefetchWhyWhileBusy(scanRunning: Boolean, textHidden: Boolean, onScreen: Boolean): PrefetchWhy? =
    if (onScreen && (scanRunning || textHidden)) PrefetchWhy.SCANNING else null

/**
 * What a capture leaves: whether prepare-ahead waits it at all, and the line the bar is told when it does.
 *
 * [waits] and [why] are separate answers on purpose. The wait is the reader's, and it holds whether or not the page is on
 * screen - nothing is prepared for a page that is being scanned or has been left. The line is the bar's, and it is only
 * claimed while the page is on screen: a page he has left is not being read in front of him.
 */
internal class BusyGate(val waits: Boolean, val why: PrefetchWhy?)

internal fun busyGate(scanRunning: Boolean, textHidden: Boolean, onScreen: Boolean): BusyGate = BusyGate(
    waits = scanRunning || textHidden,
    why = prefetchWhyWhileBusy(scanRunning, textHidden, onScreen),
)

/**
 * The line a prepare-ahead plan leaves when it stopped before it could decide one.
 *
 * [PrefetchWhy.READING_CHAPTER] is written while the chapter's page list is being read, and every early return left it
 * there for the rest of the chapter: a reader with prepare-ahead off, a metered connection, a scroll that outran the plan.
 * The line is a report of the last thing that happened, so it says what stopped the plan rather than that it is still
 * reading.
 */
internal fun prefetchWhyAfterPlan(prepareAheadOn: Boolean, networkAllowed: Boolean): PrefetchWhy = when {
    !prepareAheadOn -> PrefetchWhy.OFF_IN_SETTINGS
    !networkAllowed -> PrefetchWhy.NETWORK
    else -> PrefetchWhy.IDLE
}

/**
 * The line under the bar after a check that did not pass, in the order the facts are about the site.
 *
 * [unmeasured] is [unmeasuredReason]: a fault of this second, and no answer about the site. The bar used to name one of
 * its own verdicts for it - a rate limit read as "this site was refused" - which told him the site could not prepare
 * ahead when nothing about the site had been measured. A check that could not run leaves the site unchecked, and `Check
 * again` is offered on it.
 */
internal fun prefetchWhyAfterCheck(reason: String, hidden: Boolean, unmeasured: String?): PrefetchWhy = when {
    unmeasured != null -> PrefetchWhy.UNCHECKED
    // Nothing was compared, so there is no verdict to name: the middle of the screen was not on the page image's text.
    reason == "centre-empty" -> PrefetchWhy.UNCHECKED
    hidden -> PrefetchWhy.HIDDEN_FAILED
    reason == "no-image" || reason == "fetch-failed" -> PrefetchWhy.CANNOT_FETCH
    else -> PrefetchWhy.REJECTED
}
