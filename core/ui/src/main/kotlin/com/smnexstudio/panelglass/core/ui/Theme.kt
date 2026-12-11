package com.smnexstudio.panelglass.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.smnexstudio.panelglass.core.model.AppTheme
import kotlin.math.roundToInt

/** Plus Jakarta Sans (OFL, `core/ui/PlusJakartaSans-OFL.txt`), one variable file instanced at the five weights in use. */
@OptIn(ExperimentalTextApi::class)
val Jakarta: FontFamily = FontFamily(
    listOf(400, 500, 600, 700, 800).map { w ->
        Font(R.font.plus_jakarta_sans, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

private fun typographyFor(theme: AppTheme): Typography {
    val headingFont = if (theme.light == AppTheme.PAPER_INK) FontFamily.Serif else Jakarta
    fun style(size: Int, weight: Int, line: Int = size + 6) =
        TextStyle(fontFamily = headingFont, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp)
    fun body(size: Int, weight: Int, line: Int = size + 6) =
        TextStyle(fontFamily = Jakarta, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp)

    return Typography(
        displaySmall = style(28, 800, 34),
        headlineSmall = style(22, 800, 28),
        titleLarge = style(20, 800, 26),
        titleMedium = style(17, 700, 22),
        titleSmall = body(15, 600, 20),
        bodyLarge = body(15, 500, 22),
        bodyMedium = body(14, 500, 20),
        bodySmall = body(12, 500, 16),
        labelLarge = body(14, 700, 20),
        labelMedium = body(12, 700, 16).copy(letterSpacing = 0.08.em),
        labelSmall = body(11, 600, 14),
    )
}

private fun shapesFor(theme: AppTheme): Shapes = when (theme.light) {
    AppTheme.PANEL_POP -> Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(10.dp),
        medium = RoundedCornerShape(10.dp),
        large = RoundedCornerShape(12.dp),
        extraLarge = RoundedCornerShape(14.dp),
    )
    AppTheme.SOFT_BLOOM -> Shapes(
        extraSmall = RoundedCornerShape(14.dp),
        small = RoundedCornerShape(18.dp),
        medium = RoundedCornerShape(22.dp),
        large = RoundedCornerShape(28.dp),
        extraLarge = RoundedCornerShape(32.dp),
    )
    AppTheme.PAPER_INK -> Shapes(
        extraSmall = RoundedCornerShape(2.dp),
        small = RoundedCornerShape(4.dp),
        medium = RoundedCornerShape(4.dp),
        large = RoundedCornerShape(6.dp),
        extraLarge = RoundedCornerShape(8.dp),
    )
    else -> Shapes(
        extraSmall = RoundedCornerShape(10.dp),
        small = RoundedCornerShape(14.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )
}

/**
 * The same typography with every style laid out in [direction].
 *
 * A Text that is given a `style` uses that style and not [LocalTextStyle], so a theme that set only the local left every
 * line drawn through `MaterialTheme.typography` laid out by its first strong character: the import sheet's "PNG, JPEG,
 * WebP or AVIF" note read its list backwards in Arabic. The direction has to sit on the styles too.
 */
private fun Typography.directed(direction: TextDirection): Typography = copy(
    displayLarge = displayLarge.copy(textDirection = direction),
    displayMedium = displayMedium.copy(textDirection = direction),
    displaySmall = displaySmall.copy(textDirection = direction),
    headlineLarge = headlineLarge.copy(textDirection = direction),
    headlineMedium = headlineMedium.copy(textDirection = direction),
    headlineSmall = headlineSmall.copy(textDirection = direction),
    titleLarge = titleLarge.copy(textDirection = direction),
    titleMedium = titleMedium.copy(textDirection = direction),
    titleSmall = titleSmall.copy(textDirection = direction),
    bodyLarge = bodyLarge.copy(textDirection = direction),
    bodyMedium = bodyMedium.copy(textDirection = direction),
    bodySmall = bodySmall.copy(textDirection = direction),
    labelLarge = labelLarge.copy(textDirection = direction),
    labelMedium = labelMedium.copy(textDirection = direction),
    labelSmall = labelSmall.copy(textDirection = direction),
)

/**
 * The same typography with no letter spacing at all, for a screen laid out in a script that joins its letters.
 *
 * The styles carry their own spacing - `labelMedium` has 0.08 em, which is the right amount for a Latin label and breaks
 * an Arabic one apart - and a Text handed a style keeps that style's spacing, so zeroing it here is the only place that
 * reaches every line drawn through `MaterialTheme.typography`.
 */
private fun Typography.unspaced(): Typography = copy(
    displayLarge = displayLarge.copy(letterSpacing = 0.em),
    displayMedium = displayMedium.copy(letterSpacing = 0.em),
    displaySmall = displaySmall.copy(letterSpacing = 0.em),
    headlineLarge = headlineLarge.copy(letterSpacing = 0.em),
    headlineMedium = headlineMedium.copy(letterSpacing = 0.em),
    headlineSmall = headlineSmall.copy(letterSpacing = 0.em),
    titleLarge = titleLarge.copy(letterSpacing = 0.em),
    titleMedium = titleMedium.copy(letterSpacing = 0.em),
    titleSmall = titleSmall.copy(letterSpacing = 0.em),
    bodyLarge = bodyLarge.copy(letterSpacing = 0.em),
    bodyMedium = bodyMedium.copy(letterSpacing = 0.em),
    bodySmall = bodySmall.copy(letterSpacing = 0.em),
    labelLarge = labelLarge.copy(letterSpacing = 0.em),
    labelMedium = labelMedium.copy(letterSpacing = 0.em),
    labelSmall = labelSmall.copy(letterSpacing = 0.em),
)

/**
 * The Material 3 scheme for a palette: the one place a [PanelglassColors] becomes the colours Material components
 * read, so the app theme and the private window cannot drift apart.
 */
internal fun schemeFor(colors: PanelglassColors, dark: Boolean): ColorScheme {
    val onAccent = colors.onAccent
    return if (dark) darkColorScheme(
        primary = colors.yellow,
        onPrimary = onAccent,
        primaryContainer = colors.yellowTint,
        onPrimaryContainer = colors.ink,
        secondary = colors.skyDeep,
        onSecondary = colors.ink,
        secondaryContainer = colors.sky,
        onSecondaryContainer = colors.ink,
        tertiary = colors.orange,
        onTertiary = colors.card,
        background = colors.bg,
        onBackground = colors.ink,
        surface = colors.card,
        onSurface = colors.ink,
        surfaceVariant = colors.bg,
        onSurfaceVariant = colors.inkSoft,
        surfaceContainer = colors.card,
        surfaceContainerLow = colors.card,
        surfaceContainerHigh = colors.card,
        surfaceContainerHighest = colors.card,
        outline = colors.inkFaint,
        outlineVariant = colors.border,
        error = colors.error,
        onError = colors.card,
        // The dimming layer, not a text colour. Material paints a modal sheet's scrim from this at 32% over the
        // screen behind it, and every dark theme's ink is near-white: a scrim built from it washed the screen out
        // instead of darkening it. Black is what a scrim means in both schemes.
        scrim = Color.Black,
    ) else lightColorScheme(
        primary = colors.yellow,
        onPrimary = onAccent,
        primaryContainer = colors.yellowTint,
        onPrimaryContainer = colors.ink,
        secondary = colors.skyDeep,
        onSecondary = colors.ink,
        secondaryContainer = colors.sky,
        onSecondaryContainer = colors.ink,
        tertiary = colors.orange,
        onTertiary = colors.card,
        background = colors.bg,
        onBackground = colors.ink,
        surface = colors.card,
        onSurface = colors.ink,
        surfaceVariant = colors.bg,
        onSurfaceVariant = colors.inkSoft,
        surfaceContainer = colors.card,
        surfaceContainerLow = colors.card,
        surfaceContainerHigh = colors.card,
        surfaceContainerHighest = colors.card,
        outline = colors.inkFaint,
        outlineVariant = colors.border,
        error = colors.error,
        onError = colors.card,
        // The dimming layer, not a text colour. Material paints a modal sheet's scrim from this at 32% over the
        // screen behind it, and every dark theme's ink is near-white: a scrim built from it washed the screen out
        // instead of darkening it. Black is what a scrim means in both schemes.
        scrim = Color.Black,
    )
}

/** Theme-aware Material 3 wrapper supporting Default, Panel Pop, Soft Bloom, and Paper & Ink. */
@Composable
fun PanelglassTheme(theme: AppTheme = AppTheme.DEFAULT, content: @Composable () -> Unit) {
    val colors = colorsFor(theme)
    // Kept for as long as the theme and the direction are: these are static composition locals, so a new instance
    // invalidates the whole tree under them. Building them on every recomposition of the caller - which is every
    // settings write at the root - recomposed every screen in the app for a value that had not changed.
    val scheme = remember(colors, theme.dark) { schemeFor(colors, theme.dark) }

    // Every line follows the screen's own direction, not the direction of its first strong word. Compose lays a
    // paragraph out by its first strong character, so a line that opens with a Latin name - a model, a folder path, a
    // list of keyboard shortcuts - was laid out left to right inside an Arabic screen and read its list backwards: the
    // first item sat at the left and an Arabic reader met the last one first. A line whose own content must decide can
    // still say so, which is what the translation-notes field does.
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextDirection.Rtl else TextDirection.Ltr

    CompositionLocalProvider(
        LocalPanelglassColors provides colors,
        LocalAppTheme provides theme,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            // The styles carry the direction as well as the local, because a Text handed its own `style` - which is what
            // every line drawn through MaterialTheme.typography does - keeps that style instead of the local one.
            // A right-to-left screen joins its letters: the styles' own spacing would pull them apart.
            typography = remember(theme, direction) {
                typographyFor(theme).directed(direction).let { if (direction == TextDirection.Rtl) it.unspaced() else it }
            },
            shapes = remember(theme) { shapesFor(theme) },
        ) {
            CompositionLocalProvider(
                LocalTextStyle provides LocalTextStyle.current.copy(textDirection = direction),
                content = content,
            )
        }
    }
}

/** Dynamic corner radii per theme. */
object Radii {
    val card: Dp @Composable get() = when (LocalAppTheme.current.light) {
        AppTheme.PANEL_POP -> 10.dp
        AppTheme.SOFT_BLOOM -> 22.dp
        AppTheme.PAPER_INK -> 2.dp
        else -> 16.dp
    }
    val row: Dp @Composable get() = when (LocalAppTheme.current.light) {
        AppTheme.PANEL_POP -> 10.dp
        AppTheme.SOFT_BLOOM -> 18.dp
        AppTheme.PAPER_INK -> 2.dp
        else -> 14.dp
    }
    val pill: Dp @Composable get() = when (LocalAppTheme.current.light) {
        AppTheme.PANEL_POP -> 10.dp
        AppTheme.SOFT_BLOOM -> 24.dp
        AppTheme.PAPER_INK -> 4.dp
        else -> 24.dp
    }
    val round: Dp = 999.dp
}

/**
 * Theme-specific screen ground texture / gradient (halftone dots for Panel Pop, diffused aura for Soft Bloom).
 *
 * Each dark version keeps the identity's texture on its own ground: the comic's dot grid turns cream on near-black,
 * the bloom's aura glows over plum. A dark version that dropped the texture would no longer be the same theme.
 */
fun Modifier.themeBackground(theme: AppTheme): Modifier = when (theme.light) {
    // The halftone grid is one repeating tile (two staggered rows) painted as a single shader rect. Drawing the
    // ~2,000 dots a phone screen holds as individual circles cost ~50 ms of display-list recording per frame,
    // and the screen redraws on every frame of a transition or scroll.
    AppTheme.PANEL_POP -> this.drawWithCache {
        val dotRadiusPx = 1.25.dp.toPx()
        val tileW = 14.dp.toPx().roundToInt().coerceAtLeast(2)
        val stepPx = tileW.toFloat()
        val rowPx = stepPx * 0.866f
        val tileH = (rowPx * 2).roundToInt().coerceAtLeast(2)
        val tile = ImageBitmap(tileW, tileH)
        val paint = Paint().apply {
            color = if (theme.dark) Color(0x1CF2EEE0) else Color(0x18111318)
            isAntiAlias = true
        }
        Canvas(tile).apply {
            // Row 0 sits at x = 0 (its dot straddles the tile edge, so paint both halves); row 1 is offset half a step.
            drawCircle(Offset(0f, stepPx / 2), dotRadiusPx, paint)
            drawCircle(Offset(stepPx, stepPx / 2), dotRadiusPx, paint)
            drawCircle(Offset(stepPx / 2, stepPx / 2 + rowPx), dotRadiusPx, paint)
        }
        val dots = ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
        val ground = if (theme.dark) Color(0xFF121319) else Color(0xFFFFF6E9)
        onDrawBehind {
            drawRect(ground)
            drawRect(dots)
        }
    }
    AppTheme.SOFT_BLOOM -> this.drawBehind {
        if (theme.dark) {
            drawRect(Color(0xFF171225))
            val nightGlow = Brush.radialGradient(
                colors = listOf(Color(0x40A78BEF), Color(0x24FF9E7A), Color.Transparent),
                center = Offset(size.width * 0.82f, 0f),
                radius = size.width * 0.95f,
            )
            drawRect(nightGlow)
        } else {
            drawRect(Color(0xFFFBF6FF))
            val glowBrush = Brush.radialGradient(
                colors = listOf(Color(0x30E2D4FB), Color(0x18FFD8C9), Color.Transparent),
                center = Offset(size.width * 0.82f, 0f),
                radius = size.width * 0.95f,
            )
            drawRect(glowBrush)
        }
    }
    AppTheme.PAPER_INK -> this.background(if (theme.dark) Color(0xFF121211) else Color(0xFFF7F5F0))
    else -> this.background(if (theme.dark) Color(0xFF14120E) else Color(0xFFF7F5EF))
}
