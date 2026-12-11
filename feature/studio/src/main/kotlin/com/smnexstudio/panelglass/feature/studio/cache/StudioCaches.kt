package com.smnexstudio.panelglass.feature.studio.cache

import android.content.Context
import java.io.File

/**
 * The cache folders the Mihon scan and an archive import unpack into.
 *
 * Each is cleared around the work that owns it - a scan's per archive, an import's before and after - but a process
 * kill runs no `finally`, and one import's leftovers can be a gigabyte and a half. Nothing else would ever have
 * deleted them: only the next run of that same work did, and a user who never imports again keeps the lot. So both
 * are swept at every start, before either of them can be working.
 */
object StudioCaches {
    /** An archive inside an archive, unpacked while the scan reads it. */
    const val SOURCE_SCAN = "source-scan"

    /** Inner archives, and the copy of an archive whose provider only streams, while one import runs. */
    const val IMPORT = "import"

    /** Both folders, in the order the work that owns them would have cleared them. */
    val ALL = listOf(SOURCE_SCAN, IMPORT)

    /** The folder itself, whether or not it exists yet. */
    fun dir(context: Context, name: String): File = File(context.cacheDir, name)

    /** Deletes both folders; answers how many of them were there. Called at start, off the main thread. */
    fun sweep(context: Context): Int = ALL.count { name ->
        // deleteRecursively answers true for a folder that was never there too, so existence is asked first: the
        // number this answers is what the start took away, not how many deletes returned true.
        val folder = dir(context, name)
        folder.exists() && folder.deleteRecursively()
    }
}
