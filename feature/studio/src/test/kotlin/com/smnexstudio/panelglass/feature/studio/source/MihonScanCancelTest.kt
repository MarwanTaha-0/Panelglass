package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cancelling a scan: it stops where it is rather than finishing in the background, and the screen goes back to the list
 * it had instead of showing the half of the folder the scan had reached.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MihonScanCancelTest {

    private fun series(name: String) = SourceSeries(name, Uri.parse("content://mihon/local/$name"), name, null, emptyList())

    private fun tree(): FakeSourceTree = FakeSourceTree()
        .folder("local/Solo Leveling/Ch 001").image("local/Solo Leveling/Ch 001/001.jpg")
        .folder("local/One Piece/Ch 001").image("local/One Piece/Ch 001/001.jpg")
        .folder("local/Naruto/Ch 001").image("local/Naruto/Ch 001/001.jpg")

    @Test
    fun aScanStopsWhereItWasCancelled() = runBlocking<Unit> {
        val tree = tree()
        val held = CompletableDeferred<Unit>()
        var listed = 0
        tree.onChildren = { if (++listed == 3) held.await() }
        val scan = launch(Dispatchers.Default) { MihonScan(tree).library(Uri.parse("content://mihon/")) }
        while (listed < 3) delay(5)
        scan.cancelAndJoin()
        assertTrue("the scan was stopped mid-walk", scan.isCancelled)
        val reached = tree.visited.size
        delay(80)
        assertEquals("nothing more of the folder was read after the cancel", reached, tree.visited.size)
    }

    @Test
    fun aCancelledScanGoesBackToTheListItHad() {
        assertEquals("with nothing found before, the folder reads as empty", MihonUi.Empty, afterCancelScan(null, emptyList()))
        val shown = MihonUi.Library(emptyList())
        assertEquals("a list from an earlier scan is put back as it was", shown, afterCancelScan(shown, emptyList()))
        val series = MihonUi.Chapters(series("Solo Leveling"))
        assertEquals("a series that was open stays open", series, afterCancelScan(series, emptyList()))
        val found = listOf(series("Naruto"))
        assertEquals(MihonUi.Library(found), afterCancelScan(null, found))
    }
}
