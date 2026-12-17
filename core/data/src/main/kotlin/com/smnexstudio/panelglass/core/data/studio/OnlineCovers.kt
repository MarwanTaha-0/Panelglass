package com.smnexstudio.panelglass.core.data.studio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Where a cover picture came from, kept with the pick so the screen can say it and offer to remove it. */
enum class CoverService { ANILIST, MANGADEX, KITSU, SHIKIMORI }

/**
 * One cover a catalogue offers for a series.
 *
 * [titles] holds every name the catalogue knows the series by, because the name in the folder is written by whoever
 * downloaded it: "Solo Leveling" in a folder is "Na Honjaman Level Up" in AniList's romaji, and a match on only one of
 * them would refuse to preselect a cover that is obviously right.
 */
data class OnlineCover(
    val titles: List<String>,
    val year: Int?,
    val service: CoverService,
    val catalogueId: String,
    val imageUrl: String,
    /**
     * Whether this picture is an anime's poster rather than a book's cover.
     *
     * He asked for the anime as well as the manga, because sometimes the anime's picture is the one he wants, and the two
     * are different pictures of the same series: the tile says which it is so the choice is not blind.
     */
    val anime: Boolean = false,
) {
    /**
     * What tells this cover from every other one on the grid: the catalogue and the entry, in that order.
     *
     * The entry number alone is not it. Each catalogue numbers its own entries, so AniList's 151807, Kitsu's 46231 and
     * Shikimori's 46231 are three unrelated series, and the chain asks all of them: two catalogues that happen to use
     * one number would otherwise share a tile's picture, share its chosen state and hand the wrong cover back on a tap.
     */
    val key: String get() = "$service:$catalogueId"

    /** What the tile says: the catalogue's own name, not the folder's. */
    val display: String get() = titles.firstOrNull().orEmpty()

    /**
     * The catalogue's other name for this same entry, when it lists one, for the line under the tile.
     *
     * It merges nothing: it is how the screen answers the question a person asks when two tiles look like one series,
     * by showing that this entry is known by a second name rather than by hiding either of them.
     */
    val alias: String? get() = titles.drop(1).firstOrNull { it.isNotBlank() && CoverSearch.normalise(it) != CoverSearch.normalise(display) }
}

/**
 * A picture a plain image search returned for the series name.
 *
 * It is not a cover and cannot become one by being shown: the search matched the words he typed into the folder name, not
 * the book, so the only true caption for it is that it came from a web search. It is the last thing the screen offers,
 * after every catalogue has had its turn, because a picture with no series attached to it must never win over one with.
 */
data class WebPicture(val imageUrl: String, val title: String?)

/**
 * What the catalogues said, and whether any of them was reached at all.
 *
 * [reached] is false only when every request failed, and the screen says so: a phone with no signal must not be told the
 * series does not exist, which is the one thing a cover search can get wrong about the world.
 */
data class CoverAnswer(val covers: List<OnlineCover>, val cataloguesAsked: Int, val cataloguesAnswered: Int) {
    val reached: Boolean get() = cataloguesAnswered > 0
}

/**
 * Reading the three catalogues' answers, and deciding which cover may be preselected.
 *
 * All three are read without a key and without an account, which is why they are these three: a cover is a nicety beside
 * the batch, not something that may cost the user a subscription. The parsing lives here rather than in the client so it
 * can be tested on the JVM against real response bodies, and so a change in any answer fails a test instead of a screen.
 */
object CoverSearch {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * How many AniList results one request asks for. The grid shows six and drops repeats after the pictures are seen, so
     * a handful of hits is not enough to fill it; AniList's own maximum is 50, and past a couple of dozen the extra
     * results are parsed and thrown away.
     */
    const val ANILIST_PAGE = 25

    /** Shikimori answers posters as paths on its own host, and this is the host they are completed with. */
    const val SHIKIMORI_HOST = "https://shikimori.one"

    /** The one picture Shikimori serves for an entry that has no poster of its own. */
    const val MISSING_POSTER = "/missing_original.jpg"

    /**
     * AniList answers a GraphQL POST. The page query is asked rather than the single-media one because one request can
     * then fill the grid, and the query is a constant with only the search term interpolated, escaped.
     *
     * The page is [ANILIST_PAGE] rather than a handful: the grid shows six, but repeats are dropped after the pictures are
     * seen, so the request has to bring enough candidates that six survive the drops. Anything past that is parsed and
     * thrown away, which is why this is not AniList's own maximum of 50.
     */
    fun anilistBody(seriesName: String, anime: Boolean = false): String =
        """{"query":"query(${'$'}s:String){Page(perPage:$ANILIST_PAGE){media(search:${'$'}s,type:${if (anime) "ANIME" else "MANGA"}){id title{romaji english} synonyms startDate{year} coverImage{large}}}}","variables":{"s":${quote(seriesName)}}}"""

    /** The search term as a JSON string literal, escaped rather than pasted: a folder may be called anything. */
    private fun quote(s: String): String = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }

    /**
     * A plain image search's answer: the pictures it matched, in its own order, as pictures and nothing more.
     *
     * Openverse is the service behind it because it answers without a key and without an account, which is the same rule
     * the three catalogues follow. Its answer names a creator and a licence rather than a series, which is exactly why
     * the screen may not present these as covers of this book.
     */
    fun parseImages(body: String): List<WebPicture> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val results = root["results"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return results.mapNotNull { element ->
            val o = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val url = o["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            WebPicture(url, title)
        }
    }

    /** AniList's page of results in its own order. An error body, a missing page and an empty page all read as none. */
    fun parseAniList(body: String, anime: Boolean = false): List<OnlineCover> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val page = root["data"]?.let { runCatching { it.jsonObject["Page"]?.jsonObject }.getOrNull() } ?: return emptyList()
        val media = page["media"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return media.mapNotNull { element ->
            val m = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val image = m["coverImage"]?.let { runCatching { it.jsonObject["large"]?.jsonPrimitive?.contentOrNull }.getOrNull() }
            if (image.isNullOrBlank()) return@mapNotNull null
            val titles = ArrayList<String>()
            m["title"]?.let { t ->
                val o = runCatching { t.jsonObject }.getOrNull()
                listOf("romaji", "english").forEach { key ->
                    o?.get(key)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(titles::add)
                }
            }
            m["synonyms"]?.let { s ->
                runCatching { s.jsonArray }.getOrNull()?.forEach { synonym ->
                    synonym.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }?.let(titles::add)
                }
            }
            if (titles.isEmpty()) return@mapNotNull null
            val id = m["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val year = m["startDate"]?.let { d -> runCatching { d.jsonObject["year"]?.jsonPrimitive?.intOrNull }.getOrNull() }
            OnlineCover(titles.distinct(), year, CoverService.ANILIST, id, image, anime)
        }
    }

    /**
     * MangaDex answers a list of manga with their cover attached as a relationship; the picture's address is built from
     * the manga's id and the file name, which is the only way that catalogue publishes it.
     */
    fun parseMangaDex(body: String): List<OnlineCover> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val data = root["data"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return data.mapNotNull { element ->
            val m = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = m["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val fileName = runCatching {
                m["relationships"]?.jsonArray?.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "cover_art" }
                    ?.jsonObject?.get("attributes")?.jsonObject?.get("fileName")?.jsonPrimitive?.contentOrNull
            }.getOrNull() ?: return@mapNotNull null
            val titles = ArrayList<String>()
            m["attributes"]?.let { a ->
                val attrs = runCatching { a.jsonObject }.getOrNull() ?: return@let
                attrs["title"]?.let { t ->
                    runCatching { t.jsonObject }.getOrNull()?.forEach { (_, v) ->
                        v.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }?.let(titles::add)
                    }
                }
                attrs["altTitles"]?.let { alt ->
                    runCatching { alt.jsonArray }.getOrNull()?.forEach { entry ->
                        runCatching { entry.jsonObject }.getOrNull()?.forEach { (_, v) ->
                            v.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }?.let(titles::add)
                        }
                    }
                }
            }
            if (titles.isEmpty()) return@mapNotNull null
            val year = m["attributes"]?.let { a -> runCatching { a.jsonObject["year"]?.jsonPrimitive?.intOrNull }.getOrNull() }
            OnlineCover(titles.distinct(), year, CoverService.MANGADEX, id, "https://uploads.mangadex.org/covers/$id/$fileName")
        }
    }

    /**
     * Kitsu answers JSON:API: titles in `titles`, a start date as text, and a poster under `posterImage`. Its `data: []`
     * is how it says it found nothing.
     */
    fun parseKitsu(body: String, anime: Boolean = false): List<OnlineCover> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val data = root["data"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return data.mapNotNull { element ->
            val m = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val attrs = m["attributes"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: return@mapNotNull null
            val image = attrs["posterImage"]?.let { p ->
                runCatching {
                    val o = p.jsonObject
                    (o["medium"] ?: o["original"] ?: o["large"])?.jsonPrimitive?.contentOrNull
                }.getOrNull()
            }
            if (image.isNullOrBlank()) return@mapNotNull null
            val titles = ArrayList<String>()
            attrs["canonicalTitle"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(titles::add)
            attrs["titles"]?.let { t ->
                runCatching { t.jsonObject }.getOrNull()?.forEach { (_, v) ->
                    v.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }?.let(titles::add)
                }
            }
            if (titles.isEmpty()) return@mapNotNull null
            val id = m["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val year = attrs["startDate"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
            OnlineCover(titles.distinct(), year, CoverService.KITSU, id, image, anime)
        }
    }

    /**
     * Shikimori answers a list of anime: an `id`, a `name`, a `russian` name, and a poster under `image.original`.
     *
     * Two things about that answer decide the code. The poster is a **path on Shikimori's own host**, not an address, so
     * it has to be completed before it can be fetched. And an entry with no poster answers with one shared placeholder
     * image, which would otherwise become a tile of the same grey picture for every such entry - it is not a cover.
     *
     * Its search is the loosest of the four catalogues: "Tomb Raider King" returns a different series that shares the
     * words. [looselyMatches] is what the caller keeps.
     */
    fun parseShikimori(body: String, host: String = SHIKIMORI_HOST): List<OnlineCover> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val data = when {
            root == null -> runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull()
            else -> root["data"]?.let { runCatching { it.jsonArray }.getOrNull() }
        } ?: return emptyList()
        return data.mapNotNull { element ->
            val m = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = m["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val path = m["image"]?.let { img -> runCatching { img.jsonObject["original"]?.jsonPrimitive?.contentOrNull }.getOrNull() }
            if (path.isNullOrBlank() || path.endsWith(MISSING_POSTER)) return@mapNotNull null
            val image = if (path.startsWith("https://")) path else host + path
            val titles = ArrayList<String>()
            m["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(titles::add)
            m["russian"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(titles::add)
            if (titles.isEmpty()) return@mapNotNull null
            OnlineCover(titles.distinct(), null, CoverService.SHIKIMORI, id, image, anime = true)
        }
    }

    /**
     * Whether a cover's own name is the series' name, allowing the catalogue to have written it inside a longer title.
     *
     * Only for the catalogues whose search is loose enough to answer with a different series; AniList and MangaDex
     * answer closely enough that the picture and the tile's caption are the check.
     */
    fun looselyMatches(seriesName: String, cover: OnlineCover): Boolean {
        val folder = normalise(seriesName)
        if (folder.length < 4) return false
        return cover.titles.any { title ->
            val own = normalise(title)
            own.isNotEmpty() && (own == folder || own.contains(folder))
        }
    }

    /**
     * The name two titles are compared by: lowercase, accents dropped, every run of punctuation or spacing turned into
     * one space, one leading article dropped. It is deliberately blunt, because the two sides are written by different
     * people: "Solo_Leveling (Manhwa)" and "solo leveling manhwa" have to be the same name for the comparison to be
     * worth anything.
     */
    fun normalise(name: String): String {
        val folded = Normalizer.normalize(name, Normalizer.Form.NFD).replace(ACCENT, "")
        val spaced = folded.lowercase().replace(NOT_WORD, " ").trim()
        return spaced.removePrefix("the ").removePrefix("a ").removePrefix("an ").trim()
    }

    /** Whether a cover's catalogue name is the folder's series name, by the rule above and nothing looser. */
    fun matches(seriesName: String, cover: OnlineCover): Boolean {
        val folder = normalise(seriesName)
        if (folder.isEmpty()) return false
        return cover.titles.any { normalise(it) == folder }
    }

    /**
     * The cover that may be preselected, or null.
     *
     * Only AniList's results are eligible, because only its ordering was checked: MangaDex returned the sequel as its
     * first hit for "Solo Leveling" and Kitsu returns the same series twice under two names. A name that matches is the
     * only evidence there is, so it decides; a single result is the one case a different name may still be preselected,
     * because there is nothing to choose between. A wrong default is worse than no default.
     */
    fun preselect(seriesName: String, results: List<OnlineCover>): OnlineCover? {
        val eligible = results.filter { it.service == CoverService.ANILIST }
        eligible.firstOrNull { matches(seriesName, it) }?.let { return it }
        return eligible.singleOrNull()
    }

    private val ACCENT = Regex("\\p{Mn}+")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
}

/**
 * The catalogues, asked in order and only as far as needed, without a key.
 *
 * The chain stops as soon as it has [TILES] covers: AniList almost always fills them in one request, so a screen opening
 * normally costs one request, and the next catalogue is asked only when the one before it left a gap. The answers are
 * kept per series for the life of the process, so going back to the screen and returning to it costs nothing.
 */
@Singleton
class OnlineCovers @Inject constructor() {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * One answer per series name, kept so a reopened screen does not ask again.
     *
     * Concurrent, because it is read and written on [Dispatchers.IO] by every search in the app: two screens opening at
     * once - a series' covers and the library's grid - write into it from two threads, and a plain [HashMap] resized
     * under two writers loses entries or hands back one series' answer for another's name.
     */
    private val remembered = ConcurrentHashMap<String, List<OnlineCover>>()

    /**
     * One print per picture address, kept for the life of the process.
     *
     * A second open of the same series, or "try again", asks for the same addresses again, and the print of a picture
     * never changes: eight bytes an address buys a comparison that needs no download at all.
     */
    private val prints = ConcurrentHashMap<String, CoverHash.Print>()

    /** The print of a picture, from the cache when it has been seen, otherwise computed from its bytes. */
    fun coverPrint(imageUrl: String, bytes: ByteArray): CoverHash.Print? =
        prints[imageUrl] ?: CoverHash.print(bytes)?.also { prints[imageUrl] = it }

    /** One catalogue in the chain: which one, where it is asked, and whether its answers are anime posters. */
    internal data class Step(val kind: Kind, val anime: Boolean, val url: String)

    internal enum class Kind { ANILIST, MANGADEX, KITSU, SHIKIMORI }

    /**
     * The chain the grid asks, in the order he set: AniList's manga, AniList's anime, MangaDex, Kitsu's manga, Kitsu's
     * anime, then Shikimori.
     *
     * The anime pass is second on purpose. It is one more request to a host the app already calls, and the whole reason he
     * wanted an anime source is that its picture is sometimes the one he prefers - behind three manga catalogues it would
     * run only when they came back short, which is rarely.
     */
    private val SOURCES = listOf(
        Step(Kind.ANILIST, anime = false, url = ANILIST),
        Step(Kind.ANILIST, anime = true, url = ANILIST),
        Step(Kind.MANGADEX, anime = false, url = MANGA_DEX),
        Step(Kind.KITSU, anime = false, url = KITSU),
        Step(Kind.KITSU, anime = true, url = KITSU_ANIME),
        Step(Kind.SHIKIMORI, anime = true, url = SHIKIMORI),
    )

    /** The covers the grid offers for a series, in the order it may show them. */
    suspend fun coversFor(seriesName: String, fresh: Boolean = false): CoverAnswer =
        chain(seriesName, SOURCES, fresh)

    /**
     * The same chain over the three manga catalogues, which is what the chain's own tests pin: which catalogue is asked,
     * in what order, and how many requests it costs is exactly what cannot be proven against a live service.
     */
    internal suspend fun coversFor(
        seriesName: String,
        anilistUrl: String,
        mangaDexUrl: String,
        kitsuUrl: String,
        fresh: Boolean = false,
    ): CoverAnswer = chain(
        seriesName,
        listOf(
            Step(Kind.ANILIST, anime = false, url = anilistUrl),
            Step(Kind.MANGADEX, anime = false, url = mangaDexUrl),
            Step(Kind.KITSU, anime = false, url = kitsuUrl),
        ),
        fresh,
    )

    /**
     * [fresh] asks the catalogues again instead of answering from what was remembered. The grid's "try again" needs it: a
     * button that re-shows the same short answer without asking anything cannot make the grid fuller.
     */
    internal suspend fun chain(seriesName: String, steps: List<Step>, fresh: Boolean = false): CoverAnswer =
        withContext(Dispatchers.IO) {
            if (!fresh) remembered[CoverSearch.normalise(seriesName)]?.let {
                return@withContext CoverAnswer(it, cataloguesAsked = 0, cataloguesAnswered = 1)
            }
            val kept = ArrayList<OnlineCover>()
            val spares = ArrayList<OnlineCover>()
            var asked = 0
            var answered = 0
            // A catalogue that throws answered nothing: an unreachable catalogue and a catalogue with no such series are
            // different answers, and the screen has to be able to tell them apart, so the count is kept rather than lost.
            suspend fun ask(step: Step): List<OnlineCover> {
                asked += 1
                val more = try {
                    when (step.kind) {
                        Kind.ANILIST -> anilist(seriesName, step.url, step.anime)
                        Kind.MANGADEX -> mangaDex(seriesName, step.url)
                        Kind.KITSU -> kitsu(seriesName, step.url, step.anime)
                        Kind.SHIKIMORI -> shikimori(seriesName, step.url)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return emptyList()
                }
                answered += 1
                return more
            }
            fun known(cover: OnlineCover) =
                kept.any { sameEntryOrAddress(it, cover) } || spares.any { sameEntryOrAddress(it, cover) }
            // Two from each catalogue, in his order, so one catalogue's generous answer cannot take the whole grid and the
            // anime pass is never starved by a manga catalogue that happened to return twenty hits.
            for (step in steps) {
                if (kept.size >= TILES) break
                kotlin.coroutines.coroutineContext.ensureActive()
                var taken = 0
                for (cover in ask(step)) {
                    if (known(cover)) continue
                    if (taken < PER_SOURCE && kept.size < TILES) {
                        kept += cover
                        taken++
                    } else if (spares.size < SPARES) {
                        spares += cover
                    }
                }
            }
            // The gap, filled from what the catalogues offered beyond their two.
            for (cover in spares) {
                if (kept.size >= TILES) break
                if (kept.none { sameEntryOrAddress(it, cover) }) kept += cover
            }
            val answer = kept
            // An answer is remembered when it is complete: enough candidates arrived to fill the grid even after repeats
            // are dropped, or every catalogue asked answered. An answer nobody gave is not remembered - one offline minute
            // must not read as "this series does not exist" - and neither is a short answer with a catalogue missing.
            if (answered > 0 && (kept.size >= TILES || answered == asked)) {
                remembered[CoverSearch.normalise(seriesName)] = answer
            }
            CoverAnswer(answer, asked, answered)
        }

    /** The same catalogue entry, or the same address: the two repeats that need no picture to refuse. */
    private fun sameEntryOrAddress(a: OnlineCover, b: OnlineCover): Boolean =
        a.key == b.key || a.imageUrl == b.imageUrl

    private fun anilist(seriesName: String, anilistUrl: String, anime: Boolean): List<OnlineCover> {
        val request = Request.Builder()
            .url(anilistUrl)
            .post(CoverSearch.anilistBody(seriesName, anime).toRequestBody(JSON))
            .header("Accept", "application/json")
            .build()
        http.newCall(request).execute().use { response ->
            // A search that found nothing answers 404 with an error body; that is an empty result, not a failure.
            // AniList answers "no such series" with 404, which is a real answer; every other refusal is the catalogue
            // not answering, and must not be read as "this series does not exist".
            if (!response.isSuccessful && response.code != 404) throw IOException("AniList ${response.code}")
            return CoverSearch.parseAniList(response.body?.string().orEmpty(), anime)
        }
    }

    private fun mangaDex(seriesName: String, mangaDexUrl: String): List<OnlineCover> {
        val url = mangaDexUrl.toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("title", seriesName)
            .addQueryParameter("limit", CANDIDATE_LIMIT.toString())
            .addQueryParameter("includes[]", "cover_art")
            .build()
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("MangaDex ${response.code}")
            return CoverSearch.parseMangaDex(response.body?.string().orEmpty())
        }
    }

    private fun kitsu(seriesName: String, kitsuUrl: String, anime: Boolean): List<OnlineCover> {
        val url = kitsuUrl.toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("filter[text]", seriesName)
            .addQueryParameter("page[limit]", CANDIDATE_LIMIT.toString())
            .build()
        http.newCall(Request.Builder().url(url).header("Accept", "application/vnd.api+json").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Kitsu ${response.code}")
            return CoverSearch.parseKitsu(response.body?.string().orEmpty(), anime)
        }
    }

    /**
     * Shikimori's search is loose enough to answer with another series, so its results are kept only when the name is
     * really the series'. Its own terms require the application's name in the User-Agent and forbid imitating a browser;
     * its limits are five requests a second and ninety a minute, which one request per open is nowhere near.
     */
    private fun shikimori(seriesName: String, shikimoriUrl: String): List<OnlineCover> {
        val url = shikimoriUrl.toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("search", seriesName)
            .addQueryParameter("limit", CANDIDATE_LIMIT.toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", AGENT)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Shikimori ${response.code}")
            return CoverSearch.parseShikimori(response.body?.string().orEmpty())
                .filter { CoverSearch.looselyMatches(seriesName, it) }
        }
    }

    /**
     * Up to [PICTURES] pictures from a plain image search, for when every catalogue has failed or found nothing.
     *
     * Its own call rather than a fourth step in [coversFor], because its answer is a different kind of thing: the chain
     * above returns covers of a series, this returns pictures that matched a name. Keeping them apart is what lets the
     * screen put them below the covers and caption them for what they are.
     */
    suspend fun picturesFor(seriesName: String, url: String = OPENVERSE): List<WebPicture> = withContext(Dispatchers.IO) {
        val search = url.toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("q", seriesName)
            ?.addQueryParameter("page_size", PICTURES.toString())
            ?.build() ?: return@withContext emptyList()
        try {
            http.newCall(Request.Builder().url(search).header("Accept", "application/json").build()).execute().use { r ->
                if (!r.isSuccessful) emptyList() else CoverSearch.parseImages(r.body?.string().orEmpty()).take(PICTURES)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** The picked cover's bytes, read once and written into the app's own cover file. */
    suspend fun image(imageUrl: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val url = imageUrl.toHttpUrlOrNull() ?: return@runCatching null
            if (url.scheme != "https") return@runCatching null
            http.newCall(Request.Builder().url(url).build()).execute().use { r -> coverBytes(r) }
        }.getOrNull()
    }

    /**
     * The picture in an answer, or null when it is not the picture the app asked for.
     *
     * Two refusals, both about an address a search result chose rather than the user. The https check before the call
     * is on the URL that was sent, and a redirect is answered from somewhere else - OkHttp follows it, so the address
     * that actually replied has to be the one checked. And a picture larger than [MAX_COVER_BYTES] is not a cover: the
     * declared length is refused before a byte is read, and the bytes are measured again in case it was a lie.
     */
    internal fun coverBytes(response: Response): ByteArray? {
        if (!response.isSuccessful) return null
        if (!response.request.url.isHttps) return null
        val body = response.body ?: return null
        val declared = body.contentLength()
        if (declared > MAX_COVER_BYTES) return null
        val bytes = body.bytes()
        return if (bytes.size > MAX_COVER_BYTES) null else bytes
    }

    companion object {
        /** The cover grid shows six tiles, three of them from these catalogues. */
        const val TILES = 6

        /**
         * How many candidates beyond the six are carried, so a tile dropped as a repeat of one already shown can be
         * replaced by the next candidate instead of leaving the grid short.
         */
        const val SPARES = 3

        /**
         * How many results each catalogue is asked for. Kitsu's own ceiling is 20 per page, so this is the largest ask
         * that all of them accept; the grid still shows six, and the rest are candidates that repeats are dropped from.
         */
        const val CANDIDATE_LIMIT = 20

        /** The plain image search offers three, under the three covers. */
        const val PICTURES = 3
        /**
         * How many tiles one catalogue may contribute before the others get their turn. He asked for the spread: with a
         * single catalogue asked for twenty-five, one generous answer would otherwise take the whole grid.
         */
        const val PER_SOURCE = 2

        private const val ANILIST = "https://graphql.anilist.co"
        private const val MANGA_DEX = "https://api.mangadex.org/manga"
        private const val KITSU = "https://kitsu.io/api/edge/manga"
        private const val KITSU_ANIME = "https://kitsu.io/api/edge/anime"
        private const val SHIKIMORI = "https://shikimori.one/api/animes"

        /** Shikimori's terms: the application's own name, and no imitating a browser. */
        private const val AGENT = "Panelglass (Android manga reader; cover search)"
        private const val OPENVERSE = "https://api.openverse.org/v1/images/"

        /** Larger than any cover: a real one is under two megabytes, and this is only here to refuse the rest. */
        private const val MAX_COVER_BYTES = 12L * 1024 * 1024
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
