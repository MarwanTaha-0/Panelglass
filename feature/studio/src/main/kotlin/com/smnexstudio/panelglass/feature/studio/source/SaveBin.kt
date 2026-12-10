package com.smnexstudio.panelglass.feature.studio.source

/**
 * The folder a chapter goes to when the user re-translates over one this tool already wrote, so the version he has is
 * still there if the new one comes out worse.
 *
 * It sits at the root of the save folder and its name starts with a dot, which is what keeps it out of the library:
 * Mihon's local source skips dot-prefixed folders, so the bin can never surface as a series however much it holds.
 * A visible name would have to be excluded by name on every scan instead, and the first scan that forgot would put a
 * series called "bin" in his library.
 *
 * It is the user's to empty. Nothing in the app reads it back, and nothing deletes it.
 */
object SaveBin {
    /** The reserved folder name, exactly as it appears on disk. */
    const val NAME = ".panelglass-bin"

    /**
     * Whether a name in the save folder belongs to the bin rather than to a series: the same reserved-name test a scan
     * applies before it reads a folder as a series, so the two can never disagree about what the bin is called.
     */
    fun isReserved(name: String): Boolean = name.equals(NAME, ignoreCase = true)
}
