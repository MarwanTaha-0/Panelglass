package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import java.io.File

/**
 * The two pictures a prepare-ahead check compares, written to disk so a mismatch can be looked at instead of guessed.
 *
 * A containment number alone cannot say why two sides disagree: the fetched image may be a different slice, an error
 * page, a placeholder, or the capture may predate the page drawing anything. The artifacts answer that with the eyes.
 *
 * Pruned to the newest few: these are page pictures, and an unbounded folder of them is his storage.
 */
internal object CompareDump {

    private const val ROOT = "compare"
    private const val KEEP = 8

    /** The folder the next capture writes into, or null when dumping is off. */
    @Volatile
    var target: File? = null

    fun open(base: File): File? {
        val root = File(base, ROOT).apply { mkdirs() }
        val dir = File(root, "c-" + System.currentTimeMillis()).apply { mkdirs() }
        root.listFiles()?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.deleteRecursively() }
        target = dir
        return dir
    }

    fun close() {
        target = null
    }

    /** What the last fetch received, in one line, for the page report: status, type, size. */
    @Volatile
    var lastMeta: String = ""

    /** The start of what came back when it was not an image: an error page or a challenge reads as its own words. */
    @Volatile
    var lastSample: String = ""

    /** The bytes a fetch received, whatever they are: an image, an error page, or nothing at all. */
    fun fetched(bytes: ByteArray?, meta: String) {
        lastMeta = meta.replace("\n", " ").trim()
        lastSample = if (looksLikeImage(bytes)) "" else sampleOf(bytes)
        val dir = target ?: return
        runCatching { File(dir, "fetched.bin").outputStream().use { it.write(bytes ?: ByteArray(0)) } }
        runCatching { File(dir, "fetched.txt").writeText(meta) }
    }

    private fun looksLikeImage(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size < 4) return false
        val b = bytes
        return (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) ||
            (b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte()) ||
            (b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()) ||
            (b.size > 11 && b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte())
    }

    /** The first printable characters of a body that is not an image, whitespace collapsed. */
    private fun sampleOf(bytes: ByteArray?): String {
        val text = runCatching { String(bytes ?: ByteArray(0), Charsets.UTF_8) }.getOrDefault("")
        return text.replace(Regex("\\s+"), " ").trim().take(200)
    }

    fun capture(bitmap: Bitmap, name: String = "capture.png") {
        val dir = target ?: return
        runCatching { File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    fun numbers(body: String) {
        val dir = target ?: return
        runCatching { File(dir, "numbers.txt").writeText(body) }
    }
}
