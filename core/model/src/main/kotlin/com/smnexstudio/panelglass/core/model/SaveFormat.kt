package com.smnexstudio.panelglass.core.model

/**
 * How a finished chapter is written back into the Mihon library: a folder of images, or one archive under either of the
 * two extensions Mihon's local source opens. Its own guide lists `ZIP`/`CBZ` together as one kind of chapter file, so
 * which of the two is written is the user's choice, not a difference in what the archive holds.
 */
enum class SaveFormat {
    /** `local/<series>/<chapter>/` with the pages and a `ComicInfo.xml`. */
    FOLDER,

    /** `local/<series>/<chapter>.cbz`, the pages and the `ComicInfo.xml` in one file. */
    CBZ,

    /** `local/<series>/<chapter>.zip`: the same archive as [CBZ], under the plain zip extension. */
    ZIP,
}
