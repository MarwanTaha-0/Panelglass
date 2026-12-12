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

    /**
     * One answer a row can be given, and what it does to the folder. The row shows every one of them, so the choice is
     * the user's rather than a policy the sheet applied quietly.
     *
     * [Skip] is the answer that leaves the problem alone and runs the rest: Marwan asked for it on every row, because a
     * problem that cannot be fixed should not be able to stop a batch. [Bin] and [DeleteForever] are the only two that
     * remove something he already has, which is why neither is ever preselected and neither is ever recommended.
     */
    sealed interface Option {
        /** Leaves this chapter out and runs the rest. */
        data class Skip(val chapter: String) : Option
        /** Writes ours under a name of its own, so the folder he has stays exactly as it is. */
        data class CopyBeside(val chapter: String) : Option
        // Not offered today: the sheet draws the folder choice as its own control. Kept as the answer a row could carry.
        /** Writes into the series folder that is already there. */
        data class IntoExisting(val folder: String) : Option
        // Not offered today: the sheet draws the folder choice as its own control. Kept as the answer a row could carry.
        /** Writes into a new folder beside it, named with " trans". */
        data class IntoTrans(val folder: String) : Option
        // Not offered today: wired() keeps it off the sheet until the folder side can carry it out.
        /** Leaves a cover this app did not write exactly as it is. */
        data class KeepCover(val folder: String) : Option
        // Not offered today: wired() keeps it off the sheet until the folder side can carry it out.
        /** Writes our cover beside his, without touching his. */
        data class CoverBeside(val folder: String) : Option
        /** Runs both chapters that carry the same number, the second one renamed. */
        data class RunBoth(val names: List<String>) : Option
        /** Runs only the first of the chapters that carry the same number. */
        data class RunFirst(val name: String) : Option
        /** Saves a chapter with no number under its own name. */
        data class KeepName(val chapter: String) : Option
        /**
         * Runs the chapter anyway: past the page cap when that is the row, and into the folder the save destination
         * already holds when the row is a chapter of that number. It is the only answer that lets a save replace a
         * folder this tool did not make, which is why it is never the recommended one.
         */
        data class RunAnyway(val chapter: String, val pages: Int) : Option
        /** Runs the first chapters up to the cap and leaves the rest out. */
        data class FirstChapters(val cap: Int) : Option
        // Not offered today: wired() keeps it off the sheet until a row can end the run on its own answer.
        /** Stops here: nothing is written, and he fixes the folder himself. */
        data object Stop : Option
        // Not offered today: a series folder that matches more than one is not a question the sheet can draw yet.
        /** One of the candidate series folders, when the name matches more than one. */
        data class Folder(val name: String) : Option
        // Not offered today: wired() keeps it off the sheet until a folder side has a bin to move into.
        /** Moves the file or folder into the app's bin, where it stays for fifteen days. */
        data class Bin(val target: String) : Option
        /** Deletes it for good. Never preselected, never recommended, and named by its exact path. */
        data class DeleteForever(val target: String) : Option
    }

    /**
     * The answers this question offers, the recommended one first, or empty when the row is answered by a control of its
     * own (the cover grid, which is a picture picker rather than a list of options).
     *
     * The two removing answers sit last on their row and are only offered where there is something of his to remove: a
     * chapter folder the folder already holds. A question about a chapter that cannot be read offers only [Option.Skip],
     * because there is nothing else honest to do with it.
     */
    fun options(question: Question): List<Option> = when (question) {
        is Question.SeriesFolderAmbiguous -> question.candidates.map { Option.Folder(it) }
        is Question.ChapterExists -> listOf(
            Option.Skip(question.folder),
            Option.CopyBeside(question.folder),
            // Running it anyway is what the sheet offered for every chapter at once before the rows could answer for
            // themselves. The folder it is about is named on the row, so the answer stays where the decision is.
            Option.RunAnyway(question.folder, 0),
            Option.Bin(question.folder),
            Option.DeleteForever(question.folder),
        )
        is Question.NumberUsedTwice -> listOf(
            Option.RunBoth(question.names),
            Option.RunFirst(question.names.firstOrNull().orEmpty()),
        )
        is Question.ChapterWithoutNumber -> listOf(Option.KeepName(question.name), Option.Skip(question.name))
        is Question.ChapterTooLong -> listOf(Option.RunAnyway(question.name, question.pages), Option.Skip(question.name))
        is Question.TooManyChapters -> listOf(Option.FirstChapters(question.cap), Option.Stop)
        is Question.CoverNotOurs -> listOf(Option.KeepCover(question.folder), Option.CoverBeside(question.folder))
        is Question.ChapterUnreadable -> listOf(Option.Skip(question.name))
        is Question.ChapterEmpty -> listOf(Option.Skip(question.name))
        // The cover is the grid above this row: the six pictures, or "No cover", are the answers.
        is Question.CoverChoice -> emptyList()
    }

    /** The answer that runs the batch without asking again, or null when the row has to be answered by a person. */
    fun recommended(question: Question): Option? = when (question) {
        is Question.CoverChoice -> null
        // Only what the sheet can actually offer: an answer nobody can pick used to be pre-selected here, so a blocking
        // question could point at it and leave Start disabled with nothing to choose.
        else -> options(question).firstOrNull { wired(it) && it !is Option.DeleteForever }
    }

    /**
     * The chapters one batch runs once every row has its own answer.
     *
     * [answers] is one answer per question, in the order of [questions], and null where a row answers through a control
     * of its own (the cover grid). A row that was given no answer falls back to the one it recommends, so a batch never
     * starts on an answer nobody gave, and a row that recommends nothing changes nothing here.
     *
     * Only the answers that decide which chapters run are applied: leaving one out, keeping one of two that share a
     * number, and starting with the first chapters up to the cap. An answer that removes a folder of his is recorded
     * rather than carried out, so the removal happens once, on disk, where a failure can still stop the run. Every
     * other answer is about where or how the run writes, which the runner is given separately, so this stays the one
     * place that says what runs.
     */
    /** A Start control is actionable only if the exact answers leave a chapter to run. */
    fun canStart(questions: List<Question>, answers: Map<Int, Option?>, chosen: List<SourceChapter>): Boolean =
        !Result(questions).blocking && plan(questions, questions.indices.map { answers[it] }, chosen).chapters.isNotEmpty()

    fun plan(questions: List<Question>, answers: List<Option?>, chosen: List<SourceChapter>): Plan {
        var run = chosen
        var cap: Int? = null
        var beside = emptyList<String>()
        var delete = emptyList<String>()
        var replace = emptyList<String>()
        questions.forEachIndexed { index, question ->
            val answer = answers.getOrNull(index) ?: recommended(question) ?: return@forEachIndexed
            when (answer) {
                // A chapter the folder already holds is left out by its number: that answer names the folder that is
                // there, and the chapter to drop is the one the sheet selected carrying the same number.
                is Option.Skip -> {
                    run = if (question is Question.ChapterExists) {
                        run.filterNot { it.number != null && it.number == question.number }
                    } else {
                        run.filterNot { it.name == answer.chapter }
                    }
                }
                // Two chapters carry the same number and he kept one: the answer names the one to keep.
                is Option.RunFirst -> {
                    if (question is Question.NumberUsedTwice) {
                        run = run.filterNot { it.number == question.number && it.name != answer.name }
                    }
                }
                // His chapter stays as it is and ours is written under a name of its own next to it. The answer names
                // the folder it found in the save destination; the run names the chapter by the name its source gave
                // it, and the number is what ties the two together.
                is Option.CopyBeside -> {
                    sourceOf(question, chosen)?.let { beside = beside + it }
                }
                // "Run it anyway" is the one answer that lets this tool write into a folder it did not make, so it is
                // carried as a list of its own rather than left as the absence of an answer.
                is Option.RunAnyway -> {
                    sourceOf(question, chosen)?.let { replace = replace + it }
                }
                // His chapter goes, and ours takes its place: the row is not left out, because the chapter that was
                // in the way is exactly what this answer removes.
                is Option.DeleteForever -> {
                    delete = delete + answer.target
                }
                // The cap is applied last, after the rows above have taken chapters out: cutting first and then
                // dropping one would leave a batch shorter than the number of chapters he agreed to run.
                is Option.FirstChapters -> cap = answer.cap
                else -> Unit
            }
        }
        return Plan(cap?.let { run.take(it) } ?: run, beside, delete, replace)
    }

    /**
     * The chapter the sheet selected that a row about the save folder is about.
     *
     * The two sides name one chapter differently: a row names the folder it found in the save destination, because that
     * is the thing its answer changes, and the run names the chapter by the name its source gave it, because that is
     * the thing it can copy. The number is the one fact both carry, and it is what ties them together. Null when the
     * run holds no chapter with that number, which is a chapter another row already took out.
     */
    internal fun sourceOf(question: Question, chosen: List<SourceChapter>): String? = when (question) {
        is Question.ChapterExists -> question.number?.let { number -> chosen.firstOrNull { it.number == number }?.name }
        else -> null
    }

    /**
     * What a batch runs once every row has its answer: the chapters, the ones written beside what is there, and the
     * folders in the save folder he answered with [Option.DeleteForever], which the run removes before it writes.
     *
     * [delete] is kept apart from the run rather than applied here because removing something from his library is not
     * a decision a list can carry out: it happens on disk, once, and a removal that fails stops the batch instead of
     * letting it write as if the folder were gone.
     *
     * [beside] and [replace] name chapters by the name their source gave them, not folders: that is the one name both
     * the run and the tree know. [replace] is the gate's "run it anyway" answer and nothing else, so a writer can hold
     * back a folder it did not make unless this list says the user asked for that one.
     */
    data class Plan(
        val chapters: List<SourceChapter>,
        val beside: List<String> = emptyList(),
        val delete: List<String> = emptyList(),
        val replace: List<String> = emptyList(),
    )

    /**
     * The name a chapter is written under when it is written beside one the folder already holds.
     *
     * The same word the series folder uses when a batch writes beside a series it did not write, so a library holding
     * both reads as one shape rather than two naming habits.
     */
    fun besideName(chapter: String): String = chapter.trim() + " trans"

    /**
     * Whether the sheet can offer this answer today.
     *
     * An answer is drawn only where the work behind it exists. The two answers that remove something, the two folder
     * answers and the cover-beside answer still need the folder side changed, so a row that has them carries only the
     * answers it can keep its word about. An answer that cannot work here is absent rather than shown and failing.
     */
    fun wired(option: Option): Boolean = when (option) {
        is Option.Skip, is Option.RunBoth, is Option.RunFirst, is Option.KeepName, is Option.RunAnyway,
        is Option.FirstChapters, is Option.CopyBeside, is Option.DeleteForever -> true
        is Option.Bin, is Option.IntoExisting, is Option.IntoTrans,
        is Option.KeepCover, is Option.CoverBeside, is Option.Folder -> false
        Option.Stop -> false
    }

    /** The questions, in the order they should be shown; empty means the batch can start on its own. */
    data class Result(val questions: List<Question>) {
        // Read by tests only: kept as the plain "nothing to ask" answer, which the sheet reads from the list itself.
        val clean: Boolean get() = questions.isEmpty()

        /** No answer but the user's folder choice exists; nothing can start until it is made. */
        val blocking: Boolean get() = questions.any { handling(it) == Handling.BLOCKING }

        // Read by tests only: kept as the question about leaving chapters out, which the sheet does not ask yet.
        /** Whether leaving chapters out is what would let the rest run. */
        val hasSkippable: Boolean get() = questions.any { handling(it) == Handling.SKIPPABLE }

        // Read by tests only: kept as the check on which chapters a list of questions says cannot be written.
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
