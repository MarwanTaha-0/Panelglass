package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineResolver
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one call a series' description costs, as the save needs it.
 *
 * A seam, like [ChapterWriter]: what a cancelled call does at the save is the save's own behaviour, and a test says so
 * without standing an engine up.
 */
fun interface SummarySource {
    suspend fun prepare(chapterId: Long, sourceChapter: String?, sourceSeries: String?): String?
}

/**
 * The series description, translated once.
 *
 * A description belongs to the series, so it is paid for once and reused by every chapter behind it: a long series used
 * to have no description at all, and the obvious fix - translate it in the save - would have bought the same paragraph
 * again on every chapter. This is the one call, made before a chapter is written, and only when the app's own output
 * does not already hold a translated one.
 *
 * It lives here rather than in the save because a save holds no engine, and rather than in the runner because the
 * runner's job is the queue. The save reuses what this leaves behind.
 */
@Singleton
class SummaryTranslator @Inject constructor(
    private val repo: StudioRepository,
    private val settings: SettingsRepository,
    private val resolver: EngineResolver,
    private val destination: SaveDestination,
    private val scan: MihonScan,
) : SummarySource {
    /**
     * The translated description this series has, translating it first when it has none; null when there is nothing to
     * translate, nowhere to keep it, or the engine could not be used.
     *
     * The description is read from the chapter being written and then from the series' own file in the source. Its
     * language is read from the text ([SummaryReuse.detectSource]), never from the series' setting: a description is
     * often written in English beside Korean pages, and telling the engine it is reading Korean is telling it something
     * false. The request is source-agnostic, so a chat model is asked for the target and nothing else.
     */
    override suspend fun prepare(chapterId: Long, sourceChapter: String?, sourceSeries: String?): String? {
        val chapter = repo.getChapter(chapterId) ?: return null
        val manga = repo.getManga(chapter.mangaId) ?: return null
        val lang = chapter.language ?: manga.tgtLang
        // A series being written into the language it is already in needs nothing at all.
        if (manga.srcLang == lang) return null
        val ok = destination.ready(settings.current().studioSaveTreeUri, settings.current().studioSaveFormat)
            as? SaveDestination.Ready.Ok ?: return null
        val source = sourceSummary(sourceChapter, sourceSeries) ?: return null
        // Already translated: reuse is the whole point, and it costs nothing.
        ok.save.translatedSummary(manga.title, lang, source)?.let { return it }
        val engine = when (val resolved = resolver.resolveSelected()) {
            is EngineResolution.Ready -> resolved.engine
            is EngineResolution.Failed -> return null
        }
        val request = TranslateRequest(
            items = listOf(RegionItem(0, SUMMARY_ID, RegionKind.FREE, source)),
            src = SummaryReuse.detectSource(source, manga.srcLang),
            tgt = lang,
            sourceAgnostic = true,
        )
        val translated = runCatching { engine.translate(request) }.getOrNull()
            ?.firstOrNull()?.text?.trim()?.takeIf { it.isNotBlank() }
            ?: return null
        // Left where the next chapter's save finds it, and only in a file the app wrote itself: a series file that is
        // not the app's is never touched, and the chapter's own file carries the description in the meantime.
        runCatching { ok.save.writeSummary(manga.title, translated) }
        return translated
    }

    /** The description to translate: the chapter's own first, then the series'. */
    private suspend fun sourceSummary(sourceChapter: String?, sourceSeries: String?): String? {
        sourceChapter?.let { runCatching { scan.chapterInfoXml(it) }.getOrNull() }
            ?.let { ComicInfo.parse(it).summary.trim() }?.takeIf { it.isNotBlank() }?.let { return it }
        sourceSeries?.let { runCatching { scan.seriesInfo(Uri.parse(it)) }.getOrNull() }
            ?.let { ComicInfo.parse(it).summary.trim() }?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    private companion object {
        /** One item, one id: the request is a description, not a page. */
        const val SUMMARY_ID = "summary"
    }
}
