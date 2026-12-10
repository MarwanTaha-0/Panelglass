package com.smnexstudio.panelglass.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.smnexstudio.panelglass.core.model.AppTheme

/**
 * The name and one-line character of a theme, in the app's language.
 *
 * The four identities are named, not translated: "Panel Pop" stays "Panel Pop" in Arabic. Only the tone word is a
 * word, so only the tone is asked of the translations.
 */
@Composable
fun themeName(theme: AppTheme): String {
    val name = when (theme.light) {
        AppTheme.PANEL_POP -> stringResource(R.string.theme_name_panel_pop)
        AppTheme.SOFT_BLOOM -> stringResource(R.string.theme_name_soft_bloom)
        AppTheme.PAPER_INK -> stringResource(R.string.theme_name_paper_ink)
        else -> stringResource(R.string.theme_default)
    }
    return if (theme.dark) "$name · ${stringResource(R.string.theme_tone_dark)}" else name
}

/**
 * The theme's character line, e.g. "Comic · bold outlines", with the tone on the end when the theme is a night one.
 *
 * The tone belongs here rather than only in the name: the grid shows each identity twice, so a line that said nothing
 * about the tone would read the same on two different cards, and nothing on the card would tell them apart by ear or by
 * a test's text match. The identity itself is still named on the line above it.
 */
@Composable
fun themeTag(theme: AppTheme): String {
    val character = when (theme.light) {
        AppTheme.PANEL_POP -> stringResource(R.string.theme_tag_panel_pop)
        AppTheme.SOFT_BLOOM -> stringResource(R.string.theme_tag_soft_bloom)
        AppTheme.PAPER_INK -> stringResource(R.string.theme_tag_paper_ink)
        else -> stringResource(R.string.theme_tag_default)
    }
    return if (theme.dark) "$character · ${stringResource(R.string.theme_tone_dark)}" else character
}

/**
 * The face a title is set in: the identity's heading face, which is the serif for Paper & Ink and the app's sans
 * everywhere else. Screens set their own fonts, so a title that wants the identity's face has to ask for it; asking
 * through this keeps the answer in one place instead of a Paper & Ink check at every title.
 */
@Composable
fun headingFont(): FontFamily =
    if (LocalAppTheme.current.light == AppTheme.PAPER_INK) FontFamily.Serif else Jakarta
