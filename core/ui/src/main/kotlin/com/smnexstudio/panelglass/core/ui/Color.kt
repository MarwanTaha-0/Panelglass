package com.smnexstudio.panelglass.core.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.smnexstudio.panelglass.core.model.AppTheme
import com.smnexstudio.panelglass.core.model.PrivateWindowTint

/** Full semantic color tokens for each theme. */
data class PanelglassColors(
    val bg: Color,
    val card: Color,
    val border: Color,
    val ink: Color,
    val inkRaised: Color,
    val inkSoft: Color,
    val inkFaint: Color,
    val yellow: Color,
    val yellowDeep: Color,
    val yellowTint: Color,
    val orange: Color,
    val sky: Color,
    val skyDeep: Color,
    /**
     * The ground of a seam unit's cell: a cool grey-blue, deliberately not the page tiles' warm paper.
     *
     * A unit is not a page and must not read as one, and it must not shout either: a low-chroma cold tint is what tells
     * the two apart at a glance in every palette. The badge keeps its own ground, so its lettering never reads against
     * this one.
     */
    val seamTint: Color,
    val error: Color,
    val tiles: List<Color>,
) {
    fun tileFor(name: String): Color = tiles[(name.hashCode() and 0x7fffffff) % tiles.size]

    /**
     * What sits on [yellow]: the pill's lettering, a check mark, an icon on the accent.
     *
     * Computed from the accent's own luminance rather than set by hand, because the hand-set value was wrong in exactly
     * the two palettes where the accent is pale (white on lavender read at 2.1:1, dark on indigo at 1.7:1): a light
     * accent needs dark lettering whatever the theme's own ink happens to be.
     */
    val onAccent: Color get() = readableOn(yellow)

    /**
     * The accent as *text* on the card. The accent is chosen to be a fill, and on a light ground a fill accent is too
     * pale to read as a word (the link teal measured 2.6:1, the lavender 2.1:1), so text asks for this instead: the same
     * hue walked toward the ink until it clears [TEXT_CONTRAST].
     */
    val accentText: Color get() = readableTextOn(skyDeep, listOf(card, bg))

    /** The same for [yellow], for the places that draw a word in the accent itself. */
    val accentTextOnYellow: Color get() = readableTextOn(yellow, listOf(card, bg))

    /** Error as text: the fill error is picked to be seen as a shape, not to be read as a sentence on a pale card. */
    val errorText: Color get() = readableTextOn(error, listOf(card, bg))

    /**
     * The one colour that means a thing cannot be undone, and nothing else in the app uses it.
     *
     * It has to be a red, not the theme's error walked into something calmer: deletion is the single action where a
     * distinct hue earns its place, and an action that reads like one more link is the failure this token exists to
     * prevent. Derived from the palette's own error so it keeps the theme's temperature, walked only as far as it must
     * be to clear [TEXT_CONTRAST] on both surfaces it can sit on, so no palette has to name a red of its own.
     */
    val danger: Color get() = readableTextOn(error, listOf(card, bg))

    /**
     * The quiet text: a section header, an unselected tab's name, a line under a field.
     *
     * [inkFaint] is the colour those were drawn in, and it is a hairline colour: 2.6:1 on a white card, well under the
     * 4.5:1 a sentence needs, and under the 3:1 even an icon needs. Walked from the same colour until it clears
     * [TEXT_CONTRAST] on every surface it can land on - the card, the ground behind it, and the tint a chip or a badge
     * is drawn on - so a theme keeps its own temperature instead of gaining a grey.
     */
    val mutedText: Color get() = readableTextOn(inkFaint, listOf(card, bg, yellowTint))
}

/** WCAG 2.1 contrast ratio between two opaque colours. */
internal fun contrastRatio(a: Color, b: Color): Float {
    val la = a.relativeLuminance()
    val lb = b.relativeLuminance()
    val lighter = maxOf(la, lb)
    val darker = minOf(la, lb)
    return (lighter + 0.05f) / (darker + 0.05f)
}

private fun Color.relativeLuminance(): Float {
    fun channel(c: Float): Float = if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).let { it * it * it }
    return 0.2126f * channel(red) + 0.7152f * channel(green) + 0.0722f * channel(blue)
}

/** Body text has to clear 4.5:1; anything less is not a legible sentence at 12-14 sp. */
internal const val TEXT_CONTRAST = 4.5f

/**
 * The lettering an accent needs under it: whichever of the ink and the paper reads better on it, so a pale accent gets
 * dark lettering and a deep one gets light lettering without a palette having to say which it is.
 */
internal fun readableOn(accent: Color): Color {
    val ink = Color(0xFF0A1019)
    return if (contrastRatio(ink, accent) >= contrastRatio(Color.White, accent)) ink else Color.White
}

/**
 * [colour] walked toward black (on a light ground) or toward white (on a dark one) in small steps until it clears
 * [TEXT_CONTRAST] against [ground]. Walking rather than replacing keeps the hue: a darkened teal still reads as the
 * theme's teal, which a switch to plain ink would not.
 */
/**
 * [colour] walked until it clears [TEXT_CONTRAST] against every one of [grounds]. Used where one colour can land on more
 * than one surface in the same screen, so the harder of the two decides and neither can end up under the line.
 */
internal fun readableTextOn(colour: Color, grounds: List<Color>): Color {
    var out = colour
    for (ground in grounds) out = readableText(out, ground)
    return out
}

internal fun readableText(colour: Color, ground: Color): Color {
    if (contrastRatio(colour, ground) >= TEXT_CONTRAST) return colour
    val toward = if (ground.relativeLuminance() > 0.5f) Color.Black else Color.White
    var step = 0.05f
    while (step <= 1f) {
        val mixed = Color(
            red = colour.red + (toward.red - colour.red) * step,
            green = colour.green + (toward.green - colour.green) * step,
            blue = colour.blue + (toward.blue - colour.blue) * step,
        )
        if (contrastRatio(mixed, ground) >= TEXT_CONTRAST) return mixed
        step += 0.05f
    }
    return toward
}

/** Default theme — warm off-white, yellow pill, ink text. */
val DefaultColors = PanelglassColors(
    bg = Color(0xFFF7F5EF),
    card = Color(0xFFFFFFFF),
    border = Color(0xFFEAE6DA),
    ink = Color(0xFF0A1019),
    inkRaised = Color(0xFF161E2B),
    inkSoft = Color(0xFF5B6472),
    inkFaint = Color(0xFF9AA2AD),
    yellow = Color(0xFFFCC336),
    yellowDeep = Color(0xFFE8A91E),
    yellowTint = Color(0xFFFFF8E8),
    orange = Color(0xFFEE6F11),
    sky = Color(0xFFA2D4E6),
    skyDeep = Color(0xFF5BA9C7),
    seamTint = Color(0xFFE3EDF2),
    error = Color(0xFFE5484D),
    tiles = listOf(
        Color(0xFFFFE9B8), Color(0xFFD5EEF7), Color(0xFFFFD9C2), Color(0xFFDDF3E1),
        Color(0xFFECE3FA), Color(0xFFFCE1EA), Color(0xFFE2ECFA), Color(0xFFEFF0C9),
    ),
)

/** Panel Pop — neo-brutalist comic: warm cream, white cards, near-black outlines, rotating red/blue/yellow. */
val PanelPopColors = PanelglassColors(
    bg = Color(0xFFFFF6E9),
    card = Color(0xFFFFFFFF),
    border = Color(0xFF111318),
    ink = Color(0xFF111318),
    inkRaised = Color(0xFF1D212A),
    inkSoft = Color(0xFF4A4E58),
    inkFaint = Color(0xFF7A7E88),
    yellow = Color(0xFFFFD23F), // Comic yellow
    yellowDeep = Color(0xFFE5B800),
    yellowTint = Color(0xFFFFF6D6),
    orange = Color(0xFFFF3B30), // Comic red
    sky = Color(0xFFFFD23F),
    skyDeep = Color(0xFF2F6FED), // Comic blue
    seamTint = Color(0xFFDCE9F5),
    error = Color(0xFFFF3B30),
    tiles = listOf(
        Color(0xFFFF3B30), // Red
        Color(0xFF2F6FED), // Blue
        Color(0xFFFFD23F), // Yellow
    ),
)

/** Soft Bloom — pastel, rounded: lavender-white, pale lilac border, deep plum text, lavender primary, mint & peach tiles. */
val SoftBloomColors = PanelglassColors(
    bg = Color(0xFFFBF6FF),
    card = Color(0xFFFFFFFF),
    border = Color(0xFFEFE7FB),
    ink = Color(0xFF2E2140),
    inkRaised = Color(0xFF3B2D52),
    inkSoft = Color(0xFF776A8F),
    inkFaint = Color(0xFFA59AB8),
    yellow = Color(0xFFB7A8F0), // Lavender
    yellowDeep = Color(0xFF9C87E8), // Deep lavender
    yellowTint = Color(0xFFF3EEFF),
    orange = Color(0xFF9C87E8),
    sky = Color(0xFFEDE7FA),
    skyDeep = Color(0xFF9C87E8),
    seamTint = Color(0xFFE6E9F7),
    error = Color(0xFFE5484D),
    tiles = listOf(
        Color(0xFFA6E3C4), // Mint
        Color(0xFFFFC9B3), // Peach
        Color(0xFFB7A8F0), // Lavender
    ),
)

/** Paper & Ink — minimal, editorial: warm paper, near-black ink, hairline pale tan dividers, muted indigo accent. */
val PaperInkColors = PanelglassColors(
    bg = Color(0xFFF7F5F0),
    card = Color(0xFFF7F5F0), // Flat paper surface, no raised cards
    border = Color(0xFFE4DFD3),
    ink = Color(0xFF211E1A),
    inkRaised = Color(0xFF332F2A),
    inkSoft = Color(0xFF6B6459),
    inkFaint = Color(0xFFA39C8E),
    yellow = Color(0xFF3A4562), // Muted indigo
    yellowDeep = Color(0xFF252D40),
    yellowTint = Color(0xFFEAE6DF),
    orange = Color(0xFF3A4562),
    sky = Color(0xFFEAE6DF),
    skyDeep = Color(0xFF3A4562),
    seamTint = Color(0xFFE2E6EA),
    error = Color(0xFFB33A3A),
    tiles = listOf(
        Color(0xFFEAE6DF), Color(0xFFE2DDD5), Color(0xFFD9D4CB),
    ),
)

/**
 * Default at night — the warm off-white becomes warm charcoal rather than a cold grey, so the yellow still reads as the
 * same signature accent on a page that is simply unlit. Text keeps a warm cast for the same reason; a neutral white on
 * this ground would turn the whole screen grey.
 */
val DefaultDarkColors = PanelglassColors(
    bg = Color(0xFF14120E),
    card = Color(0xFF1E1B16),
    border = Color(0xFF2E2A23),
    ink = Color(0xFFF4F0E6),
    inkRaised = Color(0xFFFFFDF7),
    inkSoft = Color(0xFFABA595),
    inkFaint = Color(0xFF7C766A),
    yellow = Color(0xFFFFD24A),
    yellowDeep = Color(0xFFF0B21F),
    yellowTint = Color(0xFF2A2418),
    orange = Color(0xFFFF8C42),
    sky = Color(0xFF2A3F49),
    skyDeep = Color(0xFF7FC0D6),
    seamTint = Color(0xFF1E2A31),
    error = Color(0xFFFF6B6E),
    tiles = listOf(
        Color(0xFF3A2F1D), Color(0xFF23353C), Color(0xFF3D2A22), Color(0xFF22322A),
        Color(0xFF2F2740), Color(0xFF3B2630), Color(0xFF24303F), Color(0xFF33341F),
    ),
)

/**
 * Panel Pop at night — comic noir: the ink ground goes near-black, but the outlines stay cream instead of going dark,
 * because the thick outline is what makes the theme what it is. The red, blue and yellow stay at print strength: they
 * are the theme's loudest voice and muting them for the dark version would leave a plain dark screen.
 */
val PanelPopDarkColors = PanelglassColors(
    bg = Color(0xFF121319),
    card = Color(0xFF1B1D25),
    border = Color(0xFFF2EEE0),
    ink = Color(0xFFF5F1E4),
    inkRaised = Color(0xFFFFFFFF),
    inkSoft = Color(0xFFB4B0A4),
    inkFaint = Color(0xFF8A8679),
    yellow = Color(0xFFFFD23F),
    yellowDeep = Color(0xFFFFC107),
    yellowTint = Color(0xFF2A2718),
    orange = Color(0xFFFF4B40),
    sky = Color(0xFFFFD23F),
    skyDeep = Color(0xFF6E9BFF),
    seamTint = Color(0xFF1B2530),
    error = Color(0xFFFF4B40),
    tiles = listOf(
        Color(0xFFFF4B40),
        Color(0xFF6E9BFF),
        Color(0xFFFFD23F),
    ),
)

/**
 * Soft Bloom at night — plum night: the lavender-white ground becomes deep violet, and the pastels become muted
 * mid-tones rather than the same pastels, which would glare on a dark ground. The lavender stays the accent so the
 * theme is recognisable.
 */
val SoftBloomDarkColors = PanelglassColors(
    bg = Color(0xFF171225),
    card = Color(0xFF201933),
    border = Color(0xFF2F2545),
    ink = Color(0xFFEDE7F8),
    inkRaised = Color(0xFFFBF7FF),
    inkSoft = Color(0xFFAC9EC8),
    inkFaint = Color(0xFF7E7099),
    yellow = Color(0xFFBFAEF6),
    yellowDeep = Color(0xFFA78BEF),
    yellowTint = Color(0xFF2A2140),
    orange = Color(0xFFA78BEF),
    sky = Color(0xFF2B2340),
    skyDeep = Color(0xFFA78BEF),
    seamTint = Color(0xFF20233A),
    error = Color(0xFFFF7A85),
    tiles = listOf(
        Color(0xFF2F4C40),
        Color(0xFF4C352B),
        Color(0xFF362A52),
    ),
)

/**
 * Paper & Ink at night — night paper: the flat editorial surface stays flat (no raised cards, as in daylight) and the
 * muted indigo becomes a pale slate, since indigo at its daylight weight disappears into a dark page.
 */
val PaperInkDarkColors = PanelglassColors(
    bg = Color(0xFF121211),
    card = Color(0xFF121211),
    border = Color(0xFF2B2925),
    ink = Color(0xFFECE8DE),
    inkRaised = Color(0xFFF7F4EC),
    inkSoft = Color(0xFFA8A296),
    inkFaint = Color(0xFF7B7568),
    yellow = Color(0xFFA8B6D8),
    yellowDeep = Color(0xFF8C9DC6),
    yellowTint = Color(0xFF232220),
    orange = Color(0xFFA8B6D8),
    sky = Color(0xFF232220),
    skyDeep = Color(0xFFA8B6D8),
    seamTint = Color(0xFF232A33),
    error = Color(0xFFD9736F),
    tiles = listOf(
        Color(0xFF232220), Color(0xFF2A2724), Color(0xFF312D29),
    ),
)

/**
 * The private window's own palette, and the only place in the app that uses it.
 *
 * He asked for the private window to be dark and visibly not the rest of the app, so it does not follow the theme he
 * picked: it is always a night, whatever identity the app is wearing behind it. Which night is now his to choose
 * ([com.smnexstudio.panelglass.core.model.PrivateWindowTint]), because the near-black he was shown turned out to be one
 * answer to a question that deserved four. The reader draws its chrome as a ground of [PanelglassColors.ink] with
 * [PanelglassColors.bg] type on it, so this palette keeps that relationship and only moves both ends to night: ink goes
 * to the chosen ground and bg stays the light type that sits on it. The yellow stays the app's accent, because the
 * window is still Panelglass, just shut.
 */
private val PrivateWindowBase = PanelglassColors(
    bg = Color(0xFFE9ECF1),
    card = Color(0xFF15181D),
    border = Color(0xFF2B3138),
    ink = Color(0xFF0B0D10),
    inkRaised = Color(0xFF1C2027),
    inkSoft = Color(0xFFA7AEB8),
    // The quiet line and the off-state glyphs of this window are drawn on the night itself, not on a pale card, so the
    // hairline is set for that ground: the four nights sit between 4.6:1 and 5.7:1 under this one.
    inkFaint = Color(0xFF949DA9),
    yellow = Color(0xFFFFD24A),
    yellowDeep = Color(0xFFF0B21F),
    yellowTint = Color(0xFF23262C),
    orange = Color(0xFFFF8C42),
    sky = Color(0xFF1B2A33),
    skyDeep = Color(0xFF7FC0D6),
    seamTint = Color(0xFF1B2430),
    error = Color(0xFFFF6B6E),
    tiles = listOf(
        Color(0xFF23262C), Color(0xFF1B2A33), Color(0xFF2A2230),
    ),
)

/** [t] of the way from [a] to [b]: how a shade is walked off the ground it sits on instead of being set by hand. */
private fun blend(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
)

/**
 * The private window's palette for [tint].
 *
 * Only the ground moves with the choice. The shades above it are walked from that ground by fixed amounts rather than
 * written out four times: four hand-tuned tables would be four places to keep in step, and the one nobody looks at is
 * the one that ends up with a card the same colour as its ground. The type, the accent and the error stay as they are,
 * so the four nights differ in exactly one thing, which is the thing he is choosing.
 */
fun privateWindowColors(tint: PrivateWindowTint): PanelglassColors {
    val ground = Color(tint.argb)
    return PrivateWindowBase.copy(
        ink = ground,
        card = blend(ground, Color.White, 0.05f),
        inkRaised = blend(ground, Color.White, 0.07f),
        sky = blend(ground, Color.White, 0.06f),
        border = blend(ground, Color.White, 0.13f),
    )
}

/**
 * Puts the private window's palette on everything inside while [enabled]. Nothing else in the app sees it: the palette
 * is scoped to the private window's own subtree, so an ordinary reader is untouched by its existence.
 */
@Composable
fun PrivateWindowPalette(
    enabled: Boolean,
    tint: PrivateWindowTint = PrivateWindowTint.DEFAULT,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val colors = privateWindowColors(tint)
    CompositionLocalProvider(
        LocalPanelglassColors provides colors,
        // The dark entry, so the components that branch on the theme's lightness draw their night shape here too.
        LocalAppTheme provides AppTheme.DEFAULT_DARK,
    ) {
        // Its own Material scheme as well: everything in this window is dark whatever the app's theme is, and a
        // component that reads colorScheme - the screen-translation disc's ground, its warning and its tick - was
        // drawing in the light app theme's colours on the window's near-black. Colours only: the typography and the
        // shapes stay the app's, because the defaults here are read from the theme outside.
        //
        // This palette runs the other way round from a theme's - [PanelglassColors.ink] is the ground the chrome is
        // drawn on and [PanelglassColors.bg] is the type that sits on it - so it is handed to the one scheme table
        // with those two back in a theme's roles. Read straight, the window would get a near-white background.
        MaterialTheme(colorScheme = schemeFor(colors.copy(bg = colors.card, ink = colors.bg), dark = true)) { content() }
    }
}

fun colorsFor(theme: AppTheme): PanelglassColors = when (theme.light) {
    AppTheme.PANEL_POP -> if (theme.dark) PanelPopDarkColors else PanelPopColors
    AppTheme.SOFT_BLOOM -> if (theme.dark) SoftBloomDarkColors else SoftBloomColors
    AppTheme.PAPER_INK -> if (theme.dark) PaperInkDarkColors else PaperInkColors
    else -> if (theme.dark) DefaultDarkColors else DefaultColors
}

val LocalPanelglassColors = staticCompositionLocalOf { DefaultColors }
val LocalAppTheme = compositionLocalOf { AppTheme.DEFAULT }

/** Design tokens dynamically bound to the active [LocalPanelglassColors]. */
object Tokens {
    val Yellow: Color @Composable get() = LocalPanelglassColors.current.yellow
    val YellowDeep: Color @Composable get() = LocalPanelglassColors.current.yellowDeep
    val YellowTint: Color @Composable get() = LocalPanelglassColors.current.yellowTint
    val Orange: Color @Composable get() = LocalPanelglassColors.current.orange
    val Sky: Color @Composable get() = LocalPanelglassColors.current.sky
    val SkyDeep: Color @Composable get() = LocalPanelglassColors.current.skyDeep
    val SeamTint: Color @Composable get() = LocalPanelglassColors.current.seamTint
    val Ink: Color @Composable get() = LocalPanelglassColors.current.ink
    val InkRaised: Color @Composable get() = LocalPanelglassColors.current.inkRaised
    val InkSoft: Color @Composable get() = LocalPanelglassColors.current.inkSoft
    val InkFaint: Color @Composable get() = LocalPanelglassColors.current.inkFaint
    val Bg: Color @Composable get() = LocalPanelglassColors.current.bg
    val Card: Color @Composable get() = LocalPanelglassColors.current.card
    val Border: Color @Composable get() = LocalPanelglassColors.current.border
    val Error: Color @Composable get() = LocalPanelglassColors.current.error
    val OnAccent: Color @Composable get() = LocalPanelglassColors.current.onAccent
    val AccentText: Color @Composable get() = LocalPanelglassColors.current.accentText
    val AccentTextOnYellow: Color @Composable get() = LocalPanelglassColors.current.accentTextOnYellow
    val ErrorText: Color @Composable get() = LocalPanelglassColors.current.errorText
    val MutedText: Color @Composable get() = LocalPanelglassColors.current.mutedText
    val Danger: Color @Composable get() = LocalPanelglassColors.current.danger
    val Tiles: List<Color> @Composable get() = LocalPanelglassColors.current.tiles

    @Composable
    fun tileFor(name: String): Color = LocalPanelglassColors.current.tileFor(name)
}
