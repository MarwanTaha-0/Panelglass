package com.smnexstudio.panelglass.core.model

/**
 * The eight looks the app offers: four designed identities, each in a light and a dark version.
 *
 * The tone is part of the stored id (`panel_pop_dark`) rather than a second setting, so the choice keeps the one
 * DataStore key it has always had, and a value written before the dark versions existed (`panel_pop`) still reads as
 * the light version of the same identity instead of falling back to Default.
 *
 * [light] is what the typography, shapes, radii and background texture are chosen from: a dark version is the same
 * identity in another light, not a different design, so those stay in one place and only the colours change.
 */
enum class AppTheme(val id: String) {
    DEFAULT("default"),
    DEFAULT_DARK("default_dark"),
    PANEL_POP("panel_pop"),
    PANEL_POP_DARK("panel_pop_dark"),
    SOFT_BLOOM("soft_bloom"),
    SOFT_BLOOM_DARK("soft_bloom_dark"),
    PAPER_INK("paper_ink"),
    PAPER_INK_DARK("paper_ink_dark");

    /** True for the dark version of an identity. */
    val dark: Boolean get() = id.endsWith(DARK_SUFFIX)

    /** The light entry of this identity, the one the non-colour design tokens are read from. */
    val light: AppTheme get() = if (dark) fromId(id.removeSuffix(DARK_SUFFIX)) else this

    /** The dark entry of this identity. */
    val darkVersion: AppTheme get() = if (dark) this else fromId(id + DARK_SUFFIX)

    /** The four identities, in the order the pickers show them. */
    companion object {
        private const val DARK_SUFFIX = "_dark"

        val identities: List<AppTheme> get() = entries.filter { !it.dark }

        fun fromId(id: String?): AppTheme =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}
