package com.smnexstudio.panelglass.feature.studio.export

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.smnexstudio.panelglass.core.data.export.ExportFolders
import com.smnexstudio.panelglass.core.data.source.HeldGrant
import com.smnexstudio.panelglass.core.data.source.treeGranted
import com.smnexstudio.panelglass.feature.studio.StorageSpace
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** A file or folder in an export destination; [id] is the target's own handle (a URI, a path). */
data class ExportEntry(val id: String, val name: String, val isDir: Boolean)

/**
 * Where an export is written, as the exporter needs it: list, create folders, write (replacing a file of the same
 * name), rename and delete. A seam: the phone writes to Downloads through MediaStore or to a picked folder through the
 * Storage Access Framework, tests to a temp directory. Every call throws [IOException] (or [SecurityException] when a
 * folder's permission is gone).
 */
interface ExportTarget {
    val root: String
    fun list(dir: String): List<ExportEntry>
    fun find(dir: String, name: String): ExportEntry? = list(dir).firstOrNull { it.name == name }
    /** The folder [name] in [dir], created when missing (or when first written to). */
    fun folder(dir: String, name: String): String
    /**
     * The bytes of the file [name] in [dir], or null when it cannot be read.
     *
     * A destination could only be written to until a cover had to be told apart from the first page Mihon borrows, which
     * is a byte comparison. Null is the honest answer for a destination that cannot read, and every caller treats it as
     * "cannot tell", never as "empty".
     */
    fun read(dir: String, name: String): ByteArray? = null

    /**
     * Writes [name] in [dir], replacing a file of that name.
     *
     * A file that is already there is replaced, never truncated. Opening it for writing was the one thing a destination
     * could not make safe: the user's own chapter lost every byte of itself the moment the write began, so a failure - a
     * full card, a cancel, a process killed - left him with a shorter file than the one he had.
     *
     * Every write goes through a `<name>.part` beside it and takes the name in one step once the bytes are all there, so
     * a file that is new appears whole or not at all, and a file that is there is replaced whole or not at all. What a
     * killed write leaves is a part, which is nothing a reader or the user can mistake for a page.
     */
    suspend fun write(dir: String, name: String, mime: String, body: suspend (OutputStream) -> Unit)

    /**
     * Puts the file [entry] under [newName] in the folder it already sits in, and answers the entry it became, or null
     * when the destination would not do it.
     *
     * It is how a file is written whole and only then given its name: a destination that cannot rename answers null
     * while the file it was going to replace is still where it was, so a save reports that rather than writing over
     * something it could not put back.
     */
    fun rename(entry: ExportEntry, newName: String): ExportEntry?

    fun delete(entry: ExportEntry)
}

/**
 * Export destinations. A null destination is the default, `Download/Panelglass` (MediaStore: no permission, no
 * picker); any other is a folder the user picked, kept as a persisted tree URI.
 */
interface ExportTargets {
    /** Keeps read / write access to [uri] (a tree the system picker returned); false when it cannot be kept. */
    fun adopt(uri: String): Boolean
    /** The destination, or null when a picked folder's permission is gone (revoked, the SD card removed). */
    fun open(uri: String?): ExportTarget?
    /** The destination's name for the screen; null when it cannot be read. */
    fun label(uri: String?): String?
    /** Bytes free on the destination's storage; null when it cannot be told. */
    fun freeBytes(uri: String?): Long?

    /** Ways to show [folder] (a folder in the destination) in a files app, best first; the first one that opens wins. */
    fun openIntents(uri: String?, folder: String): List<Intent> = emptyList()
}

@Singleton
class SystemExportTargets @Inject constructor(@ApplicationContext private val context: Context) : ExportTargets {
    private val resolver get() = context.contentResolver
    private val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    override fun adopt(uri: String): Boolean = runCatching {
        resolver.takePersistableUriPermission(Uri.parse(uri), flags)
        true
    }.getOrDefault(false)

    private fun granted(tree: Uri): Boolean = treeGranted(
        tree.toString(),
        resolver.persistedUriPermissions.map { HeldGrant(it.uri.toString(), it.isReadPermission, it.isWritePermission) },
        needWrite = true,
    )

    override fun open(uri: String?): ExportTarget? {
        if (uri == null) return DownloadsTarget()
        val tree = Uri.parse(uri)
        if (!granted(tree)) return null
        return runCatching { TreeTarget(tree) }.getOrNull()
    }

    override fun label(uri: String?): String? {
        if (uri == null) return DOWNLOADS_DIR
        return ExportFolders.label(context, uri)
    }

    @Suppress("DEPRECATION") // StatFs of shared storage; nothing is read or written through this path
    override fun freeBytes(uri: String?): Long? {
        if (uri == null) return StorageSpace.free(Environment.getExternalStorageDirectory())
        // A provider reports each root's free bytes; the picked tree lives under the root whose document id prefixes it.
        return runCatching {
            val tree = Uri.parse(uri)
            val treeDoc = DocumentsContract.getTreeDocumentId(tree)
            val cols = arrayOf(DocumentsContract.Root.COLUMN_DOCUMENT_ID, DocumentsContract.Root.COLUMN_AVAILABLE_BYTES)
            resolver.query(DocumentsContract.buildRootsUri(tree.authority), cols, null, null, null)?.use { c ->
                var best: Pair<Int, Long>? = null
                while (c.moveToNext()) {
                    val doc = c.getString(0) ?: continue
                    if (c.isNull(1) || !treeDoc.startsWith(doc)) continue
                    if (best == null || doc.length > best.first) best = doc.length to c.getLong(1)
                }
                best?.second
            }
        }.getOrNull()
    }

    /**
     * The phone's own storage provider names a folder by its path (`primary:Download/Panelglass/Manga`), which the
     * system Files app opens; a picked folder of another provider opens at the folder itself. The Downloads app is the
     * last resort for the default destination.
     */
    override fun openIntents(uri: String?, folder: String): List<Intent> {
        val out = ArrayList<Intent>()
        fun view(doc: Uri) = Intent(Intent.ACTION_VIEW).setDataAndType(doc, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (uri == null) {
            out += view(DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE, "primary:$DOWNLOADS_DIR/$folder"))
            out += view(DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE, "primary:$DOWNLOADS_DIR"))
            out += Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else runCatching {
            val tree = Uri.parse(uri)
            val root = DocumentsContract.getTreeDocumentId(tree)
            if (tree.authority == EXTERNAL_STORAGE) out += view(DocumentsContract.buildDocumentUriUsingTree(tree, "$root/$folder"))
            out += view(DocumentsContract.buildDocumentUriUsingTree(tree, root))
        }
        return out
    }

    /**
     * `Download/Panelglass` through MediaStore's Downloads collection. Folders are relative paths (a file's folder
     * exists once a file is written in it); an app sees only the files it wrote itself, which are all an export
     * replaces. Files are written pending, so other apps never see half a page.
     */
    private inner class DownloadsTarget : ExportTarget {
        private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        override val root: String = DOWNLOADS_DIR

        override fun list(dir: String): List<ExportEntry> {
            val prefix = "$dir/"
            val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
            val files = ArrayList<ExportEntry>()
            val dirs = LinkedHashSet<String>()
            resolver.query(collection, cols, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$prefix%"), null)?.use { c ->
                while (c.moveToNext()) {
                    val rel = c.getString(2) ?: continue
                    if (!rel.startsWith(prefix)) continue // LIKE treats _ and % in names as wildcards
                    if (rel == prefix) files += ExportEntry(ContentUris.withAppendedId(collection, c.getLong(0)).toString(), c.getString(1) ?: continue, false)
                    else dirs += rel.removePrefix(prefix).substringBefore('/')
                }
            } ?: throw IOException("downloads not readable")
            return files + dirs.map { ExportEntry("$dir/$it", it, true) }
        }

        override fun folder(dir: String, name: String): String = "$dir/$name"

        override suspend fun write(dir: String, name: String, mime: String, body: suspend (OutputStream) -> Unit) {
            val existing = find(dir, name)?.takeIf { !it.isDir }
            // The bytes go to a `<name>.part` row and never to the name itself: a file that is there is replaced only
            // once the new one is whole, and a new one is visible only once it is whole. A kill in the middle of a write
            // leaves a part, which the next write of that name clears, rather than half a page nothing can tell from one.
            val part = "$name${ExportNames.PART}"
            find(dir, part)?.takeIf { !it.isDir }?.let { runCatching { resolver.delete(Uri.parse(it.id), null, null) } }
            val uri = resolver.insert(collection, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, part)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }) ?: throw IOException("file not created")
            try {
                (resolver.openOutputStream(uri, "w") ?: throw IOException("file not writable"))
                    .buffered().use { body(it) }
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            // Cleared whether the row is new or was reused. A row left pending by a kill in the middle of a write is
            // invisible to every app, and this call is the only thing that would ever show it again: an export that
            // found that row and cleared nothing kept it hidden for good, and every export after it found it the same.
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            // The complete file is visible under the part's name before the one it replaces goes, and then takes the
            // name in a single update: at no point does the destination hold half a file, or nothing at all.
            if (existing != null) runCatching { resolver.delete(Uri.parse(existing.id), null, null) }
            // The rename is the step that puts the complete file under its name, so its answer is the write's answer: a
            // provider that refuses leaves the page under the part's name, counted as written, while the manifest names
            // a file that is not there. The row goes rather than leaving that behind, and the caller hears it failed.
            val renamed = resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null)
            if (renamed <= 0) {
                runCatching { resolver.delete(uri, null, null) }
                throw IOException("file not renamed")
            }
        }

        override fun read(dir: String, name: String): ByteArray? =
            runCatching {
                val id = find(dir, name)?.takeIf { !it.isDir }?.id ?: return null
                resolver.openInputStream(Uri.parse(id))?.use { it.readBytes() }
            }.getOrNull()

        /**
         * MediaStore has no move, and needs none: the row's own name is what a rename changes, and the row stays in the
         * same folder. A provider that refuses answers nothing, which is the caller's null.
         */
        override fun rename(entry: ExportEntry, newName: String): ExportEntry? = runCatching {
            val uri = Uri.parse(entry.id)
            val renamed = resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }, null, null)
            if (renamed <= 0) null else ExportEntry(entry.id, newName, false)
        }.getOrNull()

        override fun delete(entry: ExportEntry) {
            resolver.delete(Uri.parse(entry.id), null, null)
        }
    }

    /** A picked folder through `DocumentsContract` (no androidx.documentfile). */
    private inner class TreeTarget(private val tree: Uri) : ExportTarget {
        override val root: String = DocumentsContract.getTreeDocumentId(tree)

        private fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)

        override fun list(dir: String): List<ExportEntry> {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir)
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            val out = ArrayList<ExportEntry>()
            resolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    out += ExportEntry(c.getString(0), name, c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                }
            } ?: throw IOException("folder not readable")
            return out
        }

        override fun folder(dir: String, name: String): String {
            find(dir, name)?.let { if (it.isDir) return it.id else throw IOException("a file has the folder's name") }
            val made = DocumentsContract.createDocument(resolver, uri(dir), DocumentsContract.Document.MIME_TYPE_DIR, name)
                ?: throw IOException("folder not created")
            return DocumentsContract.getDocumentId(made)
        }

        override suspend fun write(dir: String, name: String, mime: String, body: suspend (OutputStream) -> Unit) {
            val existing = find(dir, name)?.takeIf { !it.isDir }
            // Every write goes through a `<name>.part` document, which takes the name in one rename once the bytes are
            // all there: a file that is there is never opened, and a new one is never visible half written.
            val part = writePart(dir, "$name${ExportNames.PART}", mime, body)
            if (part != null) {
                if (renameOver(part, dir, name)) return
                // The complete file is still there, under the part's name: the write did not land, and saying so is the
                // only honest answer - the caller's body has already run and cannot run again.
                throw IOException("file not renamed")
            }
            // A provider that cannot rename gives no way to put a complete file under a name in one step, so the bytes
            // go to a part document first and are copied over the name once they are all there. Opening the name itself
            // and writing into it - what this did - left the user's file cut in half the moment a body threw, which is
            // the one thing a save must never do. The file being replaced is read before it is touched, so a copy that
            // fails part-way can put it back instead of leaving him half a page.
            val staged = stage(dir, "$name${ExportNames.PART}", mime, body)
            try {
                val previous = existing
                    ?.let { entry -> runCatching { read(dir, entry.name) }.getOrNull() }
                    ?.takeIf { it.size <= MAX_RESTORE_BYTES }
                val doc = existing?.let { uri(it.id) }
                    ?: DocumentsContract.createDocument(resolver, uri(dir), mime, name)
                    ?: throw IOException("file not created")
                try {
                    copyOver(staged, doc)
                } catch (e: Throwable) {
                    if (existing == null) {
                        runCatching { DocumentsContract.deleteDocument(resolver, doc) }
                    } else if (previous != null) {
                        runCatching { putBytes(doc, previous) }
                    }
                    throw e
                }
            } finally {
                runCatching { DocumentsContract.deleteDocument(resolver, staged) }
            }
        }

        /** Copies the complete [staged] part over [doc], replacing what it held. */
        private fun copyOver(staged: Uri, doc: Uri) {
            val from = resolver.openInputStream(staged) ?: throw IOException("file not readable")
            from.use { input ->
                // "wt" truncates a file being replaced; a provider without it gets plain "w" (on a new file, the same).
                val stream = runCatching { resolver.openOutputStream(doc, "wt") }.getOrNull()
                    ?: resolver.openOutputStream(doc, "w")
                    ?: throw IOException("file not writable")
                stream.buffered().use { out -> input.copyTo(out) }
            }
        }

        /** [bytes] written over [doc]: putting back a file a failed copy had already truncated. */
        private fun putBytes(doc: Uri, bytes: ByteArray) {
            val stream = runCatching { resolver.openOutputStream(doc, "wt") }.getOrNull()
                ?: resolver.openOutputStream(doc, "w")
                ?: throw IOException("file not writable")
            stream.buffered().use { it.write(bytes) }
        }

        /**
         * Writes [part] in [dir] and answers the document it made, or null when the provider cannot rename it.
         *
         * Null is not a failure: it means this provider gives no way to put a complete file under a name in one step, and
         * the caller has to write the file itself. What is left behind by a failed write is taken away here, so the
         * folder never keeps a part of a page.
         */
        private suspend fun writePart(dir: String, part: String, mime: String, body: suspend (OutputStream) -> Unit): Uri? {
            // Asked before a single byte is written: the caller's body writes once, so it may not be spent on a file
            // this provider would leave under the wrong name. The answer is a property of the folder and the provider,
            // not of the file, so it is kept for the life of the lease: it used to create, query and delete a probe
            // document for every single file an export wrote.
            val renameable = renameAnswers.getOrPut("$dir\u0000$mime") { canRenameIn(dir, mime, part) }
            if (!renameable) return null
            return stage(dir, part, mime, body)
        }

        /** Whether this provider renames a document in a folder, by folder and mime: one probe per folder per lease. */
        private val renameAnswers = HashMap<String, Boolean>()

        /** Whether a document created here can be renamed: the one step that puts a complete file under its name. */
        private fun canRenameIn(dir: String, mime: String, name: String): Boolean {
            val probe = runCatching { DocumentsContract.createDocument(resolver, uri(dir), mime, name) }.getOrNull() ?: return false
            return try {
                canRename(probe)
            } finally {
                runCatching { DocumentsContract.deleteDocument(resolver, probe) }
            }
        }

        /** [part] written in [dir] under a name of the app's own, and taken away again when the body fails. */
        private suspend fun stage(dir: String, part: String, mime: String, body: suspend (OutputStream) -> Unit): Uri {
            find(dir, part)?.takeIf { !it.isDir }?.let { runCatching { DocumentsContract.deleteDocument(resolver, uri(it.id)) } }
            val doc = DocumentsContract.createDocument(resolver, uri(dir), mime, part) ?: throw IOException("file not created")
            try {
                val stream = runCatching { resolver.openOutputStream(doc, "wt") }.getOrNull()
                    ?: resolver.openOutputStream(doc, "w")
                    ?: throw IOException("file not writable")
                stream.buffered().use { body(it) }
            } catch (e: Throwable) {
                runCatching { DocumentsContract.deleteDocument(resolver, doc) }
                throw e
            }
            return doc
        }

        /** Whether [doc] can be renamed, which is the one step that puts a complete file under its name. */
        private fun canRename(doc: Uri): Boolean = runCatching {
            resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c ->
                c.moveToFirst() && (c.getInt(0) and DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0
            } ?: false
        }.getOrDefault(false)

        /**
         * Renames [doc] to [name] in [dir], taking away a file of that name when the provider kept both.
         *
         * The system's own storage provider renames over a file in one step. One that answers a taken name with a free
         * one (`cover (1).jpg`) gets the file that was there taken away and the name asked for again, so a folder never
         * ends up holding both an old cover and a new one under a name nothing reads.
         */
        private fun renameOver(doc: Uri, dir: String, name: String): Boolean {
            val moved = runCatching { DocumentsContract.renameDocument(resolver, doc, name) }.getOrNull() ?: return false
            val id = runCatching { DocumentsContract.getDocumentId(moved) }.getOrNull() ?: return false
            if (find(dir, name)?.id == id) return true
            find(dir, name)?.takeIf { !it.isDir }?.let { old ->
                runCatching { DocumentsContract.deleteDocument(resolver, uri(old.id)) }
            }
            val again = runCatching { DocumentsContract.renameDocument(resolver, moved, name) }.getOrNull() ?: return false
            return find(dir, name)?.id == runCatching { DocumentsContract.getDocumentId(again) }.getOrNull()
        }

        override fun read(dir: String, name: String): ByteArray? = runCatching {
            val id = find(dir, name)?.takeIf { !it.isDir }?.id ?: return null
            resolver.openInputStream(uri(id))?.use { it.readBytes() }
        }.getOrNull()

        override fun rename(entry: ExportEntry, newName: String): ExportEntry? = runCatching {
            val doc = DocumentsContract.renameDocument(resolver, uri(entry.id), newName) ?: return@runCatching null
            ExportEntry(DocumentsContract.getDocumentId(doc), newName, false)
        }.getOrNull()

        override fun delete(entry: ExportEntry) {
            DocumentsContract.deleteDocument(resolver, uri(entry.id))
        }
    }

    companion object {
        /** The default destination, a folder of Downloads ([ExportFolders.DOWNLOADS_DIR]). */
        val DOWNLOADS_DIR: String = ExportFolders.DOWNLOADS_DIR
        private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
        /** The largest file a failed copy will read first to be able to put it back: a page, not a video. */
        private const val MAX_RESTORE_BYTES = 64 * 1024 * 1024
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class StudioExportModule {
    @Binds abstract fun targets(impl: SystemExportTargets): ExportTargets
    @Binds abstract fun composer(impl: RenderedPageComposer): PageComposer
}
