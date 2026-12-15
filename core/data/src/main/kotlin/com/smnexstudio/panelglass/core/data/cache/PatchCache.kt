package com.smnexstudio.panelglass.core.data.cache

import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Patch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * One region's text as it was read and translated, kept beside the page's patches.
 *
 * The patches alone answer "what does this page look like"; a Studio batch needs "what does this bubble say", and
 * without the text it would have to pay the engine again for a page it already translated. [box] is the region's place
 * on the page in its own pixels, which is what lets a later run match a reading to the region it belongs to.
 */
class CachedReading(val box: IntRect, val source: String, val translation: String)

/** Cached rendering for one image: dimensions, every patch, and the text each region was given. */
class CachedPage(
    val width: Int,
    val height: Int,
    val regionCount: Int,
    val patches: List<Patch>,
    /** Empty on an entry written before the text was kept, and for a page nothing could be read on. */
    val readings: List<CachedReading> = emptyList(),
)

/**
 * Disk LRU of rendered patches, keyed by `sha256(bytes) + src + tgt + engineId + PIPELINE_VERSION`.
 * Back-navigation is served from here with zero engine calls. One file per key; LRU order is the
 * file mtime, which we touch on every hit. Bounded to [maxBytes]: 75 MB to start with, and his number from
 * Settings › Storage afterwards, applied by [setCap].
 */
class PatchCache(
    private val dir: File,
    /**
     * How much of the device the cache may hold: 75 MB to start with, his own number rather than the 500 MB it used to
     * keep, and changeable on Settings › Storage. The oldest pages go first, so the cap costs him the pages he has not
     * opened in a while and never a failure.
     */
    maxBytes: Long = DEFAULT_MAX_BYTES,
    /** The LRU clock written into each file's mtime; tests step it instead of waiting out the mtime resolution. */
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The cap in bytes; [setCap] moves it while the app runs, so the number in Settings is the number it keeps. */
    @Volatile var maxBytes: Long = maxBytes
        private set

    private val mutex = Mutex()
    private var totalBytes: Long = -1

    /**
     * The newest mtime this store has written, so its LRU order survives a clock that goes backwards.
     *
     * The order is the files' mtimes, and the oldest goes first. A phone whose clock is set back - by hand, by a restore,
     * by a wrong date before the network corrected it - writes every new page with an mtime older than the pages already
     * on disk, so the page he just read became the first one evicted and the stale pages behind it were kept: the cache
     * stopped serving the pages it was being filled with, and the disk filled with ones it would never read again.
     *
     * So a stamp never goes below the one before it, seeded from the folder on first use (which is what carries the rule
     * across a restart). It costs nothing when the clock behaves: the stamp is just the clock.
     */
    private var stamped: Long = Long.MIN_VALUE

    @Synchronized
    private fun stamp(): Long {
        if (stamped == Long.MIN_VALUE) {
            dir.mkdirs()
            stamped = dir.listFiles()?.maxOfOrNull { it.lastModified() } ?: 0L
        }
        stamped = maxOf(now(), stamped + 1)
        return stamped
    }

    /**
     * Bumped by [clear].
     *
     * A page is encoded off the caller's thread and written after the image is done, so a wipe can arrive while that
     * write is still on its way to disk. A write prepared under an older generation is dropped rather than landing
     * after the wipe: without this, a private page's file came back after the window had closed and its marker was
     * gone.
     */
    @Volatile private var generation = 0

    /** The generation a write is prepared under; hand it back to [put] so a [clear] in between cancels that write. */
    fun generation(): Int = generation

    /**
     * [font]: the lettering font id (null is Auto), so a page is drawn again after the font changes. [series]: a
     * digest of the glossary and notes the engine was given ("" when there were none, which keeps older keys), so
     * an edit to them translates the page again. [render]: how the page is drawn (the sound-effect mode, the free-text
     * mode, the patch quality: [com.smnexstudio.panelglass.core.model.RenderKey]), so a page is drawn again after one
     * of those changes. Entries written before this part existed miss once and are drawn again. [model]: what the
     * engine is asked with ([com.smnexstudio.panelglass.core.engine.EngineRegistry.profileKey]), so a page translated by
     * one model is not served for another. Empty for the engines that have none, which keeps their keys as they were.
     */
    fun key(
        imageHash: String, src: Lang, tgt: Lang, engine: EngineId, pipelineVersion: Int,
        font: String? = null, series: String = "", render: String = "", model: String = "",
    ): String =
        "$imageHash|${src.code}|${tgt.code}|${engine.name}|v$pipelineVersion|${font ?: "auto"}" +
            (if (series.isEmpty()) "" else "|$series") + (if (render.isEmpty()) "" else "|r:$render") +
            (if (model.isEmpty()) "" else "|m:$model")

    suspend fun get(key: String): CachedPage? = withContext(Dispatchers.IO) {
        val f = fileFor(key)
        if (!f.isFile) return@withContext null
        runCatching {
            DataInputStream(f.inputStream().buffered()).use { input ->
                // A header that is not ours is as damaged as a bad length: it is refused here so the catch below drops
                // the file, instead of leaving it to be read again on every open for the life of the install.
                val magic = input.readInt()
                require(magic == MAGIC || magic == MAGIC_READINGS)
                val w = input.readInt()
                val h = input.readInt()
                val regionCount = input.readInt()
                val n = input.readInt()
                // A damaged file must not size an allocation: out-of-range counts drop the record (deleted below).
                require(n in 0..MAX_PATCHES)
                val patches = ArrayList<Patch>(n)
                repeat(n) {
                    val x = input.readFloat(); val y = input.readFloat()
                    val pw = input.readFloat(); val ph = input.readFloat()
                    val len = input.readInt()
                    require(len in 0..MAX_PATCH_BYTES)
                    val bytes = ByteArray(len)
                    input.readFully(bytes)
                    patches += Patch(x, y, pw, ph, bytes)
                }
                val readings = if (magic != MAGIC_READINGS) emptyList() else {
                    val rn = input.readInt()
                    require(rn in 0..MAX_PATCHES)
                    ArrayList<CachedReading>(rn).apply {
                        repeat(rn) {
                            val box = IntRect(input.readInt(), input.readInt(), input.readInt(), input.readInt())
                            add(CachedReading(box, input.readString(), input.readString()))
                        }
                    }
                }
                CachedPage(w, h, regionCount, patches, readings)
            }
        }.getOrElse { f.delete(); null }?.also {
            // LRU order is the mtime; touch only after the stream is closed (Windows refuses otherwise).
            f.setLastModified(stamp())
        }
    }

    suspend fun put(key: String, page: CachedPage, preparedAt: Int = -1) = withContext(Dispatchers.IO) {
        mutex.withLock {
            // A clear that ran while this page was still being written wins: nothing of it may land after the wipe.
            if (preparedAt >= 0 && preparedAt != generation) return@withLock
            ensureScanned()
            val f = fileFor(key)
            val tmp = File(f.path + ".tmp")
            val previous = if (f.isFile) f.length() else 0L
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(MAGIC_READINGS)
                out.writeInt(page.width); out.writeInt(page.height)
                out.writeInt(page.regionCount)
                out.writeInt(page.patches.size)
                for (p in page.patches) {
                    out.writeFloat(p.xPct); out.writeFloat(p.yPct)
                    out.writeFloat(p.wPct); out.writeFloat(p.hPct)
                    out.writeInt(p.webp.size)
                    out.write(p.webp)
                }
                out.writeInt(page.readings.size)
                for (r in page.readings) {
                    out.writeInt(r.box.left); out.writeInt(r.box.top); out.writeInt(r.box.right); out.writeInt(r.box.bottom)
                    out.writeString(r.source); out.writeString(r.translation)
                }
            }
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            f.setLastModified(stamp())
            totalBytes += f.length() - previous
            evictIfNeeded()
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            // Before the files go, so a write still in flight sees a generation it did not prepare under.
            generation++
            dir.listFiles()?.forEach { it.delete() }
            totalBytes = 0
        }
    }

    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) { mutex.withLock { ensureScanned(); totalBytes } }

    /**
     * Applies a cap from Settings › Storage. Lowering it evicts in the same breath, so the size the page shows can
     * never sit above the number he just set beside it.
     */
    suspend fun setCap(bytes: Long) = withContext(Dispatchers.IO) {
        mutex.withLock { maxBytes = bytes; ensureScanned(); evictIfNeeded() }
    }

    private fun ensureScanned() {
        if (totalBytes >= 0) return
        dir.mkdirs()
        totalBytes = dir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    private fun evictIfNeeded() {
        if (totalBytes <= maxBytes) return
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        for (f in files) {
            if (totalBytes <= maxBytes * 0.9) break
            val len = f.length()
            if (f.delete()) totalBytes -= len
        }
    }

    private fun fileFor(key: String): File {
        dir.mkdirs()
        return File(dir, sha256Hex(key.toByteArray()) + ".pg")
    }

    /** A length-prefixed UTF-8 string, bounded so a damaged file cannot size an allocation. */
    private fun DataInputStream.readString(): String {
        val n = readInt()
        require(n in 0..MAX_READING_BYTES)
        val bytes = ByteArray(n)
        readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun DataOutputStream.writeString(v: String) {
        val text = if (v.length > MAX_READING_CHARS) v.substring(0, MAX_READING_CHARS) else v
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    companion object {
        private const val MAGIC = 0x50474331 // "PGC1": dimensions and patches
        /** "PGC2": the same, plus the text each region was given. An entry of either shape is read. */
        private const val MAGIC_READINGS = 0x50474332
        /** Longest source or translation one reading may carry: a bubble's line, never a document. */
        private const val MAX_READING_CHARS = 4096

        /**
         * The most bytes one reading may take on disk: the character bound at its widest UTF-8 encoding (4 bytes a
         * character), so a length prefix read out of a damaged file can never size a larger allocation than a reading
         * this store could have written.
         */
        private const val MAX_READING_BYTES = MAX_READING_CHARS * 4

        /** 75 MB, the cap the app starts with until he changes it on Settings › Storage. */
        const val DEFAULT_MAX_BYTES = 75L * 1024 * 1024

        /** The folder names the two stores have always been given; the version is added to them by [folder]. */
        const val SHARED_PREFIX = "patches"
        const val PRIVATE_PREFIX = "patches-private"

        /**
         * The folder one store keeps its pages in, named after the [version] that keys them.
         *
         * A page's file name is a hash of its key, and the key carries the version, so nothing inside the folder says
         * which version wrote it: left in one folder, a bump makes every page written before it unreachable and
         * unremovable, and the app pays for their disk until the cap happens to evict them by age. With the version in
         * the name, the folder a bump abandons can be found again and deleted whole.
         */
        fun folder(parent: File, prefix: String, version: Int): File = File(parent, "$prefix-v$version")

        /**
         * Deletes what [prefix] left behind: every other version's folder, and the unversioned folder the app kept
         * before the version was part of the name.
         *
         * Only names this store makes are removed, so the other store's folders beside it are never taken: `patches`
         * does not match `patches-private-v15`, and neither prefix matches a folder it did not make.
         */
        fun sweepOldVersions(parent: File, prefix: String, version: Int) {
            val keep = folder(parent, prefix, version).name
            parent.listFiles()?.forEach { entry ->
                if (entry.isDirectory && entry.name != keep && isVersionFolder(entry.name, prefix)) entry.deleteRecursively()
            }
        }

        /** Whether [name] is one of this store's folders: its own prefix, alone or with a version number after it. */
        private fun isVersionFolder(name: String, prefix: String): Boolean {
            if (name == prefix) return true
            val digits = name.removePrefix("$prefix-v")
            return digits != name && digits.isNotEmpty() && digits.all(Char::isDigit)
        }
        private const val MAX_PATCHES = 10_000
        private const val MAX_PATCH_BYTES = 20 shl 20

        fun sha256Hex(bytes: ByteArray): String {
            val d = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(64)
            for (b in d) { sb.append(HEX[(b.toInt() shr 4) and 0xF]); sb.append(HEX[b.toInt() and 0xF]) }
            return sb.toString()
        }
        private val HEX = "0123456789abcdef".toCharArray()
    }
}
