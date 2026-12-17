package com.smnexstudio.panelglass.core.model

import java.net.URI

/**
 * The prefixes a lettering font's id carries, so a layer that only ever sees ids (the backup, the settings store) can
 * tell the three kinds apart without reading the catalogue: a family of the app's catalogue, a font the user added, or
 * one of the phone's own faces. The renderer builds the same three ids.
 */
object FontId {
    /** A family of the app's catalogue, bundled with the app or downloaded (`cat:amiri`). */
    const val CATALOGUE = "cat:"

    /** A font the user added (`user:<sha256>`). */
    const val USER = "user:"

    /** One of the phone's own faces (`sys:sans`). */
    const val SYSTEM = "sys:"
}

/** The pinned full face, never the picker preview. The repository and renderer share its on-disk name. */
data class CatalogueFontDownload(val id: String, val url: String, val size: Long, val sha256: String) {
    val relativePath: String = run {
        val family = id.removePrefix(FontId.CATALOGUE)
        require(id.startsWith(FontId.CATALOGUE) && family.matches(Regex("[a-z0-9_]+")))
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host != null && uri.rawQuery == null && uri.rawFragment == null)
        // Decode the last URL segment once. Some names in the pinned repository contain literal percent escapes.
        val name = URI("https://font.invalid/" + uri.rawPath.substringAfterLast('/')).path.removePrefix("/")
        require('/' !in name && '\\' !in name && (name.endsWith(".ttf") || name.endsWith(".otf")))
        require(size > 0 && sha256.matches(Regex("[0-9a-f]{64}")))
        "$family/$name"
    }

    companion object {
        /** Relative to the app's internal files directory, beside fonts/user. */
        const val DIRECTORY = "fonts/catalogue"
    }
}

sealed interface CatalogueFontState {
    data object Missing : CatalogueFontState
    data class Downloading(val bytes: Long, val total: Long) : CatalogueFontState

    /**
     * Queued and held until the phone is on Wi-Fi, because "download over Wi-Fi only" is on and it is on mobile data.
     *
     * Not a failure and not progress: the transfer starts by itself when Wi-Fi arrives, and the row says what it waits
     * for rather than showing a button that looks dead.
     */
    data object WaitingForWifi : CatalogueFontState
    data object Ready : CatalogueFontState
    data object Failed : CatalogueFontState
}
