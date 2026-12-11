package com.smnexstudio.panelglass.feature.studio.cache

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A scan or an import killed mid-file leaves its unpacking in the cache; every start takes both away again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioCachesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun folder(name: String): File = StudioCaches.dir(context, name).apply { deleteRecursively(); mkdirs() }

    @Test fun aStartDeletesWhatAScanAndAnImportLeftBehind() {
        val scan = folder(StudioCaches.SOURCE_SCAN)
        File(scan, "inner.cbz").apply { parentFile?.mkdirs(); writeText("pages") }
        val imported = folder(StudioCaches.IMPORT)
        File(imported, "picked.bin").writeText("archive")
        // Anything else in the cache belongs to another part of the app and stays.
        val other = File(context.cacheDir, "not-a-studio-folder").apply { mkdirs() }
        File(other, "kept").writeText("x")

        assertEquals(2, StudioCaches.sweep(context))

        assertFalse(scan.exists())
        assertFalse(imported.exists())
        assertTrue(File(other, "kept").exists())
        other.deleteRecursively()
    }

    @Test fun aStartWithNothingLeftBehindDeletesNothing() {
        StudioCaches.dir(context, StudioCaches.SOURCE_SCAN).deleteRecursively()
        StudioCaches.dir(context, StudioCaches.IMPORT).deleteRecursively()

        assertEquals(0, StudioCaches.sweep(context))
    }
}
