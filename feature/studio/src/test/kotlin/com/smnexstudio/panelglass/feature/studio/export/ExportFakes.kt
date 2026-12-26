package com.smnexstudio.panelglass.feature.studio.export

import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.StudioPage
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * Writes `page:<the page file's text>:<language>`, or `clean:<the page file's text>` for a clean export; [failOn]
 * names a page it cannot read.
 */
internal class FakeComposer(private val read: (StudioPage) -> String) : PageComposer {
    var failOn: String? = null
    var bytesPerPage = 10L
    override suspend fun write(
        page: StudioPage, tgt: Lang, out: OutputStream, quality: PageQuality, content: ExportContent, accepted: Boolean,
    ): Boolean {
        val tag = read(page)
        if (tag == failOn) return false
        val body = if (content == ExportContent.CLEAN) "clean:$tag" else "page:$tag:${tgt.name}"
        out.write((if (accepted) "accepted:$body" else body).toByteArray())
        return true
    }
    override fun estimateBytes(page: StudioPage, quality: PageQuality) = bytesPerPage
}

/** Destinations by URI (null: Downloads), each a plain directory; "permission" = being in [dirs]. */
internal class DirTargets : ExportTargets {
    val dirs = HashMap<String?, File>()
    var failWrites: IOException? = null
    var free: Long? = null
    override fun adopt(uri: String) = dirs.containsKey(uri)
    override fun open(uri: String?): ExportTarget? = dirs[uri]?.let { DirTarget(it) }
    override fun label(uri: String?) = dirs[uri]?.name
    override fun freeBytes(uri: String?) = free

    inner class DirTarget(base: File) : ExportTarget {
        override val root: String = base.path
        override fun list(dir: String) = File(dir).listFiles().orEmpty().map { ExportEntry(it.path, it.name, it.isDirectory) }
        override fun folder(dir: String, name: String): String = File(dir, name).apply { mkdirs() }.path
        override suspend fun write(dir: String, name: String, mime: String, body: suspend (OutputStream) -> Unit) {
            failWrites?.let { throw it }
            val f = File(dir, name)
            val existed = f.exists()
            try {
                f.outputStream().use { body(it) }
            } catch (e: Throwable) {
                if (!existed) f.delete()
                throw e
            }
        }
        override fun read(dir: String, name: String): ByteArray? =
            File(dir, name).takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }

        override fun rename(entry: ExportEntry, newName: String): ExportEntry? {
            val from = File(entry.id)
            val to = File(from.parentFile, newName)
            // A destination that will not take the name - one already there, a folder that is read-only - answers null
            // and leaves the file where it was, as the phone's own destinations do.
            return if (from.renameTo(to)) ExportEntry(to.path, newName, false) else null
        }

        override fun delete(entry: ExportEntry) { File(entry.id).delete() }
    }
}
