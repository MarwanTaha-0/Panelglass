package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * How much of a page image's answer may land in memory.
 *
 * The address a page image is fetched by is the page's own, so the answer is whatever the site sends, and an ad that
 * swapped itself in sends whatever it likes. Both halves are pinned here: an answer that declares more than the cap is
 * refused, and one that never declares its length is refused once it passes the cap.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PageImageFetcherSizeTest {

    private val servers = mutableListOf<MockWebServer>()

    @After fun stopServers() = servers.forEach { it.shutdown() }

    private fun server(): MockWebServer = MockWebServer().also { it.start(); servers += it }

    /** A fetcher whose cap is [maxBytes], so the cap is what the test is about rather than the size of a real page. */
    private fun fetcher(maxBytes: Long) = PageImageFetcher(
        client = OkHttpClient(),
        cookiesFor = { null },
        maxBytes = maxBytes,
    )

    @Test
    fun anAnswerThatDeclaresMoreThanTheCapIsRefused() {
        val site = server()
        site.enqueue(MockResponse().setBody(okio.Buffer().write(ByteArray(4_000))).addHeader("Content-Type", "image/png"))

        val page = runBlocking { fetcher(maxBytes = 1_024).fetch(site.url("/page.png").toString()) }

        assertNull("an answer larger than the cap is not a page image", page)
        // One request and no retry. This pins the refusal, not how much of the body was read: nothing here counts the
        // bytes, so the test says the answer is refused rather than that it was never opened.
        assertNotNull(site.takeRequest())
    }

    @Test
    fun anAnswerWithNoDeclaredLengthIsRefusedOnceItPassesTheCap() {
        val site = server()
        site.enqueue(MockResponse().setChunkedBody("x".repeat(4_000), 1_000))

        val page = runBlocking { fetcher(maxBytes = 1_024).fetch(site.url("/page.png").toString()) }

        assertNull("a body that never declares its size is counted as it arrives", page)
    }

    @Test
    fun aPageUnderTheCapIsStillFetched() {
        val site = server()
        site.enqueue(MockResponse().setBody(okio.Buffer().write(PNG_BYTES)).addHeader("Content-Type", "image/png"))

        val page = runBlocking { fetcher(maxBytes = PageImageFetcher.MAX_BYTES).fetch(site.url("/page.png").toString()) }

        assertNotNull("the cap must not refuse a real page", page)
    }

    @Test
    fun shareableKeysRedactCredentialsButKeepExactEqualityCheckable() {
        val first = "https://account:password@example.com/comic/01.jpg?signature=privatevalue#token"
        val label = pageReportKey(first, "session")
        assertEquals(label, pageReportKey(first, "session"))
        org.junit.Assert.assertTrue(label.startsWith("https://example.com/comic/01.jpg?[redacted]#[redacted]#"))
        org.junit.Assert.assertFalse(label.contains("password") || label.contains("privatevalue") || label.contains("token"))
        org.junit.Assert.assertNotEquals(label, pageReportKey(first.replace("privatevalue", "rotated"), "session"))
        org.junit.Assert.assertNotEquals(label, pageReportKey(first, "other-session"))
    }

    @Test
    fun aFetchedStripKeepsItsOwnBytesAfterAnotherImageIsFetched() = runBlocking {
        val site = server()
        fun strip(width: Int, color: Int): MockResponse {
            val bitmap = Bitmap.createBitmap(width, 4800, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            bitmap.recycle()
            return MockResponse().setBody(okio.Buffer().write(bytes)).addHeader("Content-Type", "image/png")
        }
        site.enqueue(strip(512, Color.RED))
        site.enqueue(strip(768, Color.BLUE))
        val fetcher = fetcher(maxBytes = PageImageFetcher.MAX_BYTES)
        val first = checkNotNull(fetcher.fetchImage(site.url("/first.png").toString()))
        val second = checkNotNull(fetcher.fetchImage(site.url("/second.png").toString()))
        assertEquals(256, first.bitmap.width)
        for ((image, expected) in listOf(first to 512, second to 768)) {
            try {
                checkNotNull(fetcher.strip(image)).use { strip ->
                    assertEquals(3, strip.count)
                    val tile = checkNotNull(strip.read(2))
                    try {
                        assertEquals(expected, tile.width)
                        assertEquals(704, tile.height)
                    } finally { tile.recycle() }
                }
            } finally { image.bitmap.recycle() }
        }
        assertEquals("exactly one HTTP request per image", 2, site.requestCount)
    }

    private companion object {
        /** A 1x1 transparent PNG: a page the decoder can actually read. */
        val PNG_BYTES: ByteArray = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15.toByte(), 0xC4.toByte(),
            0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00,
            0x00, 0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(), 0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
            0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
        )
    }
}
