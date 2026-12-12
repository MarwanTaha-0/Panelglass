package com.smnexstudio.panelglass.feature.studio.source

import android.net.Uri
import com.smnexstudio.panelglass.core.model.ComicInfo

/**
 * A Mihon folder in memory, shaped the way the real one is on disk: `local/<series>/<chapter>/`, a source level over
 * `downloads/<source>/<series>/`, chapter archives beside chapter folders, hidden markers and Mihon's `_tmp`
 * leftovers. It is the test seam for [MihonScan], so the layout rules can be checked on the JVM without a phone, the
 * way `ExportRig` checks the exporter.
 *
 * It records what was visited and read, which is how a test proves the scan never reads a page.
 */
class FakeSourceTree : SourceTree {
    private class Node(val directory: Boolean, val size: Long = 0, val text: String? = null, val archive: SourceArchive? = null)

    private val nodes = LinkedHashMap<String, Node>()

    /** Every folder the scan listed, in order. */
    val visited = ArrayList<String>()

    /** Every file the scan read, in order. */
    val read = ArrayList<String>()

    /** The picked folder's own name, for the case where the picked folder is itself the series. */
    var rootName: String = "Mihon"

    /** Makes every call fail the way a revoked permission does. */
    var gone: Boolean = false

    /** Called before each folder is listed, so a test can hold a scan in the middle of one. */
    var onChildren: suspend (String) -> Unit = {}

    /** Whether the folder's grant can write, the way a read-only grant answers. */
    var writable: Boolean = true

    /** Every cover written into a series folder, in order: the folder's path and the bytes' size. */
    val written = ArrayList<Pair<String, Int>>()

    fun folder(path: String): FakeSourceTree = apply { put(path, Node(directory = true)) }

    fun image(path: String, size: Long = 1_000): FakeSourceTree = apply { put(path, Node(directory = false, size = size)) }

    fun text(path: String, body: String): FakeSourceTree = apply {
        put(path, Node(directory = false, size = body.length.toLong(), text = body))
    }

    fun archive(path: String, pages: Int, info: ComicInfo? = null, size: Long = 5_000): FakeSourceTree = apply {
        put(path, Node(directory = false, size = size, archive = SourceArchive((1..pages).map { "%03d.jpg".format(it) }, info)))
    }

    /** Adds [node] at [path], with every folder above it, so a test only writes the path it cares about. */
    private fun put(path: String, node: Node) {
        var above = path.substringBeforeLast('/', "")
        while (above.isNotEmpty() && !nodes.containsKey(above)) {
            nodes[above] = Node(directory = true)
            above = above.substringBeforeLast('/', "")
        }
        nodes[path] = node
    }

    /** Deletes [path] and everything under it, the way another app deleting a folder leaves the tree. */
    fun remove(path: String): FakeSourceTree = apply {
        val prefix = if (path.isEmpty()) "" else "$path/"
        nodes.keys.removeAll { it == path || it.startsWith(prefix) }
    }

    fun uri(path: String): Uri = Uri.parse("content://mihon/$path")

    private fun pathOf(uri: Uri): String = uri.toString().removePrefix("content://mihon/")

    override suspend fun name(uri: Uri): String {
        val path = pathOf(uri)
        return if (path.isEmpty()) rootName else path.substringAfterLast('/')
    }

    override suspend fun children(uri: Uri): List<SourceEntry> {
        failIfGone()
        val path = pathOf(uri)
        onChildren(path)
        visited += path
        val prefix = if (path.isEmpty()) "" else "$path/"
        return nodes.entries
            .filter { (child, _) -> child.startsWith(prefix) && !child.removePrefix(prefix).contains('/') }
            .map { (child, node) -> SourceEntry(child.substringAfterLast('/'), uri(child), node.directory, node.size) }
    }

    override suspend fun read(uri: Uri, maxBytes: Int): String? {
        failIfGone()
        read += pathOf(uri)
        return nodes[pathOf(uri)]?.text
    }

    override suspend fun archive(uri: Uri): SourceArchive? {
        failIfGone()
        return nodes[pathOf(uri)]?.archive
    }

    override suspend fun writeCover(directory: Uri, bytes: ByteArray): Boolean {
        failIfGone()
        if (!writable) return false
        val path = pathOf(directory)
        val cover = if (path.isEmpty()) "cover.jpg" else "$path/cover.jpg"
        if (nodes.containsKey(cover)) return false
        put(cover, Node(directory = false, size = bytes.size.toLong()))
        written += path to bytes.size
        return true
    }

    private fun failIfGone() {
        if (gone) throw SourceGone("the folder is gone")
    }
}
