package com.smnexstudio.panelglass.core.data.repo

import androidx.room.withTransaction
import com.smnexstudio.panelglass.core.data.db.HISTORY_KEEP_MS
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.db.SFX_KEEP_MS
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.AutoGlossary
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.HistoryEntry
import com.smnexstudio.panelglass.core.model.SeriesNotes
import com.smnexstudio.panelglass.core.model.SfxCacheEntry
import com.smnexstudio.panelglass.core.model.SfxKeyChapter
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.model.TranslationNotes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SiteRepository @Inject constructor(
    private val db: PanelglassDb,
    /** The hosts the reader may move to by itself: a deleted site takes its host's standing answer with it. */
    private val allowedHosts: NavigationAllowList,
    /** Where a delete forgets the site's prepare-ahead verdicts; null only for a repository a test builds by hand. */
    private val settings: SettingsRepository? = null,
) {
    val sites: Flow<List<Site>> = db.sites().observeAll()

    suspend fun byId(id: Long): Site? = db.sites().byId(id)

    /** The site that owns [url] ([Site.bestMatch]: host, then the longest saved path), so per-site settings apply while browsing. */
    suspend fun forUrl(url: String): Site? = Site.bestMatch(db.sites().all(), url)

    suspend fun add(site: Site): Long {
        val order = db.sites().nextSortOrder()
        return db.sites().upsert(site.copy(sortOrder = order))
    }

    /**
     * Writes [site], and takes its glossary and its notes with it when the edit moved the series' scope.
     *
     * Both are filed under the site's host and path ([Site.seriesKeyFor]), which is what the reader looks them up by.
     * An address edited to another series - or another host - would leave them under a key nothing can reach again, and
     * the delete that comes later would look for them under the new key and miss them, so the edit would quietly cost
     * him every name and note he typed for that series. They move in the same transaction as the site: an edit cannot
     * leave the two apart, and a site whose scope did not move costs nothing.
     *
     * The host's standing "always allow" answer and its prepare-ahead verdicts are deliberately not moved with it. They
     * are answers about a host, and a site that moves to another host was never allowed there; the old host keeps its
     * answer only while another saved site still covers it, which [delete] already decides for the other direction.
     */
    suspend fun update(site: Site) {
        db.withTransaction {
            val before = db.sites().byId(site.id) ?: return@withTransaction db.sites().update(site)
            val from = Site.seriesKeyFor(before)
            val to = Site.seriesKeyFor(site)
            db.sites().update(site)
            if (from != to) {
                db.glossary().moveSeries(from, to)
                db.seriesNotes().move(from, to)
            }
        }
    }

    /**
     * Removes [site], and with it the memory that was scoped to it: its glossary, its notes, its prepare-ahead
     * verdicts, and the host's standing "always allow" when no saved site still covers that host.
     *
     * The glossary and the notes are filed under the site's own key, which nothing else can reach once the site is gone
     * - the reader would never show them again. A key another saved site still produces is kept, because those rows are
     * still that site's: two sites on one reader can be saved at the same host and path, and deleting one must not
     * empty the other's names. The bar that asks before a page moves the reader is the only guard there is, and a site
     * he threw away must not keep the answer he gave it. The prepare-ahead verdicts live in the settings rather than in
     * a table, keyed by the page's host, and a host another saved site still covers keeps them. The site's row and the
     * tables go in one transaction, so a delete leaves no half behind.
     */
    suspend fun delete(site: Site) {
        val key = Site.seriesKeyFor(site)
        val host = site.host
        val others = db.withTransaction {
            db.sites().delete(site)
            val rest = db.sites().all()
            if (rest.none { Site.seriesKeyFor(it) == key }) {
                db.glossary().deleteSeries(key)
                db.seriesNotes().delete(key)
            }
            rest
        }
        // The allow list is filed by [NavigationAllowList.siteOf], which drops a leading `www.`, so the same rule has to
        // decide whether another saved site still covers the host: deleting `example.com` while `www.example.com` is
        // still saved forgot the answer that site still needs, and the bar asked again on the next page.
        val site = NavigationAllowList.siteOf(host)
        val covered = others.any { other ->
            val saved = NavigationAllowList.siteOf(other.host)
            saved == site || site.endsWith("." + saved)
        }
        // Outside the transaction and inside NonCancellable: the row, the glossary and the notes are gone by now, so a
        // cancellation between them and these two lines left a deleted site whose host the reader still allowed, and
        // whose prepare-ahead verdicts outlived it. What is decided here is unchanged.
        withContext(NonCancellable) {
            if (!covered) allowedHosts.forget(host)
            if (!covered) settings?.forgetPrefetchVerdicts(host)
        }
    }

    suspend fun setPinned(site: Site, pinned: Boolean) = db.sites().update(site.copy(pinned = pinned))
}

@Singleton
class SfxCacheRepository @Inject constructor(private val db: PanelglassDb) {
    /** The clock [store] measures the cache's age against; tests set it. */
    internal var now: () -> Long = System::currentTimeMillis

    suspend fun lookup(keys: Collection<String>): Map<String, String> =
        if (keys.isEmpty()) emptyMap()
        else db.sfxCache().getAllSince(keys.toList(), now() - SFX_KEEP_MS).associate { it.key to it.translated }

    /**
     * Writes [entries] with the time they were cached, and applies the cache's limits in the same transaction: a row older
     * than a month goes, and the table keeps the newest [SFX_LIMIT]. The cache is written by the app alone, so nothing
     * outside it asks it to stop growing - it has to keep its own bound.
     */
    suspend fun store(entries: Map<String, String>) {
        if (entries.isEmpty()) return
        val at = now()
        db.sfxCache().put(entries.map { SfxCacheEntry(it.key, it.value, at) }, at)
    }

    /** Drops the cached translations of one chapter's text, when that chapter is deleted. */
    suspend fun forget(keys: Collection<String>) {
        if (keys.isNotEmpty()) db.sfxCache().deleteKeys(keys.toList())
    }

    /**
     * Writes down that [chapterId] put these keys in the cache.
     *
     * The cache's key is the text plus the two languages, so nothing can find these rows again once the chapter is
     * going: the text may be edited after the translation, and what the engine read need never have been saved. This is
     * the only record of what the chapter is responsible for, and it is written when the translation is made.
     */
    suspend fun record(chapterId: Long, keys: Collection<String>) {
        if (keys.isEmpty()) return
        db.sfxKeyChapter().put(keys.map { SfxKeyChapter(it, chapterId) })
    }

    /** How many rows the cache holds inside its month: what Settings shows, never a number the cache would not serve. */
    suspend fun count(): Int = db.sfxCache().countSince(now() - SFX_KEEP_MS)

    suspend fun clear() = db.sfxCache().clear()
}

/** A series' names and terms (each maybe with a character's pronoun) and the user's notes for it. */
@Singleton
class GlossaryRepository @Inject constructor(private val db: PanelglassDb) {
    fun observe(seriesKey: String): Flow<List<GlossaryEntry>> = db.glossary().observe(seriesKey)
    /** Every series' glossary counted together, as it changes. */
    fun observeSummary(): Flow<com.smnexstudio.panelglass.core.data.db.GlossarySummary> = db.glossary().observeSummary()
    // Read capped too: a term saved before GlossaryEntry.MAX_CHARS existed reaches the engines no longer than that.
    /**
     * The terms the engines are told, by source: a term a build has not found is left out until one finds it again.
     *
     * The row is kept rather than deleted, so its pronoun and its count survive a reply that came back malformed; it
     * simply does not ride on every page of the series while it waits.
     */
    suspend fun forSeries(seriesKey: String): Map<String, String> =
        entries(seriesKey).filter { !it.uncertain }.associate { it.source to it.target }
    suspend fun entries(seriesKey: String): List<GlossaryEntry> = db.glossary().forSeries(seriesKey).map { it.capped() }
    suspend fun upsert(entry: GlossaryEntry) = db.glossary().upsert(entry.capped())
    suspend fun delete(entry: GlossaryEntry) = db.glossary().delete(entry)

    /**
     * Writes what a glossary build decided ([com.smnexstudio.panelglass.core.model.AutoGlossary.plan]).
     *
     * The app's own terms this build found are written back, the ones it did not are marked uncertain, and a build over
     * the same chapters writes nothing at all. Nothing is deleted: a reply that came back malformed is not the series
     * dropping a term. A term he wrote is never written or marked by this, and the proposals on his rows are cleared
     * before the new ones are offered.
     */
    suspend fun applyPlan(seriesKey: String, plan: com.smnexstudio.panelglass.core.model.AutoGlossary.Plan) {
        db.withTransaction {
            db.glossary().clearSuggestions(seriesKey)
            for (entry in plan.add) db.glossary().upsert(entry.capped())
            // A term this build did not find is marked, not deleted: it leaves the prompt until a build finds it again,
            // and keeps its pronoun and its count while it waits.
            for (id in plan.uncertain) db.glossary().markUncertain(id)
            for (suggestion in plan.suggest) db.glossary().setSuggestion(suggestion.id, suggestion.target.take(GlossaryEntry.MAX_CHARS))
            // The table is bounded: a series whose replies keep failing would otherwise pile up rows no build stands
            // behind, and every one of them is a row the next build reads and the screen counts. Once the app's own rows
            // are over the ceiling, the ones no build has found go first, oldest first. A row of his is never touched.
            val auto = db.glossary().forSeries(seriesKey).filter { it.auto }
            if (auto.size > AutoGlossary.MAX_TERMS) {
                for (row in auto.filter { it.uncertain }.sortedBy { it.id }.take(auto.size - AutoGlossary.MAX_TERMS)) {
                    db.glossary().delete(row)
                }
            }
        }
    }

    /**
     * Takes the rendering the app proposed for a term he wrote: it becomes his, and the proposal goes.
     *
     * His row keeps its place and stays his own ([GlossaryEntry.auto] false), so the next build will not write over it;
     * only the rendering changes, which is the one press the sheet offers.
     */
    suspend fun takeSuggestion(seriesKey: String, entry: GlossaryEntry, offered: String) {
        val target = offered.trim().take(GlossaryEntry.MAX_CHARS)
        if (target.isEmpty()) return
        db.glossary().upsert(entry.copy(seriesKey = seriesKey, target = target, suggestion = null, auto = false).capped())
    }

    /** When this series' automatic glossary was last built, and how many translated chapters it had read by then. */
    suspend fun lastBuild(seriesKey: String): com.smnexstudio.panelglass.core.model.SeriesGlossaryBuild? =
        db.glossaryBuilds().get(seriesKey)

    suspend fun recordBuild(seriesKey: String, chapters: Int, at: Long) =
        db.glossaryBuilds().put(com.smnexstudio.panelglass.core.model.SeriesGlossaryBuild(seriesKey, chapters, at))

    fun observeNotes(seriesKey: String): Flow<String?> = db.seriesNotes().observe(seriesKey)
    suspend fun notes(seriesKey: String): String = db.seriesNotes().get(seriesKey).orEmpty()
    /** Blank notes remove the row. */
    suspend fun setNotes(seriesKey: String, notes: String) {
        val text = notes.trim().take(TranslationNotes.MAX_CHARS)
        if (text.isEmpty()) db.seriesNotes().delete(seriesKey) else db.seriesNotes().put(SeriesNotes(seriesKey, text))
    }
}

@Singleton
class HistoryRepository @Inject constructor(private val db: PanelglassDb) {
    /** The clock the history's month is measured against; tests set it. */
    internal var now: () -> Long = System::currentTimeMillis

    /**
     * The visits inside the history's month, newest first.
     *
     * The cut-off is worked out at every collection rather than once when this is built: the app is a singleton and can
     * outlive the month, and a number fixed at its start would go on serving rows the cap had already dropped.
     */
    val recent: Flow<List<HistoryEntry>> = flow { emitAll(db.history().observeRecent(now() - HISTORY_KEEP_MS)) }
    suspend fun record(url: String, title: String) {
        if (!url.startsWith("http")) return
        // The same clock the month is measured against on the way out: [put] works the age limit out from the visit's
        // own time, so a write that took the wall clock while the read took [now] disagreed about what a month is.
        db.history().put(HistoryEntry(url, title.ifBlank { Site.hostOf(url) }, Site.hostOf(url), now()))
    }
    suspend fun delete(entry: HistoryEntry) = db.history().delete(entry)
    suspend fun clear() = db.history().clear()

    /** How many visits the history holds inside its month: what Settings shows, never a number the cap would hide. */
    suspend fun count(): Int = db.history().countSince(now() - HISTORY_KEEP_MS)
}
