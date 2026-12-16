package com.smnexstudio.panelglass.core.data.studio

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The three catalogues' answers, the rule that decides which cover may be preselected, and the order the chain asks them.
 *
 * The rule is the part that matters: a cover chosen for the wrong series is a silent error the user only notices once it
 * is in the folder, so every case that must leave the choice open is written down here.
 */
class OnlineCoversTest {
    private lateinit var anilist: MockWebServer
    private lateinit var mangaDex: MockWebServer
    private lateinit var kitsu: MockWebServer
    private lateinit var images: MockWebServer

    @BeforeEach fun setUp() {
        anilist = MockWebServer().apply { start() }
        mangaDex = MockWebServer().apply { start() }
        kitsu = MockWebServer().apply { start() }
        images = MockWebServer().apply { start() }
    }

    @AfterEach fun tearDown() {
        anilist.shutdown()
        mangaDex.shutdown()
        kitsu.shutdown()
        images.shutdown()
    }

    private fun cover(titles: List<String>, service: CoverService = CoverService.ANILIST, id: String = "1") =
        OnlineCover(titles, 2018, service, id, "https://example.invalid/$id.jpg")

    private fun anilistBody(vararg ids: Int, title: String = ""): String =
        """{"data":{"Page":{"media":[${ids.joinToString(",") { """{"id":$it,"title":{"romaji":"${title.ifEmpty { "AniList $it" }}"},"coverImage":{"large":"https://s4.anilist.co/$it.jpg"}}""" }}]}}}"""

    private fun mangaDexBody(vararg ids: String, title: String = ""): String =
        """{"result":"ok","data":[${ids.joinToString(",") { """{"id":"$it","attributes":{"title":{"en":"${title.ifEmpty { "MangaDex $it" }}"}},"relationships":[{"type":"cover_art","attributes":{"fileName":"$it.jpg"}}]}""" }}]}"""

    private fun kitsuBody(vararg ids: String, title: String = ""): String =
        """{"data":[${ids.joinToString(",") { """{"id":"$it","attributes":{"canonicalTitle":"${title.ifEmpty { "Kitsu $it" }}","posterImage":{"medium":"https://media.kitsu.app/$it.jpg"}}}""" }}]}"""

    private suspend fun OnlineCovers.searchHere(name: String) = coversFor(
        name, anilist.url("/").toString(), mangaDex.url("/manga").toString(), kitsu.url("/manga").toString(),
    ).covers

    @Test fun aFolderNameThatDiffersOnlyByPunctuationIsTheSameName() {
        assertTrue(CoverSearch.matches("Solo_Leveling (Manhwa)", cover(listOf("solo leveling manhwa"))))
        assertTrue(CoverSearch.matches("  THE   Solo Leveling ", cover(listOf("Solo Leveling"))))
        assertTrue(CoverSearch.matches("Bakemonogatari", cover(listOf("Bakémonogatari"))))
    }

    @Test fun theSequelIsNotPreselectedWhileTheRealSeriesIsOnScreen() {
        val sequel = cover(listOf("Na Honjaman Level Up: Ragnarok"), id = "2")
        val first = cover(listOf("Na Honjaman Level Up", "Solo Leveling"), id = "1")
        assertEquals(first, CoverSearch.preselect("Solo Leveling", listOf(sequel, first)))
    }

    /**
     * A lone result is preselected whatever it is called, which is the settled rule: there is nothing to choose between,
     * so the tile's own title and year are what keep a wrong single answer visible instead of silent.
     */
    @Test fun aLoneResultIsPreselectedEvenWhenItIsTheSequel() {
        val sequel = cover(listOf("Na Honjaman Level Up: Ragnarok"), id = "2")
        assertEquals(sequel, CoverSearch.preselect("Solo Leveling", listOf(sequel)))
    }

    @Test fun aSingleAniListResultIsPreselectedEvenWhenTheNamesDiffer() {
        val only = cover(listOf("Na Honjaman Level Up"))
        assertEquals(only, CoverSearch.preselect("Solo Leveling", listOf(only)))
    }

    @Test fun twoResultsWithNoMatchingNameLeaveTheChoiceOpen() {
        assertNull(CoverSearch.preselect("Solo Leveling", listOf(cover(listOf("Something Else"), id = "1"), cover(listOf("Another"), id = "2"))))
    }

    @Test fun mangaDexAndKitsuResultsAreNeverPreselected() {
        val md = cover(listOf("Solo Leveling"), CoverService.MANGADEX, "md")
        val ki = cover(listOf("Solo Leveling"), CoverService.KITSU, "k")
        assertNull(CoverSearch.preselect("Solo Leveling", listOf(md, ki)))
    }

    @Test fun aFolderNamedAfterItsNumberDoesNotMatchTheSeries() {
        assertNull(CoverSearch.preselect("Solo Leveling 01", listOf(cover(listOf("Solo Leveling"), id = "1"), cover(listOf("Solo Leveling: Ragnarok"), id = "2"))))
    }

    @Test fun anAnswerWithNoPictureIsNotACandidate() {
        assertTrue(CoverSearch.parseAniList("""{"data":{"Page":{"media":[{"id":1,"title":{"romaji":"Solo Leveling"},"coverImage":{}}]}}}""").isEmpty())
        assertTrue(CoverSearch.parseKitsu("""{"data":[{"id":"1","attributes":{"canonicalTitle":"Solo Leveling","posterImage":{}}}]}""").isEmpty())
    }

    @Test fun anilistsNotFoundIsAnEmptyResultRatherThanAFailure() {
        assertTrue(CoverSearch.parseAniList("""{"errors":[{"message":"Not Found."}],"data":{"Media":null}}""").isEmpty())
        assertTrue(CoverSearch.parseAniList("not json at all").isEmpty())
    }

    @Test fun mangaDexBuildsThePictureAddressFromTheCoverRelationship() {
        val found = CoverSearch.parseMangaDex("""{"result":"ok","data":[{"id":"32d76d19","attributes":{"title":{"en":"Solo Leveling"},"year":2018},"relationships":[{"type":"cover_art","attributes":{"fileName":"abc.jpg"}}]}]}""")
        assertEquals(1, found.size)
        assertEquals("https://uploads.mangadex.org/covers/32d76d19/abc.jpg", found.first().imageUrl)
        assertEquals(CoverService.MANGADEX, found.first().service)
    }

    @Test fun kitsuReadsItsPosterAndTheYearFromItsStartDate() {
        val found = CoverSearch.parseKitsu("""{"data":[{"id":"54114","attributes":{"canonicalTitle":"Solo Leveling","titles":{"en_jp":"Boku dake Level Up na Ken"},"startDate":"2018-03-04","posterImage":{"medium":"https://media.kitsu.app/m.jpg"}}}]}""")
        assertEquals(1, found.size)
        assertEquals(CoverService.KITSU, found.first().service)
        assertEquals(2018, found.first().year)
        assertEquals("https://media.kitsu.app/m.jpg", found.first().imageUrl)
    }

    @Test fun twoFromEachCatalogueFillTheGrid() = runTest {
        // His rule: two from each source, in his order, then the gap from whatever is left. Six AniList hits are two
        // tiles, not six - one generous catalogue must not take the whole grid.
        anilist.enqueue(MockResponse().setBody(anilistBody(1, 2, 3, 4, 5, 6)))
        mangaDex.enqueue(MockResponse().setBody(mangaDexBody("a", "b", "c", "d")))
        kitsu.enqueue(MockResponse().setBody(kitsuBody("k1", "k2", "k3", "k4")))
        val found = OnlineCovers().searchHere("Solo Leveling")
        assertEquals(6, found.size)
        assertEquals(2, found.count { it.service == CoverService.ANILIST })
        assertEquals(2, found.count { it.service == CoverService.MANGADEX })
        assertEquals(2, found.count { it.service == CoverService.KITSU })
    }

    @Test fun aGapLeftByAniListIsFilledFromMangaDex() = runTest {
        anilist.enqueue(MockResponse().setBody(anilistBody(1)))
        mangaDex.enqueue(MockResponse().setBody(mangaDexBody("a", "b", "c", "d", "e")))
        kitsu.enqueue(MockResponse().setBody(kitsuBody("k1", "k2")))
        val found = OnlineCovers().searchHere("Solo Leveling")
        assertEquals(6, found.size)
        // AniList's one, MangaDex's two, Kitsu's two, then MangaDex's spare fills the sixth.
        assertEquals(3, found.count { it.service == CoverService.MANGADEX })
        assertEquals(2, found.count { it.service == CoverService.KITSU })
    }

    @Test fun kitsuIsAskedOnlyWhenBothOthersLeftTheTilesShort() = runTest {
        anilist.enqueue(MockResponse().setResponseCode(404).setBody("""{"errors":[{"message":"Not Found."}]}"""))
        mangaDex.enqueue(MockResponse().setBody(mangaDexBody("a")))
        kitsu.enqueue(MockResponse().setBody(kitsuBody("k1", "k2")))
        val found = OnlineCovers().searchHere("Solo Leveling")
        assertEquals(3, found.size)
        assertEquals(1, kitsu.requestCount)
    }

    @Test fun theSameTitleFromTwoCataloguesIsKeptForThePictureToDecide() = runBlocking {
        anilist.enqueue(MockResponse().setBody(anilistBody(1, title = "Solo Leveling")))
        mangaDex.enqueue(MockResponse().setBody(mangaDexBody("a", title = "solo_leveling")))
        kitsu.enqueue(MockResponse().setBody("""{"data":[]}"""))
        val found = OnlineCovers().searchHere("Solo Leveling")
        // The name no longer decides: the same series under two catalogues' names is two tiles he may want to choose
        // between, and what refuses a repeat is the picture (CoverPickerTest). Two different addresses here, so two.
        assertEquals(2, found.size)
    }

    @Test fun theAliasIsTheCatalogsOtherNameForTheSameEntry() {
        val found = CoverSearch.parseAniList("""{"data":{"Page":{"media":[{"id":1,"title":{"romaji":"Na Honjaman Level Up","english":"Solo Leveling"},"coverImage":{"large":"https://s4.anilist.co/1.jpg"}}]}}}""")
        assertEquals("Solo Leveling", found.single().alias)
    }

    @Test fun anEntryTheCatalogKnowsByOneNameOnlyHasNoAlias() {
        assertNull(cover(listOf("Only I Level Up")).alias)
        assertNull(cover(listOf("Solo Leveling", "solo_leveling")).alias)
    }

    @Test fun aSeriesAlreadyAnsweredIsNotAskedAgain() = runTest {
        anilist.enqueue(MockResponse().setBody(anilistBody(1, 2, 3)))
        mangaDex.enqueue(MockResponse().setBody("""{"result":"ok","data":[]}"""))
        kitsu.enqueue(MockResponse().setBody("""{"data":[]}"""))
        val covers = OnlineCovers()
        covers.searchHere("Solo Leveling")
        covers.searchHere("solo_leveling")
        assertEquals(1, anilist.requestCount)
    }

    /**
     * A short answer with a catalogue missing is asked again: the one that did not answer may be the one that fills the
     * grid, and remembering its absence is how a single bad minute pins a short grid for the rest of the process.
     */
    @Test fun aShortAnswerWithACatalogueMissingIsAskedAgain() = runBlocking {
        fun short() {
            anilist.enqueue(MockResponse().setBody(anilistBody(1, 2, 3)))
            mangaDex.enqueue(MockResponse().setResponseCode(500))
            kitsu.enqueue(MockResponse().setResponseCode(500))
        }
        val covers = OnlineCovers()
        short()
        covers.searchHere("Solo Leveling")
        short()
        covers.searchHere("Solo Leveling")
        assertEquals(2, anilist.requestCount, "a short answer with a catalogue missing was remembered")
    }

    /**
     * The grid's "try again" asks the catalogues again instead of showing what was remembered. A button that re-shows the
     * same short answer cannot make the grid fuller, which is the only thing it is for.
     */
    @Test fun askingAgainAsksTheCataloguesAgain() = runBlocking {
        fun complete() {
            anilist.enqueue(MockResponse().setBody(anilistBody(1, 2, 3)))
            mangaDex.enqueue(MockResponse().setBody("""{"result":"ok","data":[]}"""))
            kitsu.enqueue(MockResponse().setBody("""{"data":[]}"""))
        }
        val covers = OnlineCovers()
        complete()
        covers.searchHere("Solo Leveling")
        covers.searchHere("Solo Leveling")
        assertEquals(1, anilist.requestCount, "the second open was not answered from what was remembered")
        complete()
        covers.coversFor(
            "Solo Leveling", anilist.url("/").toString(), mangaDex.url("/manga").toString(), kitsu.url("/manga").toString(),
            fresh = true,
        )
        assertEquals(2, anilist.requestCount, "asking again did not ask the catalogue")
    }

    /** The grid asks for more results than it shows, because repeats are dropped after the pictures are seen. */
    @Test fun theCatalogueIsAskedForMoreResultsThanTheGridShows() {
        assertTrue(
            CoverSearch.anilistBody("Solo Leveling").contains("perPage:${CoverSearch.ANILIST_PAGE}"),
            "the AniList query does not ask for the page the grid needs",
        )
        assertTrue(
            CoverSearch.ANILIST_PAGE > OnlineCovers.TILES,
            "the page is no wider than the grid, so a dropped repeat could not be replaced",
        )
        assertTrue(OnlineCovers.CANDIDATE_LIMIT > OnlineCovers.TILES, "the other catalogues are asked for no spares")
    }

    /**
     * Every catalogue refusing is not the same answer as every catalogue saying "no such series": the first must not be
     * remembered, or one offline minute would make the series look unknown for the rest of the process.
     */
    @Test fun aCatalogueThatCannotBeReachedIsNotAnEmptyAnswer() = runBlocking {
        repeat(2) { round ->
            anilist.enqueue(MockResponse().setResponseCode(500))
            mangaDex.enqueue(MockResponse().setResponseCode(500))
            kitsu.enqueue(MockResponse().setResponseCode(500))
            val answer = OnlineCovers().coversFor(
                "Solo Leveling",
                anilist.url("/").toString(), mangaDex.url("/manga").toString(), kitsu.url("/manga").toString(),
            )
            assertTrue(!answer.reached, "round $round reached")
            assertTrue(answer.covers.isEmpty(), "round $round covers")
        }
        // Asked again the second time, because nothing was cached: the catalogues were down, not silent.
        assertEquals(2, anilist.requestCount)
    }



    /** AniList's anime pass is the same query with one argument changed, and the answer says which kind it is. */
    @Test fun theAnimePassAsksAniListForTheAnimeType() {
        assertTrue(CoverSearch.anilistBody("Solo Leveling", anime = true).contains("type:ANIME"), "the anime pass asks for manga")
        assertTrue(CoverSearch.anilistBody("Solo Leveling").contains("type:MANGA"), "the manga pass no longer asks for manga")
        val anime = CoverSearch.parseAniList(
            """{"data":{"Page":{"media":[{"id":9,"title":{"romaji":"Solo Leveling"},"coverImage":{"large":"https://s4.anilist.co/9.jpg"}}]}}}""",
            anime = true,
        )
        assertTrue(anime.single().anime, "an anime answer came back unflagged, so the tile cannot say what it is")
        val manga = CoverSearch.parseAniList(
            """{"data":{"Page":{"media":[{"id":9,"title":{"romaji":"Solo Leveling"},"coverImage":{"large":"https://s4.anilist.co/9.jpg"}}]}}}""",
        )
        assertTrue(!manga.single().anime, "a manga answer was flagged as anime")
    }

    /** Shikimori answers a path on its own host, and one shared placeholder for the entries with no poster. */
    @Test fun shikimoriCompletesItsPosterAndSkipsThePlaceholder() {
        val body = """[{"id":63316,"name":"Dogulwang","russian":"Король гробниц","image":{"original":"/system/animes/original/63316.jpg?1701803975"}},""" +
            """{"id":43291,"name":"Mu Wang Zhi Wang","image":{"original":"/assets/globals/missing_original.jpg"}}]"""
        val found = CoverSearch.parseShikimori(body)
        assertEquals(1, found.size, "the entry with no poster of its own became a tile")
        assertEquals("https://shikimori.one/system/animes/original/63316.jpg?1701803975", found.single().imageUrl)
        assertTrue(found.single().anime, "a Shikimori poster is an anime picture")
        assertEquals(CoverService.SHIKIMORI, found.single().service)
    }

    /** Its search answers with other series that share the words, so the name decides before the tile does. */
    @Test fun aLooseSearchResultIsKeptOnlyWhenTheNameIsTheSeries() {
        val king = cover(listOf("Dogulwang"), CoverService.SHIKIMORI, "1")
        val other = cover(listOf("Mu Wang Zhi Wang: You Du Zhan"), CoverService.SHIKIMORI, "2")
        assertTrue(CoverSearch.looselyMatches("Tomb Raider King", cover(listOf("Tomb Raider King"), CoverService.SHIKIMORI, "3")))
        assertTrue(!CoverSearch.looselyMatches("Tomb Raider King", other), "a different series was kept")
        assertTrue(!CoverSearch.looselyMatches("Tomb Raider King", king), "a romaji-only name was kept on a loose match")
    }

    private fun imagesBody(vararg ids: String): String =
        """{"results":[${ids.joinToString(",") { """{"title":"Picture $it","url":"https://images.example/$it.jpg"}""" }}]}"""

    @Test fun aPlainImageSearchAnswersPicturesAndNothingMore() = runBlocking {
        images.enqueue(MockResponse().setBody(imagesBody("a", "b")))
        val found = OnlineCovers().picturesFor("Solo Leveling", images.url("/v1/images/").toString())
        assertEquals(2, found.size)
        assertEquals("https://images.example/a.jpg", found.first().imageUrl)
        assertNull(found.first().title?.takeIf { it.contains("Solo") }, "a picture from a search names no series")
    }

    @Test fun aPictureThatIsNotHttpsIsNotOffered() {
        val found = CoverSearch.parseImages(
            """{"results":[{"url":"http://images.example/insecure.jpg"},{"url":"https://images.example/ok.jpg"}]}""",
        )
        assertEquals(1, found.size)
        assertEquals("https://images.example/ok.jpg", found.first().imageUrl)
    }

    @Test fun anImageSearchThatFailsAnswersNothingRatherThanThrowing() = runBlocking {
        images.enqueue(MockResponse().setResponseCode(503))
        assertEquals(0, OnlineCovers().picturesFor("Solo Leveling", images.url("/v1/images/").toString()).size)
    }

    @Test fun stoppingTheSearchStopsTheWholeChain() = runBlocking {
        // A catalogue that takes its time: the stop lands while AniList is still being asked.
        anilist.enqueue(MockResponse().setBody(anilistBody(1)).setBodyDelay(5, TimeUnit.SECONDS))
        val search = launch {
            runCatching {
                OnlineCovers().coversFor(
                    "Solo Leveling",
                    anilist.url("/").toString(),
                    mangaDex.url("/manga").toString(),
                    kitsu.url("/manga").toString(),
                )
            }
        }
        withTimeout(5_000) { while (anilist.requestCount == 0) delay(20) }
        search.cancelAndJoin()
        // Nothing after the stop: the two catalogues behind AniList are never asked, which is what "stop stops the whole
        // chain" means and what a stop that only cancelled the current request would fail.
        assertEquals(0, mangaDex.requestCount)
        assertEquals(0, kitsu.requestCount)
    }

    @Test fun `sixty searches at once keep every answer they were given`() = runBlocking {
        // The series screen and the batch gate search different names over the same memory. What this pins is that no
        // answer is lost when they do: every name asked again below is answered from what was kept, not asked again.
        val searches = 60
        val spot = 10
        repeat(searches + spot) {
            anilist.enqueue(MockResponse().setBody(anilistBody(1, 2, 3)))
            mangaDex.enqueue(MockResponse().setBody("""{"result":"ok","data":[]}"""))
            kitsu.enqueue(MockResponse().setBody("""{"data":[]}"""))
        }
        val covers = OnlineCovers()
        val names = (1..searches).map { "Series $it" }
        val answers = coroutineScope { names.map { n -> async(Dispatchers.IO) { covers.searchHere(n) } }.awaitAll() }
        assertEquals(searches, answers.count { it.size == 3 })
        val asked = anilist.requestCount
        names.take(spot).forEach { covers.searchHere(it) }
        // A kept answer costs no request; a lost one costs one, which is the whole difference the fix makes.
        assertEquals(asked, anilist.requestCount)
    }

    @Test fun `a cover answer that lands on plain http, or is far too large, is refused`() {
        fun answer(url: String, body: ByteArray, code: Int = 200) = Response.Builder()
            .request(Request.Builder().url(url).build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("OK")
            .body(body.toResponseBody("image/jpeg".toMediaType()))
            .build()

        val covers = OnlineCovers()
        // The address that replied is the one that matters: the check before the call was on the address that was sent.
        assertNull(covers.coverBytes(answer("http://example.invalid/a.jpg", ByteArray(16))))
        assertEquals(16, covers.coverBytes(answer("https://example.invalid/a.jpg", ByteArray(16)))?.size)
        // Reading it first and refusing it afterwards would already be the memory the refusal was meant to save.
        assertNull(covers.coverBytes(answer("https://example.invalid/big.jpg", ByteArray(12 * 1024 * 1024 + 1))))
        assertNull(covers.coverBytes(answer("https://example.invalid/gone.jpg", ByteArray(16), code = 404)))
    }
}
