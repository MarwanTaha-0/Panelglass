package com.smnexstudio.panelglass.feature.studio.source

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.feature.studio.cover.CoverCrop
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * What a cover picture costs to look at.
 *
 * A picture he picks is whatever his gallery holds, and the sheet shows six of them before he has chosen one: read
 * whole, a very large cover or first page is the heap gone while the sheet opens. Both ways it is used - the tile and
 * the crop - are decoded at the size they are needed at, never at the file's own.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CoverChoicesPreviewTest {

    @get:Rule val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun choices() = CoverChoices(MihonScan(FakeSourceTree()), context)

    /** A real picture on disk, handed over as the resolver would be asked for it. */
    private fun picture(w: Int, h: Int): Uri {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.GRAY)
        val file = tmp.newFile("page.png")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return Uri.fromFile(file)
    }

    @Test
    fun aTileIsDecodedAtTileSizeNotAtTheFilesSize() = runBlocking<Unit> {
        val tile = choices().preview(picture(1200, 1800), targetPx = 200)
        assertNotNull(tile)
        assertTrue("a tile is decoded small", maxOf(tile!!.width, tile.height) <= 400)
    }

    @Test
    fun aCroppedCoverIsStillEncodedAtTheCoversSize() = runBlocking<Unit> {
        val bytes = choices().bytes(picture(1200, 1800), 0f, -1f)
        assertNotNull(bytes)
        val cover = BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size)
        assertEquals(CoverCrop.W, cover.width)
        assertEquals(CoverCrop.H, cover.height)
    }
}
