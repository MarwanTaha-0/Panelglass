package com.smnexstudio.panelglass.core.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One seam unit as the app keeps its **state**: the two pages it joins, where it sits, and what became of it.
 *
 * The line itself is not here. A unit's text lives in the layer written beside its host page (`seam-<hash>.json`, see
 * `SeamLayers`), which is what the export draws from: one source for the drawing, so a font, a quality or a language
 * change never leaves two copies disagreeing. This row is what a list needs and a drawing does not - which unit, on
 * which two pages, failed how often, whether he accepted it, and when it last changed.
 *
 * The one exception is [sourceText]: a unit that failed before it ever had a file has nowhere else to keep the line it
 * was supposed to carry, and the list has to show something. It is cleared the moment a file is written.
 *
 * Both pages are foreign keys with `CASCADE`: deleting either page of a join deletes the unit, because a unit is about
 * two pages and is not a thing on its own.
 */
@Entity(
    tableName = "studio_seam",
    foreignKeys = [
        ForeignKey(
            entity = StudioPage::class, parentColumns = ["id"], childColumns = ["hostPageId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = StudioPage::class, parentColumns = ["id"], childColumns = ["belowPageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        // One row per unit: the id is the unit's own, and the host page is part of it, so a second row for the same unit
        // is a bug that would put two lines on one join - the database refuses it rather than letting the export draw both.
        Index(value = ["hostPageId", "unitId"], unique = true),
        Index("belowPageId"),
    ],
)
data class SeamRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /**
     * The unit's own key, the one the engine's reply carries it under: the host page and the element's box in the band.
     *
     * It names the layer file too, so a unit written twice replaces its file rather than adding one. Two different
     * joins cannot share it: the host page is part of it.
     */
    val unitId: String,
    /** The page above the join: it carries the unit and gives its box up for it. */
    val hostPageId: Long,
    /** The page below the join: it draws the other half of the same line. */
    val belowPageId: Long,
    /** The element's box in the band the scan joined, in the band's own pixels. */
    val boxLeft: Int,
    val boxTop: Int,
    val boxRight: Int,
    val boxBottom: Int,
    /** The band the box belongs to: its width and rows, and where the join sits inside it. */
    val bandWidth: Int,
    val bandRows: Int,
    val seamRow: Int,
    /** The upper page's height, which is what turns a band row into a row of that page. */
    val abovePageHeight: Int,
    /** Why the unit has no line, in the same encoding a page's failure uses; null when it has one. */
    val failed: String? = null,
    /** How many runs have left this unit without a line. Two or more is a unit that failed again after a retry. */
    val attempts: Int = 0,
    /** He answered for this unit: it is not an unfinished item and the export draws nothing for it. */
    val accepted: Boolean = false,
    /**
     * He answered that this unit is not wanted: it is not built again in this chapter, it is not an unfinished item, and
     * the export leaves the original balloon exactly as it was on both pages - no fill and no empty oval.
     *
     * Kept on the row, not in the run: the answer is about the chapter's own join, and a re-run of the same files reads
     * it here. A row whose pages have changed underneath it is a different join, and the pass drops the answer there.
     */
    val ignored: Boolean = false,
    /**
     * Whether the crossing sits in a balloon, decided once where both pages' balloons were in hand.
     *
     * It travels with the row because a retry has no plan and no read pass: the floor a unit's line is held to is one
     * letter inside a balloon and four on the art, and the page's own reader would have to be run again over both pages
     * to answer it a second time. A row written before this column existed answers true - the same safe direction the
     * pass takes for a boundary nothing judged.
     */
    @ColumnInfo(defaultValue = "1") val held: Boolean = true,
    /** The line the unit was supposed to carry, kept only while it has no layer file to keep it. */
    val sourceText: String? = null,
    /** When the row last changed, so a list can order by what is newest when it needs to. */
    val at: Long = 0,
)
