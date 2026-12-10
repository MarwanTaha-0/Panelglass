package com.smnexstudio.panelglass.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.smnexstudio.panelglass.core.model.AppTheme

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
    val error: Color,
    /**
     * What sits on [yellow]: the pill's lettering, a check mark, an icon on the accent. It cannot be [ink] in a dark
     * theme, because there the ink is the light colour and the accent is still a light accent; it is the tone the
     * accent itself needs under it.
     */
    val onAccent: Color,
    val tiles: List<Color>,
) {
    fun tileFor(name: String): Color = tiles[(name.hashCode() and 0x7fffffff) % tiles.size]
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
    error = Color(0xFFE5484D),
    onAccent = Color(0xFF0A1019),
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
    error = Color(0xFFFF3B30),
    onAccent = Color(0xFF111318),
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
    inkSoft = Color(0xFF7B6E93),
    inkFaint = Color(0xFFA59AB8),
    yellow = Color(0xFFB7A8F0), // Lavender
    yellowDeep = Color(0xFF9C87E8), // Deep lavender
    yellowTint = Color(0xFFF3EEFF),
    orange = Color(0xFF9C87E8),
    sky = Color(0xFFEDE7FA),
    skyDeep = Color(0xFF9C87E8),
    error = Color(0xFFE5484D),
    onAccent = Color.White,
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
    error = Color(0xFFB33A3A),
    onAccent = Color(0xFF211E1A),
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
    error = Color(0xFFFF6B6E),
    onAccent = Color(0xFF14120E),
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
    error = Color(0xFFFF4B40),
    onAccent = Color(0xFF0B0C10),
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
    error = Color(0xFFFF7A85),
    onAccent = Color(0xFF170F2B),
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
    error = Color(0xFFD9736F),
    onAccent = Color(0xFF121211),
    tiles = listOf(
        Color(0xFF232220), Color(0xFF2A2724), Color(0xFF312D29),
    ),
)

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
    val Ink: Color @Composable get() = LocalPanelglassColors.current.ink
    val InkRaised: Color @Composable get() = LocalPanelglassColors.current.inkRaised
    val InkSoft: Color @Composable get() = LocalPanelglassColors.current.inkSoft
    val InkFaint: Color @Composable get() = LocalPanelglassColors.current.inkFaint
    val Bg: Color @Composable get() = LocalPanelglassColors.current.bg
    val Card: Color @Composable get() = LocalPanelglassColors.current.card
    val Border: Color @Composable get() = LocalPanelglassColors.current.border
    val Error: Color @Composable get() = LocalPanelglassColors.current.error
    val OnAccent: Color @Composable get() = LocalPanelglassColors.current.onAccent
    val Tiles: List<Color> @Composable get() = LocalPanelglassColors.current.tiles

    @Composable
    fun tileFor(name: String): Color = LocalPanelglassColors.current.tileFor(name)
}
