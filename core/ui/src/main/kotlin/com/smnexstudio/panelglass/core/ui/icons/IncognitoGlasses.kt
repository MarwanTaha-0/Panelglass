package com.smnexstudio.panelglass.core.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Glasses under a hat: the incognito mark, drawn here because Material has no such glyph.
 *
 * Stroke only, at the weight of the line icons it sits beside, and no fills, so nothing closes up at 20 dp. The hat's
 * brim sits clear of the lenses on purpose: any lower and the two shapes merge into one blob at this size. It is the
 * mark he picked, and it is a real vector in the icon set rather than a drawing inside a frame, so every place that
 * needs it gets the same shape at any size.
 */
val IncognitoGlasses: ImageVector by lazy {
    ImageVector.Builder(
        name = "IncognitoGlasses",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        fun stroke() = SolidColor(Color.Black)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = path(
            stroke = stroke(), strokeLineWidth = STROKE, strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(x1, y1); lineTo(x2, y2)
        }
        fun lens(cx: Float, cy: Float) = path(
            stroke = stroke(), strokeLineWidth = STROKE,
        ) {
            moveTo(cx - LENS, cy)
            arcTo(LENS, LENS, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx + LENS, y1 = cy)
            arcTo(LENS, LENS, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx - LENS, y1 = cy)
            close()
        }
        // The hat: brim, two sides, crown. Then the two lenses and the bridge between them.
        line(3.84f, 7.2f, 20.16f, 7.2f)
        line(8.64f, 7.2f, 9.6f, 1.92f)
        line(15.36f, 7.2f, 14.4f, 1.92f)
        line(9.6f, 1.92f, 14.4f, 1.92f)
        lens(6.96f, 15.36f)
        lens(17.04f, 15.36f)
        line(11.16f, 14.9f, 12.84f, 14.9f)
    }.build()
}

private const val LENS = 4.2f
private const val STROKE = 1.8f
