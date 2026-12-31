package com.smnexstudio.panelglass.feature.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.SeamRow
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.ui.PanelglassTheme
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A chapter's page grid as the chapter screen draws it: the tiles, their numbers, their state, and the two answers a
 * page that failed carries.
 *
 * The tiles are the screen's own (`PageTile`, the one `ChapterScreen` puts in its grid) and the grid is the same one -
 * the same cell size, padding and spacing - so the picture is what the chapter screen shows under its bar. The bar and
 * the translate card above the grid are the screen's own chrome and are not drawn here: this is the part a row between
 * two pages would be inserted into.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ar-rEG-ldrtl-w411dp-h900dp-xxhdpi")
class ChapterPagesScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theChapterPageGridInArabic() {
        val root = ChapterPagesGrid.pagesOnDisk(File(compose.activity.cacheDir, "chapter-pages-ar"))
        val accepted = setOf(6L)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    val entries: List<Any> = ChapterPagesGrid.pages().flatMap { p ->
                        if (p.id == 2L) listOf<Any>(p, ChapterPagesGrid.seam()) else listOf(p)
                    }
                    LazyVerticalGrid(
                        GridCells.Adaptive(104.dp),
                        modifier = Modifier.fillMaxSize().background(Color.White),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Counted rather than listed, as the screen does it: a unit takes a cell of its own, the size
                        // of a page's, and the picture is what the chapter screen shows.
                        items(
                            count = entries.size,
                            key = { i -> (entries[i] as? StudioPage)?.id ?: "seam-" + (entries[i] as SeamRow).id },
                        ) { i ->
                            when (val entry = entries[i]) {
                                is SeamRow -> SeamTile(
                                    entry, ChapterPagesGrid.pages()[1], ChapterPagesGrid.pages()[2],
                                    aboveFile = File(root, ChapterPagesGrid.pages()[1].file),
                                    belowFile = File(root, ChapterPagesGrid.pages()[2].file),
                                )
                                is StudioPage -> PageTile(
                                    entry, File(root, entry.file),
                                    currentClean = StudioStage.CLEANED in entry.stages && entry.id == 3L,
                                    selected = null,
                                    ignored = entry.id in accepted,
                                    onClick = {},
                                    onRetry = {},
                                    onIgnore = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // The cell's crop is decoded off the main thread: the picture is the one the screen draws only once it is in the
        // cache. Not waited for at the cost of the capture - a decode that never lands still leaves a picture to look at.
        runCatching {
            compose.waitUntil(5_000) {
                SeamThumbs.cached(
                    ChapterPagesGrid.seam(),
                    File(root, ChapterPagesGrid.pages()[1].file),
                    File(root, ChapterPagesGrid.pages()[2].file),
                ) != null
            }
        }

        ChapterPagesGrid.save("chapter-pages-ar", compose.activity.window.decorView)
    }
}

/**
 * The same grid in English, left to right.
 *
 * A locale is a class-level configuration, so the same picture in another language is another class - and the unit's
 * cell is the part that has to look right in both: Arabic writes the page pair right to left, English left to right, and
 * the tint, the strip and the badge are the same in both because they come from the theme and not from the language.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-ldltr-w411dp-h900dp-xxhdpi")
class ChapterPagesEnglishScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theChapterPageGridInEnglish() {
        val root = ChapterPagesGrid.pagesOnDisk(File(compose.activity.cacheDir, "chapter-pages-en"))
        val accepted = setOf(6L)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                PanelglassTheme(AppTheme.DEFAULT) {
                    val entries: List<Any> = ChapterPagesGrid.pages().flatMap { p ->
                        if (p.id == 2L) listOf<Any>(p, ChapterPagesGrid.seam()) else listOf(p)
                    }
                    LazyVerticalGrid(
                        GridCells.Adaptive(104.dp),
                        modifier = Modifier.fillMaxSize().background(Color.White),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(
                            count = entries.size,
                            key = { i -> (entries[i] as? StudioPage)?.id ?: "seam-" + (entries[i] as SeamRow).id },
                        ) { i ->
                            when (val entry = entries[i]) {
                                is SeamRow -> SeamTile(
                                    entry, ChapterPagesGrid.pages()[1], ChapterPagesGrid.pages()[2],
                                    aboveFile = File(root, ChapterPagesGrid.pages()[1].file),
                                    belowFile = File(root, ChapterPagesGrid.pages()[2].file),
                                    onClick = {},
                                )
                                is StudioPage -> PageTile(
                                    entry, File(root, entry.file),
                                    currentClean = StudioStage.CLEANED in entry.stages && entry.id == 3L,
                                    selected = null,
                                    ignored = entry.id in accepted,
                                    onClick = {},
                                    onRetry = {},
                                    onIgnore = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        runCatching {
            compose.waitUntil(5_000) {
                SeamThumbs.cached(
                    ChapterPagesGrid.seam(),
                    File(root, ChapterPagesGrid.pages()[1].file),
                    File(root, ChapterPagesGrid.pages()[2].file),
                ) != null
            }
        }

        ChapterPagesGrid.save("chapter-pages-en", compose.activity.window.decorView)
    }
}

/** The pages, the unit and the files both captures draw: one picture per locale, the same content. */
internal object ChapterPagesGrid {
    /** Seven pages: translated, cleaned, failed with its reason, and one accepted as it is. */
    fun pages() = listOf(
        StudioPage(id = 1, chapterId = 7, index = 0, file = "pages/a/original.png", width = 800, height = 1200, stages = setOf(StudioStage.TRANSLATED)),
        StudioPage(id = 2, chapterId = 7, index = 1, file = "pages/b/original.png", width = 800, height = 1200, stages = setOf(StudioStage.TRANSLATED, StudioStage.REVIEWED)),
        StudioPage(id = 3, chapterId = 7, index = 2, file = "pages/c/original.png", width = 800, height = 1200, stages = setOf(StudioStage.CLEANED)),
        StudioPage(
            id = 4, chapterId = 7, index = 3, file = "pages/d/original.png", width = 800, height = 1200,
            stages = setOf(StudioStage.DETECTED),
            failed = StudioTranslator.encode(
                com.smnexstudio.panelglass.core.model.EngineFailure.Unavailable(
                    com.smnexstudio.panelglass.core.model.EngineId.GOOGLE, StudioTranslator.SEAM_NOT_READ,
                ),
            ),
        ),
        StudioPage(id = 5, chapterId = 7, index = 4, file = "pages/e/original.png", width = 800, height = 1200, stages = setOf(StudioStage.TRANSLATED)),
        StudioPage(id = 6, chapterId = 7, index = 5, file = "pages/f/original.png", width = 800, height = 1200, stages = setOf(StudioStage.DETECTED)),
        StudioPage(id = 7, chapterId = 7, index = 6, file = "pages/g/original.png", width = 800, height = 1200, stages = setOf(StudioStage.TRANSLATED)),
    )

    /** Real page images: a grey box would say nothing about what a tile looks like, and the thumb has its own states. */
    fun pagesOnDisk(root: File): File {
        root.apply { deleteRecursively(); mkdirs() }
        pages().forEachIndexed { i, page ->
            val f = File(root, page.file).apply { parentFile?.mkdirs() }
            val bmp = Bitmap.createBitmap(240, 360, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(0xFFEFE7D6.toInt())
            val ink = android.graphics.Paint().apply { color = 0xFF20242B.toInt() }
            // A page of panels: the boxes move down the page so no two tiles are the same picture.
            canvas.drawRect(18f, 24f + i * 8f, 222f, 120f + i * 8f, ink)
            canvas.drawRect(18f, 150f + i * 8f, 120f, 260f + i * 8f, ink)
            canvas.drawRect(140f, 150f + i * 8f, 222f, 260f + i * 8f, ink)
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return root
    }

    fun save(name: String, view: View) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * The unit between pages 2 and 3: a line the join carries, stored by a run that read it.
     *
     * Its band is the size of the pages this fixture writes (240x360, a 40-row band split 20/20), so the cell's crop is
     * cut from the same picture the tiles show and the capture is what the screen draws.
     */
    fun seam() = SeamRow(
        id = 1, unitId = "seam:2:20,14,200,26", hostPageId = 2, belowPageId = 3,
        boxLeft = 20, boxTop = 14, boxRight = 220, boxBottom = 26,
        bandWidth = 240, bandRows = 40, seamRow = 20, abovePageHeight = 360,
        failed = null, attempts = 1, accepted = false, sourceText = "ماذا تفعل هنا؟", at = 0,
    )
}

