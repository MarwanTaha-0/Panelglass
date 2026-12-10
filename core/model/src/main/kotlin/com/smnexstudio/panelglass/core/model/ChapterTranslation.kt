package com.smnexstudio.panelglass.core.model

/**
 * What counts as a chapter already translated, in one place so the batch sheet's preselection and the row's
 * "إعادة الترجمة" chip cannot drift apart: every page has reached TRANSLATED.
 *
 * A page's stages accumulate, so a page that went on to be cleaned or reviewed still carries TRANSLATED and is counted
 * here; a chapter with no pages is not translated, because there is nothing in it that could have been.
 */
object ChapterTranslation {

    fun isTranslated(pages: List<StudioPage>): Boolean =
        pages.isNotEmpty() && pages.all { StudioStage.TRANSLATED in it.stages }

    /**
     * The indexes of [chapters] that are not translated yet: what a batch takes when nothing is ticked by hand. A
     * chapter the library does not hold at all is one of them - nothing in it has been translated.
     */
    fun untranslated(chapters: List<List<StudioPage>>): Set<Int> =
        chapters.indices.filterTo(mutableSetOf()) { !isTranslated(chapters[it]) }
}
