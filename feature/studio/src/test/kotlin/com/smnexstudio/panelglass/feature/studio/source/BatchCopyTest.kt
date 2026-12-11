package com.smnexstudio.panelglass.feature.studio.source

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.data.studio.OnlineCovers
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import com.smnexstudio.panelglass.feature.studio.cover.CoverCrop
import com.smnexstudio.panelglass.feature.studio.export.DirTargets
import com.smnexstudio.panelglass.feature.studio.importer.StudioImporter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File

/**
 * What a batch writes before its translation starts, read back from the files it left.
 *
 * The point of these tests is the cover: the batch writes the picture he framed on the cover screen, cropped where he
 * framed it, and not the same picture with a default window taken out of it. So the test copies a real chapter in
 * through the real importer, hands the copy a real picked picture and a real crop, and then compares the bytes of the
 * `cover.jpg` on the disk with the window that crop asks for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchCopyTest {

    @get:Rule val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val resolver: ContentResolver get() = context.contentResolver
    private var db: PanelglassDb? = null

    @After
    fun close() {
        db?.close()
    }

    /**
     * A Mihon folder of one series and one chapter of real PNG pages, addressed the way the real tree addresses them.
     *
     * The pages are served by the test's own content resolver, because that is what the importer reads through: a fake
     * that only lists names would prove nothing about the copy, and the copy is what writes the cover.
     */
    private inner class PageTree(private val pages: List<Uri>) : SourceTree {
        override suspend fun name(uri: Uri): String = uri.lastPathSegment.orEmpty()

        override suspend fun children(uri: Uri): List<SourceEntry> =
            if (uri.toString().endsWith(CHAPTER)) pages.mapIndexed { i, page ->
                SourceEntry("00${i + 1}.png", page, directory = false, size = 1_000)
            } else emptyList()

        override suspend fun read(uri: Uri, maxBytes: Int): String? = null

        override suspend fun archive(uri: Uri): SourceArchive? = null

        override suspend fun writeCover(directory: Uri, bytes: ByteArray): Boolean = false
    }

    /** A real PNG on the disk, tall enough that the top and bottom windows are different pictures. */
    private fun tallPicture(): File {
        val file = File(tmp.newFolder("picked"), "cover.png")
        val bmp = Bitmap.createBitmap(300, 900, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint()
        paint.color = Color.RED
        canvas.drawRect(0f, 0f, 300f, 300f, paint)
        paint.color = Color.GREEN
        canvas.drawRect(0f, 300f, 300f, 600f, paint)
        paint.color = Color.BLUE
        canvas.drawRect(0f, 600f, 300f, 900f, paint)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    /** A page the importer can actually read: a real PNG behind a content address the test answers for. */
    private fun page(name: String): Uri {
        val uri = Uri.parse("content://test/$name")
        val file = File(tmp.newFolder(name.removeSuffix(".png")), name)
        val bmp = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.GRAY)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        Shadows.shadowOf(resolver).registerInputStream(uri, ByteArrayInputStream(file.readBytes()))
        return uri
    }

    /** The batch's copy step over a real database, a real importer and a real save folder. */
    private fun rig(saveRoot: File): Pair<BatchCopy, SettingsRepository> {
        val studioRoot = File(tmp.newFolder("studio"), "studio")
        // Robolectric's StatFs answers nothing, which the importer reads as a full disk: the studio folder is given room
        // so the copy is refused for the reason the test is about, if it is refused at all.
        org.robolectric.shadows.ShadowStatFs.registerStats(studioRoot.path, 1_000_000, 4_096, 1_000_000)
        val studio = StudioFiles(studioRoot)
        val database = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        db = database
        val repo = StudioRepository(database, studio)
        val settings = SettingsRepository(MemoryDataStore())
        runBlocking {
            settings.setStudioSaveTreeUri(SAVE_TREE)
            settings.setStudioSaveFormat(SaveFormat.FOLDER)
        }
        val targets = DirTargets().apply { dirs[SAVE_TREE] = saveRoot }
        val pages = listOf(page("001.png"), page("002.png"))
        val scan = MihonScan(PageTree(pages))
        val copy = BatchCopy(
            scan = scan,
            importer = StudioImporter(context, studio),
            repo = repo,
            chapters = ChapterImport(repo),
            covers = CoverChoices(scan, context),
            online = OnlineCovers(),
            saveDestination = SaveDestination(targets),
            settings = settings,
        )
        return copy to settings
    }

    private fun series(): SourceSeries {
        val chapter = SourceChapter(
            name = "Chapter 1",
            uri = Uri.parse("content://test/$CHAPTER"),
            format = ChapterFormat.FOLDER,
            number = 1f,
            title = "Chapter 1",
            pages = 2,
            size = 2_000,
            info = null,
        )
        return SourceSeries(
            name = "Solo Leveling",
            uri = Uri.parse("content://test/local/Solo Leveling"),
            key = "local/Solo Leveling",
            info = null,
            chapters = listOf(chapter),
        )
    }

    @Test
    fun aBatchWithAPickedCropWritesThatCropIntoTheSaveFolder() = runBlocking<Unit> {
        val saveRoot = tmp.newFolder("save")
        val (copy, _) = rig(saveRoot)
        val picked = tallPicture()
        val series = series()

        copy.into(
            series = series,
            chosen = series.chapters,
            cover = CoverPick.FromFolder(Uri.fromFile(picked)),
            crop = 0f to -1f,
            folder = null,
        )

        val written = File(saveRoot, "local/Solo Leveling/cover.jpg")
        assertTrue("the batch must write the cover it was given", written.isFile)
        val picture = android.graphics.BitmapFactory.decodeFile(picked.path)
        val framed = CoverCrop.encode(picture, 0f, -1f, CoverCrop.W, CoverCrop.H)
        val default = CoverCrop.encode(picture, 0f, 0f, CoverCrop.W, CoverCrop.H)
        assertEquals("the file is the window he framed", framed.toList(), written.readBytes().toList())
        assertFalse("and not the default window", written.readBytes().contentEquals(default))
        picture.recycle()
    }

    @Test
    fun aBatchStartedWithoutACropWritesTheDefaultWindow() = runBlocking<Unit> {
        val saveRoot = tmp.newFolder("save")
        val (copy, _) = rig(saveRoot)
        val picked = tallPicture()
        val series = series()

        copy.into(
            series = series,
            chosen = series.chapters,
            cover = CoverPick.FromFolder(Uri.fromFile(picked)),
            crop = 0f to 0f,
            folder = null,
        )

        val written = File(saveRoot, "local/Solo Leveling/cover.jpg")
        assertTrue(written.isFile)
        val picture = android.graphics.BitmapFactory.decodeFile(picked.path)
        assertEquals(
            CoverCrop.encode(picture, 0f, 0f, CoverCrop.W, CoverCrop.H).toList(),
            written.readBytes().toList(),
        )
        picture.recycle()
    }

    /**
     * A chapter that opens and holds no page is handed back to the batch, not dropped in silence.
     *
     * The copy answered with the chapters it took, and a chapter with nothing in it was simply not in that answer: the
     * batch ran the rest and the series came back one chapter short with nothing said about the one that was missing.
     */
    @Test
    fun aChapterWithNoPagesIsHandedBackInsteadOfDroppedInSilence() = runBlocking<Unit> {
        val saveRoot = tmp.newFolder("save")
        val (copy, _) = rig(saveRoot)
        val empty = series().chapters.single()
            .copy(name = "Chapter 2", uri = Uri.parse("content://test/Chapter 002"))
        val dropped = mutableListOf<String>()

        val sources = copy.into(
            series = series().copy(chapters = listOf(empty)),
            chosen = listOf(empty),
            cover = null,
            crop = 0f to 0f,
            folder = null,
            onDropped = { dropped += it.name },
        )

        assertTrue("nothing was copied in", sources.isEmpty())
        assertEquals("and the batch is told which chapter it was", listOf("Chapter 2"), dropped)
    }

    private companion object {
        const val CHAPTER = "Chapter 001"
        const val SAVE_TREE = "tree://save"
    }
}
