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

    /** The bytes a fetch received, whatever they are: an image, an error page, or nothing at all. */
    fun fetched(bytes: ByteArray?, meta: String) {
        val dir = target ?: return
        runCatching { File(dir, "fetched.bin").outputStream().use { it.write(bytes ?: ByteArray(0)) } }
        runCatching { File(dir, "fetched.txt").writeText(meta) }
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
