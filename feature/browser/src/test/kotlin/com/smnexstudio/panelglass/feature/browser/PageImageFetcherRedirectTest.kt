package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Where the site's cookies may go when a page image redirects.
 *
 * The fetch carries this site's session cookies because a page image behind a login is the normal case. A redirect is
 * the one place that header can leave the site, so both halves are pinned here: another origin never sees it, and a hop
 * down to plain http is never followed at all.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PageImageFetcherRedirectTest {

    private val servers = mutableListOf<MockWebServer>()
    private val cookie = "session=secret-value"

    @After fun stopServers() = servers.forEach { it.shutdown() }

    private fun server(): MockWebServer = MockWebServer().also { it.start(); servers += it }

    private fun fetcher() = PageImageFetcher(
        client = OkHttpClient(),
        cookiesFor = { cookie },
        refererFor = { "https://site.example/ch1/3" },
        userAgent = { "PanelglassTest/1.0" },
    )

    /**
     * A fetch that was refused still names the address it asked.
     *
     * The address travelled only on a fetch that produced an image, so a check whose fetch failed had no address to put
     * in its report - the one fact a refused fetch has to give. It is carried on the attempt now, which has an address
     * whether or not there is an image behind it.
     */
    @Test
    fun aRefusedFetchStillNamesTheAddressItAsked() {
        val site = server()
        site.enqueue(MockResponse().setResponseCode(404).setBody("not found"))

        val attempt = runBlocking { fetcher().fetchAttempt(site.url("/page.png").toString()) }

        assertEquals(site.url("/page.png").toString(), attempt?.from)
        assertNull("a refused fetch produced an image", attempt?.image)
    }

    /**
     * A fetch cut after a redirect names the address it had moved to, not the one it began at.
     *
     * The failure path answered with the address the fetch was aimed at, so a redirect to another address followed by a
     * connection that gave out produced a report about the site's own URL rather than the one that refused it.
     */
    @Test
    fun aFetchCutAfterARedirectNamesTheAddressItHadMovedTo() {
        val site = server()
        site.enqueue(MockResponse().setResponseCode(302).addHeader("Location", site.url("/moved.png").toString()))
        site.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        val attempt = runBlocking { fetcher().fetchAttempt(site.url("/page.png").toString()) }

        assertEquals(site.url("/moved.png").toString(), attempt?.from)
        assertNull("a cut fetch produced an image", attempt?.image)
    }

    /** Nothing that is not an http(s) page is asked, so there is no address to name. */
    @Test
    fun aFetchThatNeverAskedHasNoAddress() {
        assertNull(runBlocking { fetcher().fetchAttempt("data:image/png;base64,AAAA") })
    }

    @Test
    fun aRedirectToAnotherOriginArrivesWithoutTheCookie() {
        val other = server()
        other.enqueue(MockResponse().setBody(okio.Buffer().write(PNG_BYTES)).addHeader("Content-Type", "image/png"))
        val site = server()
        site.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", other.url("/page.png").toString()),
        )

        runBlocking { fetcher().fetch(site.url("/page.png").toString()) }

        // The first hop is the site's own, so it carries the cookies.
        assertEquals(cookie, site.takeRequest().getHeader("Cookie"))
        // The hop that left the site does not, which is the whole point.
        val arrived = other.takeRequest()
        assertNull(arrived.getHeader("Cookie"))
        // Everything that describes the request still goes with it: a hotlink-protected CDN on another origin checks
        // these before it serves a page of art, and without them the hop is refused as somebody else's request.
        // The origin alone: a browser cuts the address when the request leaves the site, and the whole chapter address
        // used to travel to whatever host the redirect landed on.
        assertEquals("https://site.example/", arrived.getHeader("Referer"))
        assertEquals("cross-site", arrived.getHeader("Sec-Fetch-Site"))
        assertEquals("PanelglassTest/1.0", arrived.getHeader("User-Agent"))
        assertTrue(
            "the accept header did not travel: ${arrived.getHeader("Accept")}",
            arrived.getHeader("Accept")?.contains("image/webp") == true,
        )
        assertEquals("image", arrived.getHeader("Sec-Fetch-Dest"))
    }

    /**
     * A private window's page must not leave its address behind, and the log buffer is readable over adb.
     */
    @Test
    fun aFailedFetchNeverLogsThePageAddress() {
        val site = server()
        site.enqueue(MockResponse().setResponseCode(500))
        runBlocking { fetcher().fetch(site.url("/manga/secret-series/chapter-42/01.png").toString()) }
        val logged = org.robolectric.shadows.ShadowLog.getLogsForTag(PREFETCH_LOG_TAG).joinToString("\n") { it.msg }
        assertTrue("the failure is still worth a line", logged.isNotEmpty())
        assertFalse(logged, logged.contains("secret-series"))
    }

    /**
     * The trace names the address that answered, not only the one that was asked for.
     *
     * A redirect moves the bytes to another host, and a report that printed the address the page asked for would name the
     * wrong place for what it read - worse than naming none.
     */
    @Test
    fun theTraceNamesTheAddressThatAnswered() {
        val other = server()
        other.enqueue(MockResponse().setBody(okio.Buffer().write(PNG_BYTES)).addHeader("Content-Type", "image/png"))
        val site = server()
        site.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", other.url("/page.png").toString()),
        )
        val fetcher = fetcher()

        runBlocking { fetcher.fetch(site.url("/page.png").toString()) }

        assertEquals(site.url("/page.png").toString(), fetcher.lastTrace?.url)
        assertEquals(other.url("/page.png").toString(), fetcher.lastTrace?.finalUrl)
    }

    /**
     * The bytes carry the address that answered them, not a trace read afterwards.
     *
     * The trace is the fetcher's last fetch of any page, and the prepare-ahead queue fetches other pages beside this one:
     * a report read off it can name another page's address, which is worse than naming none.
     */
    @Test
    fun theFetchedBytesCarryTheAddressThatAnswered() {
        val other = server()
        other.enqueue(MockResponse().setBody(okio.Buffer().write(PNG_BYTES)).addHeader("Content-Type", "image/png"))
        val site = server()
        site.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", other.url("/page.png").toString()),
        )
        val fetcher = fetcher()

        val bytes = runBlocking { fetcher.fetchImage(site.url("/page.png").toString()) }

        assertEquals(other.url("/page.png").toString(), bytes?.from)
    }

    @Test
    fun aRedirectOnTheSameOriginKeepsTheCookie() {        val site = server()
        site.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", site.url("/moved.png").toString()),
        )
        site.enqueue(MockResponse().setBody(okio.Buffer().write(PNG_BYTES)).addHeader("Content-Type", "image/png"))

        runBlocking { fetcher().fetch(site.url("/page.png").toString()) }

        assertEquals(cookie, site.takeRequest().getHeader("Cookie"))
        // An ordinary same-site redirect keeps working with the cookies it needs.
        assertEquals(cookie, site.takeRequest().getHeader("Cookie"))
    }

    /**
     * The referer and the site header follow the browser, hop by hop.
     *
     * Every hop used to say `same-site`, including one to a host that had nothing to do with the page, and the referer
     * was always the full chapter address.
     */
    @Test
    fun theRefererAndTheSiteHeaderFollowTheBrowser() {
        val page = "https://site.example/ch1/3".toHttpUrl()
        assertEquals("https://site.example/", originOf(page))
        assertEquals("same-origin", secFetchSite(page, "https://site.example/ch1/3.png".toHttpUrl()))
        assertEquals("same-site", secFetchSite(page, "https://cdn.site.example/3.png".toHttpUrl()))
        assertEquals("cross-site", secFetchSite(page, "https://cdn.example/3.png".toHttpUrl()))
        assertEquals("none", secFetchSite(null, "https://cdn.example/3.png".toHttpUrl()))
    }

    @Test
    fun aHopFromHttpsToPlainHttpIsRefused() {
        assertEquals(
            RedirectHop.DOWNGRADE,
            redirectHop("https://site.example/page.png".toHttpUrl(), "http://site.example/page.png".toHttpUrl()),
        )
    }

    @Test
    fun aHopToAnotherOriginIsNotCredentialed() {
        val from = "https://site.example/page.png".toHttpUrl()
        assertEquals(RedirectHop.OTHER_ORIGIN, redirectHop(from, "https://cdn.example/page.png".toHttpUrl()))
        assertEquals(RedirectHop.OTHER_ORIGIN, redirectHop(from, "https://site.example:8443/page.png".toHttpUrl()))
        assertEquals(RedirectHop.SAME_ORIGIN, redirectHop(from, "https://site.example/moved.png".toHttpUrl()))
    }

    private companion object {
        /** A 1x1 transparent PNG: enough for the decode path to be the real one. */
        val PNG_BYTES: ByteArray = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15.toByte(), 0xC4.toByte(),
            0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00,
            0x00, 0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(), 0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
            0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
        )
    }
}
