package com.smnexstudio.panelglass.core.data.studio

import com.smnexstudio.panelglass.core.model.BubbleStyle
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.TextLine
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
/** Which side of the join one page draws: the unit straddles two pages, and each draws only its own half. */
@Serializable
enum class SeamLayerRole {
    /** The page above the join: it draws the rows up to the seam, at its bottom edge. */
    ABOVE,

    /** The page below the join: it draws the rows from the seam on, at its top edge. */
    BELOW,
}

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
    /** Which page of the two this file belongs to. */
    val role: SeamLayerRole = SeamLayerRole.ABOVE,
    /**
     * The colour the unit's lettering sat on, ARGB. The export fills the strip with it before lettering, so the source
     * text the page gave up is covered rather than showing through under its translation. 0 draws nothing under the text.
     */
    val fillColor: Int = 0,
    /**
     * The cleaned pixels of this half, as a page-relative PNG: what the join's own balloon looked like after the page's
     * cleaner ran on the unit's canvas.
     *
     * Null on every layer written before the canvas existed, and on a unit whose canvas could not be cleaned: the export
     * then draws [fillColor] under the lettering, which is what it always did.
     */
    val cleanFile: String? = null,
    /**
     * The cleaned pixels of the upper half, whatever page this layer is read from.
     *
     * A unit is one line set once over the balloon and then cut, so the page that draws it needs both halves of the
     * cleaned balloon - not only the half beside itself. With one half the band the line is set on is half transparent,
     * the fit reads the paper it can see as the whole balloon, and each page letters the whole line inside its own half:
     * the same line printed twice, which is the defect the whole seam pass exists to remove. Null on every layer written
     * before the halves were named together, and the export then draws the one half it has.
     */
    val aboveHalf: String? = null,
    /** The cleaned pixels of the lower half, as [aboveHalf]. */
    val belowHalf: String? = null,
    /**
     * The columns the unit's canvas was cut at, as `left, top, right, bottom` in the band's own coordinates, or null for
     * the whole band width.
     *
     * The unit is read, cleaned and drawn as one balloon, and the canvas is that balloon's own box with a margin around
     * it - not the page's full width. Null on every layer written before the canvas was cut that way: the export then
     * draws the half where it always did and letters the unit's own box.
     */
    val crop: List<Int>? = null,
    /**
     * The lines the reader found for the element, as a page's own bubble keeps them.
     *
     * A unit is a bubble of its page: the reader's lines are what a page bubble is lettered from, and the size it is
     * lettered at is the average of their heights. The unit used to carry one line - its whole box - so a balloon of
     * three lines handed the export a glyph three times a page bubble's, and a short Arabic line grew until it left the
     * balloon. Kept here so the unit is lettered by the same numbers a page bubble is, with no case of its own.
     *
     * The boxes are the reader's own, in each page's rows and columns; only their sizes are read for the lettering.
     */
    val lines: List<TextLine>? = null,
    /**
     * The size the source's own lines measured, in page pixels: the average height of the lettering the join cut.
     *
     * It is what the export letters the unit at, the same way a page's bubble is lettered at the size the reader gave
     * it. [box] is the element, and on a balloon of several lines it is the whole text block - a hundred and ten rows
     * for three lines - so reading the box as one glyph handed a short Arabic line a ceiling three times a normal
     * bubble's, and it grew until it left the balloon.
     *
     * Null on every layer written before this existed: the export then estimates from the box, conservatively, and the
     * readable floor recovers a unit that estimate makes too small.
     */
    val glyphPx: Float? = null,
    /**
     * The balloon's own columns, `left, right`, in the same band columns as [box] - the space the line is lettered in.
     *
     * [crop] carries the margin the cleaner's grow needs around the outline; the lettering stays inside the balloon, not
     * inside the margin. Every column on this class is a band column, never a page column and never a crop-relative one:
     * one space for [box], [crop] and this, and the page's own offset is the export's [crop] alone.
     */
    val balloon: List<Int>? = null,
    /**
     * The kind of element the unit is - a balloon, a caption, free text - as the page's own bubble had it.
     *
     * A page's bubbles are lettered by their kind, and the unit is one of them: stored as the enum's name, and read as a
     * balloon on every layer written before this existed.
     */
    val kind: String = "ENCLOSED",
    /**
     * The language this line was translated into. A line drawn for another language is not this export's line, so a
     * layer whose target does not match the export is not drawn at all - the page is exported as it is rather than with
     * a line in the wrong language over it.
     */
    val tgt: String = "",
    /**
     * The balloon's own outline, in the band's coordinates - the shape the line is lettered inside.
     *
     * A page's bubble carries its outline and the renderer fits the line into it; the unit's shape was rebuilt at export
     * as the four corners of its box, so a line fitted into an oval was fitted into a rectangle. Stored here by the pass
     * that traced it, mapped the way every other box on this class is: columns by the crop's left, rows split at the
     * seam. Null on a layer written before it was kept, and on a unit whose canvas held no balloon's paper.
     */
    val polygon: List<Pt>? = null,
    /**
     * The style the line is lettered with, as the page's own bubble keeps it: font, size, colours, outline.
     *
     * Null on a layer written before it was kept, and the export then takes the style of the page's bubble that covers
     * the unit - which is what it always did, and what a page whose bubble was given up cannot do at all.
     */
    val style: BubbleStyle? = null,
) {
    /** The page above the join draws this many of the band's rows, counted from its bottom edge. */
    val aboveRows: Int get() = seamRow

    /** The page below the join draws the rest, counted from its top edge. */
    val belowRows: Int get() = bandRows - seamRow

    /** The rows this page draws, from its own edge. */
    val rows: Int get() = if (role == SeamLayerRole.ABOVE) aboveRows else belowRows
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

    /**
     * The halves of the cleaned balloon this layer is drawn from, in the order they are drawn.
     *
     * One place, because two callers have to agree: the export draws these halves, and the pass decides whether a stored
     * unit is already answered by counting them. A layer names its halves; a layer written before they were named
     * together names neither and still has both files beside its two pages, so each side falls back to the path the pass
     * stores it at. A half whose file is not on disk is not drawn, and is not counted - the two answers have to be the
     * same number, or a unit is answered for halves it does not have and never read again.
     */
    fun halves(layer: SeamLayer, hostFile: String?, belowFile: String?): List<Pair<String, SeamLayerRole>> {
        fun onDisk(path: String?) = path?.takeIf { files.file(it).isFile }
        // Per side: the half the layer names when that file is there, and the path the pass stores it at when it is not.
        // A name pointing at a file that is gone is not a half; the file beside the page is.
        val above = onDisk(layer.aboveHalf) ?: onDisk(hostFile?.let { cleanPathOf(it, layer.id, SeamLayerRole.ABOVE) })
        val below = onDisk(layer.belowHalf) ?: onDisk(belowFile?.let { cleanPathOf(it, layer.id, SeamLayerRole.BELOW) })
        val drawn = listOfNotNull(
            above?.let { it to SeamLayerRole.ABOVE },
            below?.let { it to SeamLayerRole.BELOW },
        )
        if (drawn.isNotEmpty()) return drawn
        // A layer that has neither beside its pages still carries the one half it was written with: that is the layer
        // 0.10.4 wrote, and it is the half the export falls back to.
        val own = onDisk(layer.cleanFile) ?: return emptyList()
        return listOf(own to layer.role)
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

    /**
     * Forgets one unit's layer for [pageFile], leaving the page's other units where they are.
     *
     * A unit is drawn on two pages - the page above the join and the page below it - so a unit that ends up with no
     * line has to be taken off both, or one page draws a half of a line the other never drew.
     */
    fun remove(pageFile: String, id: String) {
        files.file(pathOf(pageFile, id)).delete()
    }

    companion object {
        private const val PREFIX = "seam-"
        private const val SUFFIX = ".json"

        /** The Studio-relative path of one unit's file. The id is hashed: it holds the engine's own punctuation. */
        fun pathOf(pageFile: String, id: String): String =
            StudioFiles.layer(pageFile, PREFIX + hash(id) + SUFFIX)

        /**
         * The Studio-relative path of one half's cleaned pixels: beside the unit's own file, named from the same hash.
         *
         * Derived from [pathOf] so the two can never disagree about which unit they belong to, and stable across runs so a
         * re-run overwrites its half instead of leaving the last one to be found first.
         */
        fun cleanPathOf(pageFile: String, id: String, role: SeamLayerRole): String =
            StudioFiles.layer(pageFile, PREFIX + hash(id) + "-clean-" + role.name.lowercase() + ".png")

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
