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

/** The theme's character line, e.g. "Comic · bold outlines". */
@Composable
fun themeTag(theme: AppTheme): String = when (theme.light) {
    AppTheme.PANEL_POP -> stringResource(R.string.theme_tag_panel_pop)
    AppTheme.SOFT_BLOOM -> stringResource(R.string.theme_tag_soft_bloom)
    AppTheme.PAPER_INK -> stringResource(R.string.theme_tag_paper_ink)
    else -> stringResource(R.string.theme_tag_default)
}

/**
 * The face a title is set in: the identity's heading face, which is the serif for Paper & Ink and the app's sans
 * everywhere else. Screens set their own fonts, so a title that wants the identity's face has to ask for it; asking
 * through this keeps the answer in one place instead of a Paper & Ink check at every title.
 */
@Composable
fun headingFont(): FontFamily =
    if (LocalAppTheme.current.light == AppTheme.PAPER_INK) FontFamily.Serif else Jakarta
