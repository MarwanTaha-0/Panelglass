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
object CompareDump {

    private const val ROOT = "compare"
    private const val CURRENT = "current"

    /**
     * The most the folder may hold, in bytes. His phone has very little free space, so this is enforced here rather than
     * trusted to the sizes that usually arrive: a capture PNG, the fetched bytes and two small text files, and past
     * this the fetched bytes are dropped and said so in the numbers.
     */
    private const val TOTAL_CAP = 16L * 1024 * 1024

    /** The most of a fetched body that is kept: a long strip is a few megabytes, and this is far past any of them. */
    private const val FETCH_CAP = 8L * 1024 * 1024

    /** The zip written only when he taps share, and removed by the next capture or once it has been shared. */
    private const val ZIP = "capture.zip"

    /**
     * Whether a dump may be written at all.
     *
     * A private window promises that nothing about what he reads is left on the phone, and a dump writes a screenshot,
     * the fetched bytes, a URL and the page's own text. The reader closes the dump for the length of such a window and
     * opens it again when an ordinary one is attached, so every write path asks this one flag rather than each call site
     * deciding for itself.
     */
    // A private var with a public getter, not a public var: the generated setter of a var would be setEnabled(Z), the
    // same JVM signature as [setEnabled] below, and the two cannot both exist.
    @Volatile
    private var dumpEnabled: Boolean = true

    /**
     * The lock every write path and [setEnabled] take.
     *
     * The flag alone was check-then-write: a capture took its copy while the dump was open and the writer thread wrote
     * the PNG after a private window had closed it, and a fetch could refill [lastMeta] after it had been cleared. With
     * the lock, closing the dump and writing a file cannot interleave, and the writer checks the flag again inside it.
     */
    private val gate = Any()

    /** Whether a dump may be written at all; see [setEnabled]. */
    val enabled: Boolean get() = dumpEnabled

    /**
     * The folder the last [open] used, kept apart from [target].
     *
     * [target] is the handle a write goes through and [close] drops it; this is what the dump knows it wrote, so a close
     * after a plain close - an ordinary window that closed its dump and then a private one attaching - still removes the
     * files instead of finding no handle and leaving them.
     */
    @Volatile
    private var folder: File? = null

    /**
     * Opens or closes the dump.
     *
     * Closing it also drops the folder handle and what the last fetch left in memory: a report written after the private
     * window closed must not carry the URL and the text of a page read inside it.
     */
    fun setEnabled(value: Boolean) {
        synchronized(gate) {
            dumpEnabled = value
            if (value) return
            // The dump's own root, whichever handle is left: [folder] is that root and [target] is a folder inside it.
            // Not the parent of whichever one is still set - the parent of the root is the app's files directory, and a
            // close that deleted that would take every other file the app keeps with it.
            val root = folder ?: target?.parentFile
            close()
            lastMeta = ""
            lastSample = ""
            // The files an ordinary session already wrote are the same record a private window promises not to leave:
            // the folder goes with the flag, not only the handle to it.
            if (root != null) root.deleteRecursively()
            // Forgotten with the files: a remembered path that is gone would be walked again by the next close, and the
            // next private window must not delete a folder an earlier session happened to name.
            folder = null
        }
    }

    /** The folder the next capture writes into, or null when dumping is off. */
    @Volatile
    var target: File? = null

    /**
     * The one folder every capture writes into, emptied first: no history, no rotation. Called on each capture, so the
     * dump on disk is always the newest one and nothing accumulates.
     */
    fun open(base: File): File? = synchronized(gate) {
        if (!enabled) return null
        val root = File(base, ROOT).apply { mkdirs() }
        val dir = File(root, CURRENT).apply { mkdirs() }
        dir.listFiles()?.forEach { it.deleteRecursively() }
        root.listFiles()?.filter { it.name != CURRENT }?.forEach { it.deleteRecursively() }
        target = dir
        folder = root
        dir
    }

    /** Removes everything the dump left behind: called when the app starts, so a crash mid-capture cannot keep a file. */
    fun cleanup(base: File) {
        val root = File(base, ROOT)
        root.listFiles()?.forEach { it.deleteRecursively() }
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
        synchronized(gate) {
            if (!enabled) return
            lastMeta = meta.replace("\n", " ").trim()
            lastSample = if (looksLikeImage(bytes)) "" else sampleOf(bytes)
            val dir = target ?: return
            val body = bytes ?: ByteArray(0)
            val kept = if (body.size.toLong() > FETCH_CAP) ByteArray(0) else body
            runCatching { File(dir, "fetched.bin").outputStream().use { it.write(kept) } }
            runCatching {
                File(dir, "fetched.txt").writeText(
                    if (kept.size == body.size) meta else meta + "\ndropped=cap bytes=${body.size}",
                )
            }
            trim(dir)
        }
    }

    /** Keeps the folder under [TOTAL_CAP]: the fetched bytes go first, because they are the largest and the least unique. */
    private fun trim(dir: File) {
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= TOTAL_CAP) return
        files.filter { it.name == "fetched.bin" }.forEach { total -= it.length(); it.delete() }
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

    /** One thread for the writing, so the capture path that draws never waits on an encode. */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun capture(bitmap: Bitmap, name: String = "capture.png") {
        synchronized(gate) {
            if (!enabled) return
            val dir = target ?: return
            // The capture is recycled as soon as the frame is done, so the copy has to be taken here; the encode, which
            // is the expensive part, runs on the writer thread and the copy is released there.
            val copy = runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return
            runCatching {
                writer.execute {
                    // The flag again, inside the thread that writes, and the encode outside the lock: a private window's
                    // attach takes the same lock, and it must not wait for a PNG. The file is written to a temporary name
                    // and put in place under the lock, so a close that lands while the encode runs takes it with the
                    // folder instead of leaving a screenshot behind.
                    if (!enabled) {
                        copy.recycle()
                        return@execute
                    }
                    val temp = runCatching { File.createTempFile("capture", ".tmp", dir) }.getOrNull()
                    val written = temp != null && runCatching {
                        temp.outputStream().use { copy.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }.isSuccess
                    copy.recycle()
                    synchronized(gate) {
                        if (temp == null) return@execute
                        if (!written || !enabled || !temp.renameTo(File(dir, name))) temp.delete()
                    }
                }
            }
        }
    }

    /** The folder as one zip, written beside it and removed again on the next capture or after the share. */
    fun zipForShare(base: File): File? = synchronized(gate) {
        if (!enabled) return null
        val dir = File(File(base, ROOT), CURRENT)
        val files = dir.listFiles()?.filter { it.isFile && it.name != ZIP } ?: return null
        if (files.isEmpty()) return null
        val out = File(dir, ZIP)
        return runCatching {
            java.util.zip.ZipOutputStream(out.outputStream()).use { zip ->
                for (f in files) {
                    zip.putNextEntry(java.util.zip.ZipEntry(f.name))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            out
        }.getOrNull()
    }

    fun clearZip(base: File) {
        File(File(File(base, ROOT), CURRENT), ZIP).delete()
    }

    fun numbers(body: String) {
        synchronized(gate) {
            if (!enabled) return
            val dir = target ?: return
            runCatching { File(dir, "numbers.txt").writeText(body) }
        }
    }
}
