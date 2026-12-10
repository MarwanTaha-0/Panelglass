package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.core.model.FolderName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The series' own `ComicInfo.xml`, read from the folder at the moment a screen shows it.
 *
 * The app keeps its own copy of a series' details in its database, and a folder can be edited outside the app: a
 * summary written by hand, a genre added, a title fixed. Reading the file at display time means the screen shows what
 * the folder holds now rather than what it held the last time the app wrote something, which is what "the file is the
 * truth" means for a library the app only borrows.
 *
 * It reads and never writes. The file is looked for at the two depths Mihon uses, `local/<series>` and
 * `downloads/<source>/<series>`, matched by [FolderName.key] so a folder named slightly differently is still the same
 * series. A folder with no file, or a file that cannot be parsed, answers null and the caller falls back to what it
 * already had.
 */
@Singleton
class SeriesInfoFile @Inject constructor(private val tree: SourceTree) {

    /** The file's details for the series named [title] under [root], or null when there is no file to read. */
    suspend fun read(root: Uri, title: String): ComicInfo? = withContext(Dispatchers.IO) {
        val wanted = FolderName.key(title)
        if (wanted.isEmpty()) return@withContext null
        val folder = seriesFolder(root, wanted) ?: return@withContext null
        val file = runCatching { tree.children(folder) }.getOrNull().orEmpty()
            .firstOrNull { !it.directory && it.name.equals(COMIC_INFO, ignoreCase = true) }
            ?: return@withContext null
        val xml = runCatching { tree.read(file.uri, MAX_BYTES) }.getOrNull() ?: return@withContext null
        runCatching { ComicInfo.parse(xml) }.getOrNull()
    }

    /**
     * The series folder under [root].
     *
     * The walk stops at the series, so the chapters inside it are never listed: this reads one file, it does not scan.
     * [DEPTH] is what Mihon's own layout needs, `local/<series>` and `downloads/<source>/<series>`, with a folder or
     * two of slack for a source that groups its output by publisher; anything deeper is not a series this app wrote.
     */
    private suspend fun seriesFolder(root: Uri, wanted: String): Uri? {
        suspend fun walk(dir: Uri, depth: Int): Uri? {
            if (depth > DEPTH) return null
            val children = runCatching { tree.children(dir) }.getOrNull().orEmpty()
            children.firstOrNull { it.directory && FolderName.key(it.name) == wanted }?.let { return it.uri }
            for (child in children.filter { it.directory }) {
                walk(child.uri, depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 1)
    }

    private companion object {
        const val COMIC_INFO = "ComicInfo.xml"

        /** A `ComicInfo.xml` is a few kilobytes; a megabyte is already a file nobody meant to write here. */
        const val MAX_BYTES = 1_000_000

        /** How deep a series folder can sit under the picked folder. */
        const val DEPTH = 3
    }
}
