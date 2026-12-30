package com.smnexstudio.panelglass.feature.studio.glossary

import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.llm.LlmEngine
import com.smnexstudio.panelglass.core.model.AutoGlossary
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.core.model.SeriesLine
import com.smnexstudio.panelglass.core.model.TranslationContract
import javax.inject.Inject
import javax.inject.Singleton

/** How a glossary build ended, in the words the screen needs rather than a sentence it would have to parse. */
sealed interface GlossaryBuildResult {
    /** [added] terms written as automatic, [suggested] renderings offered on terms he wrote, from [chapters] chapters. */
    data class Built(val added: Int, val suggested: Int, val chapters: Int) : GlossaryBuildResult

    /** Nothing to do: too few translated chapters, no translated text yet, or nothing new since the last build. */
    data class Skipped(val chapters: Int) : GlossaryBuildResult

    /** The build could not ask: no AI engine selected, the series is gone, or the engine refused the call. */
    data class Failed(val reason: String) : GlossaryBuildResult
}

/**
 * The series' automatic glossary: the names and terms its own finished translations keep repeating, found by asking the
 * engine once over the pairs the app itself produced.
 *
 * It runs when he asks for it, and by itself once a series has [AutoGlossary.MIN_CHAPTERS] translated chapters and has
 * gained one since the last build - the record of that build ([GlossaryRepository.lastBuild]) is what keeps a series from being asked again
 * for the same chapters, so a library left alone costs nothing.
 *
 * What it may write is [AutoGlossary.plan]'s decision, not this class's: a term he wrote keeps his rendering, the other
 * reading is offered on his row, and nothing is written twice.
 */
@Singleton
class AutoGlossaryBuilder @Inject constructor(
    private val repo: StudioRepository,
    private val glossary: GlossaryRepository,
    private val registry: EngineRegistry,
    private val settings: SettingsRepository,
) {
    /**
     * Whether a build would have anything new to read: the series has [AutoGlossary.MIN_CHAPTERS] translated chapters and
     * more of them than the last build saw. The automatic run asks this first, so it never spends a call on a quiet
     * library.
     */
    suspend fun worthBuilding(mangaId: Long): Boolean {
        val chapters = repo.glossaryLineChapters(mangaId)
        if (!AutoGlossary.enoughChapters(chapters)) return false
        val last = glossary.lastBuild(GlossaryEntry.studioKey(mangaId)) ?: return true
        return chapters > last.chapters
    }

    /** Builds the series' automatic glossary. [automatic] is the run nobody asked for: it does not repeat a build. */
    suspend fun build(mangaId: Long, automatic: Boolean = false): GlossaryBuildResult {
        val manga = repo.getManga(mangaId) ?: return GlossaryBuildResult.Failed(GONE)
        // The chapters that filed their lines, not the ones still holding pages: a saved chapter's working copy is
        // deleted, and its lines are what the series has left to read.
        val chapters = repo.glossaryLineChapters(mangaId)
        if (!AutoGlossary.enoughChapters(chapters)) {
            if (!automatic) {
                RunLog.add("glossary: skipped, $chapters chapter(s) translated of ${AutoGlossary.MIN_CHAPTERS}")
            }
            return GlossaryBuildResult.Skipped(chapters)
        }
        val seriesKey = GlossaryEntry.studioKey(mangaId)
        val last = glossary.lastBuild(seriesKey)
        if (automatic && last != null && chapters <= last.chapters) {
            return GlossaryBuildResult.Skipped(chapters)
        }
        val filed = repo.glossaryLines(mangaId, AutoGlossary.MAX_PAIRS)
        val pairs = filed.map { it.source to it.target }
        // Which chapter each pair came from, so a term said three times in one chapter is not the series' word, and so
        // a rendering is only replaced by chapters that really say it.
        if (pairs.isEmpty()) return GlossaryBuildResult.Skipped(chapters)
        val chapterOf = chapterOfLines(filed, chapterKeys(repo, mangaId, filed))

        val engineId = settings.current().batchEngineId
        // A PLaMo Translate entry is a translation engine behind a chat endpoint: it refuses a system message, so it is
        // not asked to read a list of terms. The screen says which engine it needs rather than failing silently.
        val entry = settings.current().customKeyInUse()
        if (engineId == EngineId.CUSTOM && TranslationContract.known(entry?.model.orEmpty()) == TranslationContract.PLAMO_TRANSLATE) {
            return GlossaryBuildResult.Failed(NOT_A_CHAT_MODEL)
        }
        val engine = when (val resolved = registry.resolve(engineId)) {
            is EngineResolution.Ready -> resolved.engine as? LlmEngine
            is EngineResolution.Failed -> null
        } ?: return GlossaryBuildResult.Failed(NOT_A_CHAT_MODEL)

        val reply = runCatching { engine.askText(AutoGlossary.system(manga.tgtLang), AutoGlossary.payload(pairs)) }
            .getOrElse { e -> return GlossaryBuildResult.Failed(e.message ?: NOT_A_CHAT_MODEL) }
        val found = AutoGlossary.parse(reply)
        // The genders are a second request of their own, carrying the original lines and no translation beside them: the
        // translation is the app's own work, and a gender read out of it is the app's mistake read back as evidence. It
        // costs one more call per build, over the source half of the pairs this build already read - a build runs once
        // per finished chapter, so the series pays it once per chapter. A refusal here costs the build its genders and
        // not the build: the terms are still written, and the next build asks again.
        val genders = if (found.isEmpty()) {
            emptyMap()
        } else {
            runCatching {
                engine.askText(
                    AutoGlossary.genderSystem(),
                    AutoGlossary.genderPayload(found.map { it.source }, pairs.map { it.first }),
                )
            }.map(AutoGlossary::parseGenders).getOrDefault(emptyMap())
        }
        // A chapter finished since the last build is new original text, and the one thing that may overrule a gender
        // this series already settled on. A build over the same chapters re-reads the same lines and changes nothing.
        val plan = AutoGlossary.plan(
            seriesKey, glossary.entries(seriesKey), found, pairs,
            linesRead = pairs.size,
            fresh = last == null || chapters > last.chapters,
            genders = genders,
            chapterOf = chapterOf,
            // The series' own target: a rendering outside its script is not a translation of this series at all.
            tgt = manga.tgtLang,
        )
        if (!plan.isEmpty) glossary.applyPlan(seriesKey, plan)
        // The record is written even when the build found nothing: what it read is what the next run compares against.
        glossary.recordBuild(seriesKey, chapters, System.currentTimeMillis())
        RunLog.add(
            "glossary: ${plan.add.size} term(s) added, ${plan.suggest.size} suggested, " +
                "from ${found.size} found in $chapters chapter(s)",
        )
        return GlossaryBuildResult.Built(plan.add.size, plan.suggest.size, chapters)
    }

    companion object {
        /** The screen's word for a build that had nothing to ask: no chat model behind the Studio's engine. */
        const val NOT_A_CHAT_MODEL = "needs-a-chat-model"

        /** The series is gone (deleted between the press and the build). */
        const val GONE = "series-gone"
    }
}

/**
 * The key of every chapter the build's lines came from: the printed number, or the title when it has none.
 *
 * Read from the chapter rows rather than the lines, because a line knows only the chapter's id, and the id is not what
 * the reader would name: a chapter imported again gets a new one.
 */
internal suspend fun chapterKeys(repo: StudioRepository, mangaId: Long, filed: List<SeriesLine>): Map<Long, String> {
    val wanted = filed.mapTo(HashSet()) { it.chapterId }
    if (wanted.isEmpty()) return emptyMap()
    // One query for the series, not one per line: a build reads up to [AutoGlossary.MAX_PAIRS] lines, and a batch's
    // speed is watched - a chapter read per line would be hundreds of queries for one build.
    return repo.chaptersIn(mangaId).filter { it.id in wanted }.associate { it.id to it.glossaryKey() }
}

/**
 * Which chapter each of a build's lines came from, in the lines' own order, by chapter key.
 *
 * One entry per line, and the line's own chapter. A list that does not line up with the pairs is read as no chapter
 * information at all - [AutoGlossary.chaptersBacking] answers null and the count does not move - so a mapping that
 * dropped, doubled or reordered a line would stop every replacement rather than let one chapter's phrasing count as the
 * series'. Keeping the mapping in one place is what lets a test hold it.
 */
internal fun chapterOfLines(filed: List<SeriesLine>, keyOf: Map<Long, String>): List<String> =
    filed.map { keyOf[it.chapterId] ?: "chapter:" + it.chapterId }
