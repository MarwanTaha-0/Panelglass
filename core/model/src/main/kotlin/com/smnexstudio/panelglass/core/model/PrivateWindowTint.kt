package com.smnexstudio.panelglass.core.model

/**
 * The night the private window is drawn in: his choice, made in Settings.
 *
 * The window must stay visibly not the rest of the app, so it never follows the theme. It does not have to be one fixed
 * night either: the near-black was the only answer at first and he rejected it as the only one, so the four he was shown
 * are all offered and the navy is the default. Stored by [id] rather than by name, so renaming an entry cannot silently
 * move someone's choice to another colour.
 */
enum class PrivateWindowTint(val id: String, val argb: Long) {
    /** The near-black the window used to have, kept on the list because he may still want it. */
    NIGHT("night", 0xFF0B0D10),
    NAVY("navy", 0xFF1B2440),
    PURPLE("purple", 0xFF2A2038),
    TEAL("teal", 0xFF12302B);

    companion object {
        /** The default: the navy, which is the one he picked when the choice was still a single answer. */
        val DEFAULT: PrivateWindowTint = NAVY

        /** Reads a stored id, falling back to the default: a value written by a version that had other entries still opens. */
        fun fromId(id: String?): PrivateWindowTint =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}
