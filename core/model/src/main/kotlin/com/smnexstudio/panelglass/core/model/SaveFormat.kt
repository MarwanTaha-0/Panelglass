package com.smnexstudio.panelglass.core.model

/**
 * How a finished chapter is written back into the Mihon library. Mihon's local source reads a chapter either as a
 * folder of images or as one archive, and nothing else, so these are the only two shapes a batch can produce: a
 * `.zip` is not offered here even though the Studio's own export has one, because Mihon would not open it.
 */
enum class SaveFormat {
    /** `local/<series>/<chapter>/` with the pages and a `ComicInfo.xml`. */
    FOLDER,

    /** `local/<series>/<chapter>.cbz`, the pages and the `ComicInfo.xml` in one file. */
    CBZ,
}
