package com.smnexstudio.panelglass.feature.studio.source

/**
 * What a batch would have to decide before it writes anything.
 *
 * The batch reads both sides first, the chapters it would take and the folder it would write into, and turns every
 * thing it cannot decide on its own into a question. Nothing is written until the questions are answered: a folder
 * this tool did not create is never replaced, a cover it did not write is never overwritten, and a chapter whose pages
 * disagree with the scan is never guessed at. The answers are the user's, so they are asked once, together, up front,
 * rather than discovered one at a time halfway through a run.
 */
object BatchPreflight {

    /** How many pages one chapter may hold before the batch asks, rather than starting a run that cannot finish. */
    const val PAGE_CAP = 400

    /** The series folder the batch would write into, as it is on disk now. [chapters] is everything it already holds. */
    data class Destination(
        val folderName: String,
        val chapters: List<ExistingChapter> = emptyList(),
        val hasNomedia: Boolean = false,
        val cover: CoverState = CoverState.NONE,
    )

    /** A chapter folder already in the destination. [ours] is true only when this tool wrote it in an earlier batch. */
    data class ExistingChapter(val name: String, val number: Float?, val ours: Boolean)

    /** What cover the destination holds: none, ours, the first page Mihon borrows when nothing was chosen, or one we did not write. */
    enum class CoverState { NONE, OURS, BORROWED_FIRST_PAGE, NOT_OURS }

    /** One thing that needs the user's word before the batch starts. Every one of them names what it found. */
    sealed interface Question {
        data class SeriesFolderAmbiguous(val candidates: List<String>) : Question
        data class CoverNotOurs(val folder: String) : Question
        data class ChapterExists(val number: Float?, val folder: String) : Question
        data class NumberUsedTwice(val number: Float, val names: List<String>) : Question
        data class ChapterWithoutNumber(val name: String) : Question
        data class ChapterUnreadable(val name: String, val format: ChapterFormat) : Question
        data class ChapterEmpty(val name: String) : Question
        data class ChapterTooLong(val name: String, val pages: Int) : Question
        data class TooManyChapters(val count: Int, val cap: Int) : Question

        /**
         * The save folder has no cover of ours, and the series has pictures to offer as one. It is a question and not a
         * policy because the cover is his: nothing is written unless he picks a picture, and the batch runs either way.
         */
        data class CoverChoice(val count: Int) : Question
    }

    /**
     * Where a batch writes when the save folder already holds a folder for the series: into that one, or into a new
     * folder beside it named [trans]. It is a question of its own rather than one of [Question] because it changes
     * nothing that is already on disk, and because it is asked every time: which folder the pages land in belongs to
     * this batch, so it is never a setting.
     *
     * [transChapters] is what a folder with the " trans" name already holds. When it holds anything, the second answer
     * is withdrawn rather than merged into: writing this batch on top of work that is already in the library is the
     * thing the sheet exists to prevent, and a folder is not a chapter, so the safe answer is to keep to the folder
     * that is already there and say so.
     */
    data class FolderChoice(val folder: String, val trans: String, val transChapters: Int?) {
        /** Whether the batch may write into the " trans" folder, or one with that name is already in the way. */
        val canChooseTrans: Boolean get() = transChapters == null
    }

    /** The folder choice a batch would ask about, or null when the series has no folder in the save folder yet. */
    fun folderChoice(destination: Destination?, transChapters: Int? = null): FolderChoice? =
        destination?.let { FolderChoice(it.folderName, transName(it.folderName), transChapters) }

    /**
     * What the batch can do about a question, so the sheet can offer the user a choice rather than a policy.
     *
     * [SAFE] means the batch may go ahead and nothing on disk is replaced: the question is there to be read, and the
     * risk it names (a slow chapter, a series folder that holds a cover we did not write and will not touch) is one
     * the user can accept. [SKIPPABLE] means that chapter is left out and the rest runs: its pages cannot be read, or
     * it would replace a chapter this tool did not write. [BLOCKING] means no default is safe, because the answer is a
     * folder only the user can choose.
     */
    enum class Handling { SAFE, SKIPPABLE, BLOCKING }

    fun handling(question: Question): Handling = when (question) {
        is Question.SeriesFolderAmbiguous -> Handling.BLOCKING
        is Question.ChapterExists -> Handling.SKIPPABLE
        is Question.ChapterUnreadable -> Handling.SKIPPABLE
        is Question.ChapterEmpty -> Handling.SKIPPABLE
        // These change nothing that is already on disk, and each names its own cost: a folder that will carry the same
        // number as another, a chapter with no number in its name, a chapter longer than the page cap, a batch longer
        // than the chapter cap, a cover we did not write and will not replace.
        is Question.NumberUsedTwice, is Question.ChapterWithoutNumber, is Question.ChapterTooLong,
        is Question.TooManyChapters, is Question.CoverNotOurs, is Question.CoverChoice,
        -> Handling.SAFE
    }

    /** The questions, in the order they should be shown; empty means the batch can start on its own. */
    data class Result(val questions: List<Question>) {
        val clean: Boolean get() = questions.isEmpty()

        /** No answer but the user's folder choice exists; nothing can start until it is made. */
        val blocking: Boolean get() = questions.any { handling(it) == Handling.BLOCKING }

        /** Whether leaving chapters out is what would let the rest run. */
        val hasSkippable: Boolean get() = questions.any { handling(it) == Handling.SKIPPABLE }

        /**
         * [chosen] without the chapters these questions say cannot be written: one whose pages cannot be read or that
         * has none, and one that would replace a chapter in the folder that this tool did not write.
         */
        fun withoutProblems(chosen: List<SourceChapter>): List<SourceChapter> = chosen.filterNot { chapter ->
            questions.any { question ->
                when (question) {
                    is Question.ChapterUnreadable -> question.name == chapter.name
                    is Question.ChapterEmpty -> question.name == chapter.name
                    is Question.ChapterExists -> question.number != null && question.number == chapter.number
                    else -> false
                }
            }
        }
    }

    /** The most chapters one batch will start with before it asks. */
    const val CHAPTER_CAP = 200

    /**
     * Every question the two sides raise. [chosen] are the chapters the sheet selected, in the order they would run;
     * [destination] is null when the series folder does not exist yet, which is the new-series path and asks nothing
     * about what is already there.
     */
    fun run(chosen: List<SourceChapter>, destination: Destination?, folderCandidates: List<String> = emptyList()): Result {
        val questions = ArrayList<Question>()
        if (folderCandidates.size > 1) questions += Question.SeriesFolderAmbiguous(folderCandidates)
        if (chosen.size > CHAPTER_CAP) questions += Question.TooManyChapters(chosen.size, CHAPTER_CAP)
        chosen.forEach { chapter ->
            if (chapter.pages == 0) questions += Question.ChapterEmpty(chapter.name)
            if (chapter.pages > PAGE_CAP) questions += Question.ChapterTooLong(chapter.name, chapter.pages)
            if (!chapter.readable) questions += Question.ChapterUnreadable(chapter.name, chapter.format)
            if (chapter.number == null) questions += Question.ChapterWithoutNumber(chapter.name)
        }
        chosen.groupBy { it.number }.forEach { (number, same) ->
            if (number != null && same.size > 1) questions += Question.NumberUsedTwice(number, same.map { it.name })
        }
        if (destination != null) {
            if (destination.cover == CoverState.NOT_OURS) questions += Question.CoverNotOurs(destination.folderName)
            // A chapter the folder already holds under the same number: our own output follows the sheet's choice, but
            // one we did not write is never replaced without being asked about first.
            chosen.mapNotNull { it.number }.distinct().forEach { number ->
                destination.chapters
                    .filter { !it.ours && it.number != null && it.number == number }
                    .forEach { questions += Question.ChapterExists(number, it.name) }
            }
        }
        return Result(questions)
    }

    /**
     * The folder name a batch writes into when it does not use the one that is already there: the series folder's own
     * name with " trans" appended, exactly, so it sits beside it in the library and Mihon reads it as its own series.
     */
    fun transName(folder: String): String = folder.trim() + " trans"

    /**
     * Whether a cover file is Mihon's borrowed first page rather than one the user chose. Mihon writes the first page
     * of the first chapter when a series has no cover, so a byte-identical copy is that fallback and not a choice.
     * Anything else cannot be told apart from a cover another tool wrote, and is asked about instead of assumed.
     */
    fun borrowedCover(coverBytes: ByteArray?, firstPageBytes: ByteArray?): Boolean =
        coverBytes != null && firstPageBytes != null && coverBytes.contentEquals(firstPageBytes)
}
