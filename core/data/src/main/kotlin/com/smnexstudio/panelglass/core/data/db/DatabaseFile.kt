package com.smnexstudio.panelglass.core.data.db

import java.io.File

/**
 * What the database file says about itself, read from its header without opening it.
 *
 * The schema version SQLite keeps for a file is four bytes in page one, and reading them is the only way to ask the
 * question before Room has touched anything: an open runs the migrations, and a version this build cannot migrate is
 * exactly the case where nothing may be run at all. A plain header read locks nothing, creates no journal and writes
 * nothing, so it is safe on a file that is about to be refused.
 */
object DatabaseFile {

    /** Every SQLite file starts with these sixteen bytes. */
    private const val MAGIC = "SQLite format 3\u0000"

    /** Where the schema version sits in page one: 4 bytes, big-endian. */
    private const val VERSION_OFFSET = 60

    /** Enough of the header to hold the version. */
    private const val HEADER_BYTES = 64

    /**
     * The schema version the file was written with, 0 for a file that is not there yet or is empty, and null for a file
     * that is there and is not a database this app can read.
     */
    fun versionOf(file: File): Int? {
        if (!file.isFile) return 0
        if (file.length() == 0L) return 0
        val header = ByteArray(HEADER_BYTES)
        val read = runCatching {
            file.inputStream().use { input ->
                var at = 0
                while (at < header.size) {
                    val n = input.read(header, at, header.size - at)
                    if (n <= 0) break
                    at += n
                }
                at
            }
        }.getOrNull() ?: return null
        if (read < HEADER_BYTES) return null
        if (String(header, 0, MAGIC.length, Charsets.ISO_8859_1) != MAGIC) return null
        var version = 0
        for (i in 0 until 4) version = (version shl 8) or (header[VERSION_OFFSET + i].toInt() and 0xFF)
        return version
    }
}
