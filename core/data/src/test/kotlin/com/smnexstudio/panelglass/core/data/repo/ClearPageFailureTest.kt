package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * A page's failure taken off, and the stage it lost put back.
 *
 * The seam pass is the only caller: a unit a later page refuses leaves the book, and the failure the unit left on its host
 * goes with it. What this pins is what "finished again" means for a page - the failure gone, the failures behind it gone
 * with it, and the translation the page lost back in its stages along with the read that a translation follows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClearPageFailureTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val root = File(context.cacheDir, "clear-page-failure-test")
    private lateinit var db: PanelglassDb
    private lateinit var repo: StudioRepository

    @Before fun setUp() {
        root.deleteRecursively()
        root.mkdirs()
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        repo = StudioRepository(db, StudioFiles(root))
    }

    @After fun tearDown() = db.close()

    /** One page of one chapter, with a directory of its own so a unit could be stored beside it. */
    private suspend fun onePage(): StudioPage {
        val (rel, dir) = repo.files.newPageDir()
        File(dir, "original.png").writeText("page-1")
        val made = StudioPage(chapterId = 0, index = 0, file = "$rel/original.png", width = 100, height = 150)
        val manga = Manga(title = "Seam", srcLang = Lang.JA, tgtLang = Lang.EN)
        val chapterId = repo.import(ImportTarget.NewManga(manga, Chapter(mangaId = 0, number = 1f)), listOf(made))
        return repo.pageList(chapterId).single()
    }

    @Test fun clearingAPagesFailurePutsTheTranslationBackWithIt() = runBlocking<Unit> {
        val page = onePage()
        repo.recordPageFailure(page.id, "seam: the unit has no line")
        repo.updatePage(
            repo.getPage(page.id)!!.copy(
                attempts = 2,
                stages = repo.getPage(page.id)!!.stages - StudioStage.TRANSLATED,
            ),
        )
        assertNotNull("the page carries a failure", repo.getPage(page.id)!!.failed)

        repo.clearPageFailure(page.id, StudioStage.TRANSLATED)

        val after = repo.getPage(page.id)!!
        assertNull("the failure is gone", after.failed)
        assertEquals("and the failures behind it with it", 0, after.attempts)
        assertTrue("the page is translated again", StudioStage.TRANSLATED in after.stages)
        assertTrue("with the read a translation follows", StudioStage.READ in after.stages)
    }

    /** A page that is not there is not an error: the row it was being cleared for is gone with it. */
    @Test fun clearingAPageThatIsGoneChangesNothing() = runBlocking<Unit> {
        repo.clearPageFailure(9_999L, StudioStage.TRANSLATED)
        assertNull("nothing was created for it", repo.getPage(9_999L))
    }
}
