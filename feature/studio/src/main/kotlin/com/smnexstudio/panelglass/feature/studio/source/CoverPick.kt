package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.core.data.studio.OnlineCover

/**
 * The cover a batch will write, and where it came from.
 *
 * A pick is one of two things now: a picture already on this phone (a folder page or the series' own cover file), or one
 * of the catalogue's pictures, which is only an address until the batch starts. Keeping them apart means the write step
 * knows whether it is reading a file it can open or fetching a picture it must download first, instead of treating a URL
 * as if it were a content Uri and failing at the last moment.
 */
sealed interface CoverPick {
    /** A picture on the phone: read through the content resolver when the batch starts. */
    data class FromFolder(val uri: Uri) : CoverPick

    /** A catalogue's picture: fetched once, when the batch starts, and never kept around in between. */
    data class FromCatalogue(val cover: OnlineCover) : CoverPick

    /**
     * A picture a plain image search returned: it matched the series name and nothing more, so it is kept as the address
     * it is and fetched once when it is used. Nothing claims it is this series' cover until he picks it.
     */
    data class FromPicture(val url: String) : CoverPick
}

/**
 * The pick as the settings remember it, so the answer he gave last time can be shown again.
 *
 * A catalogue pick is remembered by its service and id rather than by its picture address, because an address can point
 * at something else later and a remembered answer must not quietly become a different cover.
 */
fun CoverPick.remembered(): String = when (this) {
    is CoverPick.FromFolder -> uri.toString()
    is CoverPick.FromCatalogue -> "catalogue:${cover.service}:${cover.catalogueId}"
    // A search result has no identity to remember, so it is remembered by the address it was shown at.
    is CoverPick.FromPicture -> "picture:$url"
}

// Unused today: the sheet restores a remembered pick as a folder picture. Kept for the day it restores a catalogue one.
/** The service and id in a remembered catalogue pick, or null when the remembered string was a folder picture. */
fun rememberedCatalogueId(remembered: String?): String? =
    remembered?.takeIf { it.startsWith("catalogue:") }?.split(':')?.getOrNull(2)
