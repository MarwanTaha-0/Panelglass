package com.smnexstudio.panelglass.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class RegionKind { ENCLOSED, CAPTION, FREE, SFX, IN_SCENE }

/** Whether a line's or region's text was read. Code decides on this, never on the text. */
@Serializable
enum class ReadState {
    READ,

    /**
     * The detector found a text box but OCR was skipped because the engine reads the crop itself (see
     * [EngineId.readsCrops]).
     */
    UNREAD,

    /**
     * A free-text box the detector is sure of but no recognizer could read (brush-lettered sound effects): never
     * translated, only erased when the user asked for sound effects to be replaced.
     */
    UNREADABLE,
}

/** One recognised line as produced by the detector stage, before clustering. */
@Serializable
data class TextLine(
    val bbox: IntRect,
    val text: String,
    val vertical: Boolean = false,
    val angle: Float = 0f,
    val confidence: Float = 1f,
    /** Glyph size when the recogniser knows it better than the box does (a whole-bubble reading spans several columns). */
    val fontSizePx: Float? = null,
    val state: ReadState = ReadState.READ,
) {
    companion object {
        /**
         * Filler text of an [ReadState.UNREAD] line: non-blank so clustering, classification and ordering keep it. Only
         * [state] says a line is unread; before it existed this text did, and Studio rows saved then still carry it.
         */
        const val UNREAD = "[unread]"

        /** Filler text of an [ReadState.UNREADABLE] line, for the same reason as [UNREAD]. */
        const val UNREADABLE = "[unreadable]"

        fun unread(bbox: IntRect, vertical: Boolean = false) = TextLine(bbox, UNREAD, vertical = vertical, state = ReadState.UNREAD)

        fun unreadable(bbox: IntRect) = TextLine(bbox, UNREADABLE, state = ReadState.UNREADABLE)
    }
}

/** A clustered, classified region of source text. This is the unit the engine and renderer work on. */
@Serializable
data class TextRegion(
    val bbox: IntRect,
    val mask: GlyphMask? = null,
    val kind: RegionKind,
    val angle: Float = 0f,
    val vertical: Boolean = false,
    val text: String,
    val bgColor: Int = 0xFFFFFFFF.toInt(),
    val fgColor: Int = 0xFF000000.toInt(),
    val lines: List<TextLine> = emptyList(),
    /** The balloon around this text when a detector found one: the space the translation may use, in page pixels. */
    val container: IntRect? = null,
    val state: ReadState = ReadState.READ,
    /** A Studio polygon explicitly set by the user; cleanup must not replace it with an inferred outline. */
    val preserveStudioPolygon: Boolean = false,
    /**
     * A line that crosses a page join, sent with its page but never one of the page's own items.
     *
     * The flag keeps the rules that belong to a bubble off it: it is not filed as the page's line, not cleaned, not one
     * of the page's positions, and never too short to ask about - a join's line is the chapter's, and the page above it
     * has already given its box up for it.
     */
    val seam: Boolean = false,
) {
    /** Built from [ReadState.UNREAD] lines: the engine reads this region from its crop. */
    val unread: Boolean get() = state == ReadState.UNREAD

    /** Built from a [ReadState.UNREADABLE] line: there is text here nothing could read; erase-only. */
    val unreadable: Boolean get() = state == ReadState.UNREADABLE

    /**
     * This region as saved before [state] existed, when the filler text alone marked it: a Studio row from then
     * decodes as [ReadState.READ] with the filler as its text. Regions saved since are returned as they are.
     */
    fun upgraded(): TextRegion = when {
        state != ReadState.READ -> this
        TextLine.UNREAD in text -> copy(state = ReadState.UNREAD, lines = lines.map { it.copy(state = ReadState.UNREAD) })
        text == TextLine.UNREADABLE -> copy(state = ReadState.UNREADABLE, lines = lines.map { it.copy(state = ReadState.UNREADABLE) })
        else -> this
    }

    companion object {
        /**
         * The general short-text rule on its own: what [tooShortToAsk] asks of a region, and what a seam unit's line no
         * balloon holds is asked, so the page's bubbles and the join are held to one rule rather than to two copies.
         */
        fun isTooShortToAsk(text: String, kind: RegionKind = RegionKind.ENCLOSED): Boolean {
            val trimmed = text.trim()
            val characters = trimmed.count { !it.isWhitespace() }
            return if (kind == RegionKind.SFX) characters < 2 else characters < 3 || trimmed.none { it.isLetter() }
        }

        /** A region the engine will read from its crop: [bbox] is also its balloon. */
        fun unread(bbox: IntRect, kind: RegionKind) = TextRegion(
            bbox = bbox, kind = kind, text = TextLine.UNREAD, lines = listOf(TextLine.unread(bbox)), container = bbox,
            state = ReadState.UNREAD,
        )
    }

    /**
     * Whether this bubble is too short to be worth a request: fewer than three characters once its spaces are taken
     * off, or not one letter among them at all.
     *
     * Marwan's rule, and it holds for the reader and for a batch alike: a bubble of one or two characters is left
     * exactly as the page drew it and never sent to an engine, and so is a bubble that is only digits, punctuation or
     * symbols however long it runs. What counts as a character here is any character that is not a space, so "ab " is
     * two and is short, and "abc" is three and is asked; digits and symbols are characters for the count but are not
     * letters, which is why "12:34" and "!!!" are short and "12" is short twice over.
     *
     * The floor for a sound effect is one character rather than two (see below), which is the only thing about it that
     * differs.
     *
     * A region the engine has to read from its picture has no text of its own, so it is never judged here: the crop is
     * what is asked about, and a picture is not short.
     *
     * A sound effect has its own floor, because it is drawn lettering rather than a sentence: one character is short and
     * is left alone, two are enough to ask about. ドン is the sound a page most often makes, and a lone ド is not a word
     * worth a call.
     */
    fun tooShortToAsk(): Boolean {
        // A seam's line is asked about however short it is: the page gave its box up for it, and a line left unasked is a
        // hole at the join that nothing else in the chapter fills.
        if (unread || seam) return false
        return isTooShortToAsk(text, kind)
    }

    val fontSizePx: Float
        get() {
            val hinted = lines.mapNotNull { it.fontSizePx }
            return when {
                hinted.isNotEmpty() -> hinted.average().toFloat()
                lines.isEmpty() -> (if (vertical) bbox.width else bbox.height).toFloat()
                vertical -> lines.map { it.bbox.width }.average().toFloat()
                else -> lines.map { it.bbox.height }.average().toFloat()
            }
        }
}

// No code builds or reads one today. Kept, not removed, by the owner's call.
/** Cached, engine-independent detection result for one image. */
@Serializable
data class DetectedPage(
    val width: Int,
    val height: Int,
    val regions: List<TextRegion>,
)
