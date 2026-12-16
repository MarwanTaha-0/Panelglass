package com.smnexstudio.panelglass.core.model

import java.net.URI

/** The pinned full face, never the picker preview. The repository and renderer share its on-disk name. */
data class CatalogueFontDownload(val id: String, val url: String, val size: Long, val sha256: String) {
    val relativePath: String = run {
        val family = id.removePrefix("cat:")
        require(id.startsWith("cat:") && family.matches(Regex("[a-z0-9_]+")))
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
    data object Ready : CatalogueFontState
    data object Failed : CatalogueFontState
}
