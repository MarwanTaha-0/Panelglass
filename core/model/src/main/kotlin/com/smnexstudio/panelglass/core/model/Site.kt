package com.smnexstudio.panelglass.core.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** A user-added comic site. Per-site overrides are nullable columns; null inherits the global default. */
@Serializable
@Entity(tableName = "sites")
data class Site(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val iconUrl: String? = null,
    val pinned: Boolean = false,
    val sortOrder: Int = 0,
    val sourceLang: Lang? = null,
    val targetLang: Lang? = null,
    /**
     * The engine this site would translate with, kept and deliberately **not applied**.
     *
     * The owner's call (2026-12-11) is that no site chooses its engine, so `Settings.resolve` ignores this and
     * [Settings.readerEngineId] is what runs. It is not dead code to delete and not a bug to wire up: no screen sets it,
     * the only way a site carries one is a backup restored from an older build, and that file keeps carrying it. Making
     * it do something again is the owner's decision, not a tidy-up.
     */
    val engineId: EngineId? = null,
    val adBlockEnabled: Boolean = true,
    /**
     * Whether the boxes this site draws are hidden. Null follows Settings' default, which is what a site that never
     * had it changed gets: this one starts hidden and is turned off site by site, so a site with no opinion must not
     * be frozen to the default of the day it was added.
     */
    val hideAdBoxes: Boolean? = null,
    // Read by the reader, but only a restored backup can set it: no screen offers it. Kept for the setting it is for.
    val autoTranslate: Boolean = false,
) {
    val host: String get() = hostOf(url)

    companion object {
        fun hostOf(url: String): String {
            val noScheme = url.substringAfter("://", url)
            return noScheme.substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
                .removePrefix("www.")
        }

        /**
         * The saved site that owns [url]. Several sites can share a host (two series on one reader), so the host alone
         * does not decide: the site whose saved path is the longest prefix of the page's path wins (`/manga/a/` owns
         * `/manga/a/chapter-39/`). A page under none of them goes to the most general site on that host.
         */
        fun bestMatch(sites: List<Site>, url: String): Site? {
            val host = hostOf(url)
            if (host.isEmpty()) return null
            val onHost = sites.filter { host == it.host || host.endsWith("." + it.host) }
            if (onHost.isEmpty()) return null
            val path = dirOf(url)
            val owners = onHost.filter { path.startsWith(dirOf(it.url)) }
            return if (owners.isNotEmpty()) {
                owners.maxWith(compareBy<Site>({ dirOf(it.url).length }, { it.host.length }, { it.pinned }, { -it.id }))
            } else {
                onHost.maxWith(compareBy<Site>({ it.host.length }, { -dirOf(it.url).length }, { it.pinned }, { -it.id }))
            }
        }

        /** The URL's path without query or fragment, always ending in `/`, so prefixes match whole segments. */
        internal fun dirOf(url: String): String {
            val noScheme = url.substringAfter("://", url)
            val p = "/" + noScheme.substringAfter('/', "").substringBefore('?').substringBefore('#')
            return if (p.endsWith("/")) p else "$p/"
        }

        /**
         * The glossary and notes scope for a reader page: the saved [site] that owns it, by its own host and path (a
         * site saved as one series, `/manga/a/`, keeps its names apart from `/manga/b/`), else [seriesKeyOf].
         */
        fun seriesKeyFor(site: Site?, url: String): String = if (site == null) seriesKeyOf(url) else seriesKeyFor(site)

        /**
         * The scope a saved [site]'s glossary and notes are filed under: its host and its saved path. This is the key a
         * delete has to name, so it is worked out here rather than at the call sites that write those rows.
         */
        fun seriesKeyFor(site: Site): String = site.host + dirOf(site.url).trimEnd('/')

        /** host + first path segment; used to scope glossaries and reading context. */
        fun seriesKeyOf(url: String): String {
            val noScheme = url.substringAfter("://", url)
            val host = hostOf(url)
            val path = noScheme.substringAfter('/', "").substringBefore('?').substringBefore('#')
            val first = path.split('/').firstOrNull { it.isNotBlank() } ?: ""
            return if (first.isEmpty()) host else "$host/$first"
        }
    }
}

@Entity(tableName = "sfx_cache")
data class SfxCacheEntry(
    @PrimaryKey val key: String,
    val translated: String,
    /**
     * When this translation was cached.
     *
     * The cache is written by the app alone, so it has to keep its own bound: a row older than a month goes, and the
     * table keeps the newest few thousand. Without a time there is no age to measure, which is why the column exists.
     */
    val at: Long = 0,
) {
    companion object {
        fun keyOf(normalized: String, src: Lang, tgt: Lang) = "$normalized|${src.code}|${tgt.code}"
    }
}

/**
 * One sound-effect translation the cache holds for one chapter, written down when it is made.
 *
 * The cache's key is the text plus the two languages, so it cannot be worked out again from a chapter that is about to
 * be deleted: the bubble's text may have been edited since, and the text the engine read need never have been saved
 * anywhere. The key is recorded here as it is written, and the row goes with the chapter.
 */
@Entity(tableName = "sfx_key_chapter", primaryKeys = ["key", "chapterId"], indices = [Index("chapterId")])
data class SfxKeyChapter(val key: String, val chapterId: Long)

/**
 * A name or term always rendered the same way in one series. A character's entry may carry the [pronoun] the source
 * language leaves out (Japanese and Korean drop the subject), which the AI engines are told.
 *
 * One row per series and term, held by the table itself: a series has one rendering of a name, and a second write of the
 * same source has to replace the first rather than sit beside it. Without the index, `upsert`'s REPLACE had nothing to
 * conflict with, and every entry written with id 0 ("remember this effect") added a row of its own.
 */
@Entity(tableName = "glossary", indices = [Index(value = ["seriesKey", "source"], unique = true)])
data class GlossaryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val seriesKey: String,
    val source: String,
    val target: String,
    val pronoun: Pronoun? = null,
    /**
     * True for a term the app found in the series' own finished translations ([AutoGlossary]); false for one he wrote.
     * An automatic term is his to edit and to delete, and the app's next build never writes over a term he wrote.
     */
    @ColumnInfo(defaultValue = "0") val auto: Boolean = false,
    /**
     * A rendering the app proposed for a term he already has: the row keeps his own [target], and this is the other
     * reading it found, offered rather than applied. Null when there is nothing to propose.
     */
    val suggestion: String? = null,
    /**
     * How many builds in a row have read a chapter that contradicts [pronoun], when the app decided that pronoun itself.
     *
     * A single contradicting answer is a model answering a question it was not sure about, and the row used to be
     * rewritten on the first one. Two builds have to agree before the stored answer goes; a build that agrees again puts
     * this back to zero. A pronoun he set by hand is never counted here: his row is his, and no build touches it.
     */
    @ColumnInfo(defaultValue = "0") val pronounDissent: Int = 0,
    /**
     * The gender those builds answered, when it is not the one stored.
     *
     * The count alone could not tell two builds that agreed from two that disagreed differently: a build saying SHE and
     * the next saying THEY both counted, and the stored HE became THEY on the second. The count is only a count of the
     * same answer, so the answer is kept beside it, and a different one starts the count again at one.
     */
    val pronounDissentValue: Pronoun? = null,
    /**
     * How many builds in a row have read a different rendering for this row's [target], and which one they read.
     *
     * The app wrote the translation the row has, and the first build that reads another one is not the series changing
     * its word: a rendering has to come back [AutoGlossary.TARGET_CORROBORATION] times before it replaces what is stored.
     * The count is kept with the row so it adds up across builds, and a build that reads the stored rendering again
     * forgets it. Only the app's own rows are ever counted here.
     */
    @ColumnInfo(defaultValue = "0") val targetDissent: Int = 0,
    /** The rendering those builds read, when it is not the one stored: the count only counts the same answer. */
    val targetDissentValue: String? = null,
    /**
     * The chapters the rendering being counted ([targetDissentValue]) has already been counted in, by chapter key.
     *
     * A key is the chapter the reader would name - its printed number, or its title when it has none
     * ([Chapter.glossaryKey]) - and not the row id: a chapter deleted and imported again gets a new id, and the same
     * chapter would count a second time.
     *
     * A build that reads that rendering in a chapter that is not here is new evidence. The same chapter read again is
     * not: the pairs a build reads are the newest lines of the series, so a chapter stays in that window for a while, and
     * four builds over it are one chapter's phrasing read four times. The list belongs to the candidate rendering and not
     * to the row - a chapter that counted towards one rendering is not spent for the next one - so a different rendering
     * starts its own list, and the stored rendering coming back takes the candidate and its list away.
     *
     * An empty list is a row that has recorded nothing yet, and the build that reads it next is the baseline: it records
     * the chapters it finds and counts nothing. That is a row the app has just written - the term came back after he
     * deleted the one before it, and nothing of that row survives the delete - and a row from before the column existed,
     * which carries [AutoGlossary.NEVER_RECORDED] and records the same way.
     */
    @ColumnInfo(defaultValue = "'-1'") val seenChapters: List<String> = emptyList(),
    /**
     * True for an automatic term a build did not find, which is kept rather than deleted.
     *
     * A term leaves the glossary when the series has stopped saying it, and that takes more than one reply missing it:
     * a reply that came back malformed, or one read over a window that moved, would otherwise erase a term - and the
     * pronoun and the count it carries - in one build. An uncertain row is not sent to the engine until a build finds it
     * again.
     */
    @ColumnInfo(defaultValue = "0") val uncertain: Boolean = false,
) {
    /**
     * This entry as his own, with [rendering] as the translation he chose.
     *
     * A row he edited is his: nothing is counting towards replacing it, and no chapter is recorded against a candidate
     * that is gone. An old candidate left standing would come back over his decision the moment its count filled.
     */
    fun asHisOwn(rendering: String = target): GlossaryEntry = copy(
        target = rendering,
        auto = false,
        suggestion = null,
        targetDissent = 0,
        targetDissentValue = null,
        seenChapters = emptyList(),
    )

    /** This entry with both sides trimmed and cut to [MAX_CHARS]. */
    fun capped(): GlossaryEntry = copy(
        source = source.trim().take(MAX_CHARS),
        target = target.trim().take(MAX_CHARS),
        suggestion = suggestion?.trim()?.take(MAX_CHARS)?.ifEmpty { null },
    )

    companion object {
        /**
         * Longest source or rendering, in characters. Every term goes into every prompt of its series: a name or a
         * phrase is well under this, and a pasted paragraph would crowd out the on-device models' 4096-token budget
         * and raise a cloud engine's bill on every call.
         */
        const val MAX_CHARS = 60

        /**
         * The scope the Studio files one series' remembered effects under: `studio/<mangaId>`.
         *
         * Named here, below the Studio, because what has to delete those rows is not in the Studio: a backup, and the
         * series' own delete, both work from this key without the feature module being able to hand them one.
         */
        const val STUDIO_PREFIX = "studio/"

        fun studioKey(mangaId: Long) = "$STUDIO_PREFIX$mangaId"
    }
}

/** How a character is referred to. [prompt] is the engines' wording (English, as every prompt is). */
enum class Pronoun(val prompt: String) {
    HE("male, he/him"),
    SHE("female, she/her"),
    THEY("they/them, no gendered forms"),
}

/**
 * One line of a finished chapter, kept for the series' automatic glossary.
 *
 * A saved chapter is written out and its working copy - pages and bubbles - is deleted, so the text the app translated
 * would be gone before anything could read it back. Each finished chapter files its own pairs here first, under the
 * series, and the build reads this instead of the live chapter: [chapterId] is what keeps one chapter from being filed
 * twice, and what counts the chapters the series has translated.
 */
@Entity(tableName = "series_line", indices = [Index("seriesKey"), Index("chapterId")])
data class SeriesLine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val seriesKey: String,
    val chapterId: Long,
    val source: String,
    val target: String,
    val at: Long = 0,
)

/**
 * When the app last built a series' automatic glossary, and how many of its chapters had translated pages then.
 *
 * The record is what keeps the build from running again for the same chapters: a series that has not gained a
 * translated chapter since is not asked a second time, and the run log says when it last looked.
 */
@Entity(tableName = "series_glossary_build")
data class SeriesGlossaryBuild(
    @PrimaryKey val seriesKey: String,
    val chapters: Int,
    val at: Long,
)

/** The user's free-text notes for one series (who is who, tone), sent to the AI engines with the glossary. */
@Entity(tableName = "series_notes")
data class SeriesNotes(
    @PrimaryKey val seriesKey: String,
    val notes: String,
)

/**
 * What the AI engines are told beyond the glossary: the characters' pronouns, then the series' notes, then the
 * notes from Settings that apply everywhere. Each part is capped at [MAX_CHARS]: the on-device models share a
 * 4096-token cache between prompt and reply.
 */
object TranslationNotes {
    const val MAX_CHARS = 500

    /**
     * Settings' notes until the user writes their own (docs/TRANSLATION_QUALITY.md › Translation notes). Notes the user
     * cleared stay empty: only a value never saved, or one this app itself wrote as a default, reads as this.
     */
    const val DEFAULT = "Translate comic dialogue as a native reader expects it. For Arabic: plain Modern Standard Arabic " +
        "only, never Egyptian or Gulf dialect (no عايز، كده، أوي، علشان، الحين، ليش، وش، أبغى). Keep meaning, tone, " +
        "formality and profanity; add nothing, omit nothing. Fix clear OCR errors only. Gender: follow the glossary and " +
        "context; if unknown, use masculine; never switch a character's gender. Names: glossary rendering, else " +
        "transliterate consistently. Keep lines short enough for their bubbles."

    /**
     * The default that shipped before [DEFAULT]: the same instruction without the sentence that told the model to infer
     * each speaker's gender from the art, with the agreement clause kept in its place. Marwan wrote [DEFAULT] himself
     * and approved it, so this one is retired the same way: a phone that stored it reads as the current default.
     */
    const val AGREEMENT_DEFAULT =
        "Translate each line into the target language as a native would say it. When the target is Arabic, use " +
            "plain Modern Standard Arabic, never dialect or stiff classical. Add nothing; omit nothing. Keep verbs and " +
            "adjectives agreeing. Keep names as written. Preserve formality, voice and profanity; never soften. Match the " +
            "original line breaks; keep lines short for a bubble. Keep sound effects natural. Output only the translation, " +
            "no notes or labels."

    /**
     * The default that shipped before [AGREEMENT_DEFAULT]: the same text with the sentence that told the model to infer
     * each speaker's gender from the art, which Marwan asked to remove. Kept so a phone that stored it reads as the
     * current default instead of keeping that sentence for good.
     */
    const val GENDER_FROM_ART_DEFAULT =
        "Translate each line into the target language as a native would say it. When the target is Arabic, use " +
            "plain Modern Standard Arabic, never dialect or stiff classical. Add nothing; omit nothing. Infer each " +
            "speaker's gender from the art; keep verbs and adjectives agreeing. Keep names as written. Preserve " +
            "formality, voice and profanity; never soften. Match the original line breaks; keep lines short for a " +
            "bubble. Keep sound effects natural. Output only the translation, no notes or labels."

    /**
     * The default that shipped before [AGREEMENT_DEFAULT], kept only so a phone that stored it can be moved on.
     *
     * A build that saved the old text as a value would otherwise leave him reading the old instructions for good: the
     * default is only what a value never saved reads as, and his is saved.
     */
    const val PREVIOUS_DEFAULT = "Translate each line into the target language as a native would say it. Add nothing; omit " +
        "nothing. Infer each speaker's gender from the art and keep it fixed; verbs and adjectives must agree. Keep names " +
        "exactly as written, spelled consistently. Preserve each character's formality and voice. Keep profanity and " +
        "harsh tone; never soften. Match the original line breaks; keep lines short enough for a speech bubble. Keep " +
        "sound effects natural. Output only the translation: no notes, brackets or labels."

    /** The English-only default that shipped before [PREVIOUS_DEFAULT], kept for the same reason. */
    const val EARLIER_DEFAULT = "Natural, casual English dialogue. Keep honorifics (-san, -sama, senpai).\n" +
        "Never add a pronoun or object that isn't in the original; if the subject is unclear, rephrase without one.\n" +
        "Short lines that fit a speech bubble."

    /**
     * Every text this app itself wrote as its default before [DEFAULT]. A phone that stored one is moved to [DEFAULT] on
     * the next read; anything else is his own note, kept exactly as he wrote it, including one he emptied.
     *
     * A set and not one value: a phone that never opened this setting still holds an older default, and matching only the
     * latest previous one would read that older text as his and keep it for good.
     */
    val RETIRED_DEFAULTS = setOf(AGREEMENT_DEFAULT, GENDER_FROM_ART_DEFAULT, PREVIOUS_DEFAULT, EARLIER_DEFAULT)

    /**
     * What [saved] should read as: [DEFAULT] when nothing was saved, [DEFAULT] when what was saved is one of the texts
     * this app wrote itself, and otherwise exactly what he wrote.
     */
    fun current(saved: String?): String =
        if (saved == null || saved in RETIRED_DEFAULTS) DEFAULT else saved

    fun compose(entries: List<GlossaryEntry>, series: String, global: String): String {
        val characters = entries.filter { it.pronoun != null && it.source.isNotBlank() }.joinToString("\n") { e ->
            val name = e.target.trim().ifEmpty { e.source.trim() }
            val alias = if (e.target.isNotBlank() && e.target.trim() != e.source.trim()) " (${e.source.trim()})" else ""
            "- $name$alias: ${e.pronoun!!.prompt}"
        }
        return listOf(
            if (characters.isEmpty()) "" else "Characters:\n$characters",
            series.trim().take(MAX_CHARS),
            global.trim().take(MAX_CHARS),
        ).filter { it.isNotEmpty() }.joinToString("\n")
    }
}

@Entity(tableName = "history")
data class HistoryEntry(
    @PrimaryKey val url: String,
    val title: String,
    val host: String,
    val visitedAt: Long,
)
