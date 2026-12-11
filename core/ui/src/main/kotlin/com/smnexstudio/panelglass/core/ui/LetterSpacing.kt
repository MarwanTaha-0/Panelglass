package com.smnexstudio.panelglass.core.ui

import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em

/**
 * Letter spacing, which Arabic does not take.
 *
 * Spacing a joined script apart breaks the joins: "حفظ" spaced becomes three disconnected shapes, and every heading and
 * primary button in the app is drawn with a little of it (the theme's `labelMedium` carries 0.08 em, the section labels
 * and the pills carry their own). The amount is right for a Latin label and wrong for an Arabic one, so the label itself
 * decides.
 *
 * The check is on the script of the text rather than on the UI's language: an English series name in an Arabic screen is
 * still Latin, and a label that keeps an Arabic name inside it is still Arabic where it matters.
 */
fun hasArabicScript(text: String): Boolean = text.any { c ->
    c.code in 0x0600..0x06FF || // Arabic
        c.code in 0x0750..0x077F || // Arabic Supplement
        c.code in 0x08A0..0x08FF || // Arabic Extended-A
        c.code in 0xFB50..0xFDFF || // Arabic Presentation Forms-A
        c.code in 0xFE70..0xFEFF // Arabic Presentation Forms-B
}

/** [em] of letter spacing, or none at all when [text] is written in a script that joins its letters. */
fun letterSpacingFor(text: String, amountEm: Float): TextUnit = if (hasArabicScript(text)) 0.em else amountEm.em
