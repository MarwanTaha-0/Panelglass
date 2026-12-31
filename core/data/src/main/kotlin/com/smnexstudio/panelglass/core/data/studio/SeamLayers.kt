package com.smnexstudio.panelglass.core.data.studio

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One seam unit as the app keeps it: the line it carries, the band it came from, and the translation.
 *
 * It is stored beside the page's own layers, so deleting a page takes its units with it and a chapter's export finds them
 * without a query. Nothing here is pixels: the layer the export draws is rendered from [target] at export time, which
 * keeps a font or a quality change from being baked into a file that was written under the old one.
 */
@Serializable
data class SeamLayer(
    /** The unit's own id, the one the engine's reply carried it under. */
    val id: String,
    /** The unit's line in the joined band's coordinates: left, top, right, bottom. */
    val box: List<Int>,
    val bandWidth: Int,
    val bandRows: Int,
    val seamRow: Int,
    val abovePageHeight: Int,
    /** What the engine read off the band, when it said; the source the unit stands for. */
    val source: String,
    /** The unit's line in the target language: what the export draws across the join. */
    val target: String,
) {
    /** The page above the join draws this many of the band's rows, counted from its bottom edge. */
    val aboveRows: Int get() = seamRow

    /** The page below the join draws the rest, counted from its top edge. */
    val belowRows: Int get() = bandRows - seamRow
}

/**
 * The seam layers of one page's directory: `pages/<key>/seam-<hash>.json`, one file per unit.
 *
 * A page carries at most one unit today, and the file is keyed by the unit's own id rather than by a position, so a
 * re-scan that finds the same unit writes over it and a unit that is gone is a file nothing reads. A page directory
 * that is deleted takes them with it, which is why they live here and not in a table.
 */
class SeamLayers(private val files: StudioFiles) {

    /** Every unit stored for [pageFile], in the order the files were found. */
    fun read(pageFile: String): List<SeamLayer> {
        val dir = files.file(pageFile).parentFile ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }
            .orEmpty()
            .sortedBy { it.name }
            .mapNotNull { file -> runCatching { json.decodeFromString<SeamLayer>(file.readText()) }.getOrNull() }
    }

    /** Writes [layer] for [pageFile], replacing the file the same unit wrote before. */
    fun write(pageFile: String, layer: SeamLayer) {
        val target = files.file(pathOf(pageFile, layer.id))
        target.parentFile?.mkdirs()
        // Written beside and moved into place: a half-written layer is a unit the export would draw from a broken file.
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.writeText(json.encodeToString(SeamLayer.serializer(), layer))
        if (!temp.renameTo(target)) {
            target.delete()
            temp.renameTo(target)
        }
    }

    /** Forgets every unit stored for [pageFile]: a re-read of the page decides its seams again. */
    fun clear(pageFile: String) {
        val dir = files.file(pageFile).parentFile ?: return
        dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }?.forEach { it.delete() }
    }

    companion object {
        private const val PREFIX = "seam-"
        private const val SUFFIX = ".json"

        /** The Studio-relative path of one unit's file. The id is hashed: it holds the engine's own punctuation. */
        fun pathOf(pageFile: String, id: String): String =
            StudioFiles.layer(pageFile, PREFIX + hash(id) + SUFFIX)

        /** A stable name for an id that holds ':', ',' and 'x', none of which belong in a file name. */
        private fun hash(id: String): String {
            var h = 0x811C9DC5.toInt()
            for (c in id) {
                h = h xor c.code
                h *= 0x01000193
            }
            return Integer.toHexString(h)
        }

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
