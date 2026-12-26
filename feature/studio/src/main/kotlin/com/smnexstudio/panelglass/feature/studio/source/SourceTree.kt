package com.smnexstudio.panelglass.feature.studio.source

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import com.smnexstudio.panelglass.core.model.ComicInfo
import com.smnexstudio.panelglass.feature.studio.cache.StudioCaches
import com.smnexstudio.panelglass.feature.studio.importer.ArchiveReader
import com.smnexstudio.panelglass.feature.studio.importer.ImportLimits
import com.smnexstudio.panelglass.feature.studio.importer.readAtMost
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The abort handle of the read in flight, carried on the coroutine that does it.
 *
 * A DocumentsProvider query takes a [android.os.CancellationSignal] and nothing else about it is cancellable, so the
 * handle rides the coroutine context instead of a parameter through every step of the walk: [MihonFolderScan] puts one
 * on the read, and [SystemSourceTree] hands it to the provider. Cancelling it is what stops a query on a card that has
 * gone quiet from holding the scan open after the screen has given up on it.
 */
class ScanSignal(val signal: android.os.CancellationSignal) : kotlin.coroutines.CoroutineContext.Element {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<ScanSignal>
    override val key: kotlin.coroutines.CoroutineContext.Key<*> get() = Key
}

/** One entry of a Mihon folder: a folder, or a file inside one. [size] is 0 when the provider does not say. */
data class SourceEntry(val name: String, val uri: Uri, val directory: Boolean, val size: Long = 0)

/** What a chapter archive holds: every entry a page can come from, and its `ComicInfo.xml` when it has one. */
data class SourceArchive(
    val names: List<String>,
    val info: ComicInfo?,
    /** The first ComicInfo's own text, as the archive holds it, for a copy that must keep what this app cannot model. */
    val xml: String? = null,
)

/**
 * The picked Mihon folder, as the scan needs it: read a folder's entries, read a text file, read an archive. Written
 * as a seam so the layout rules above it are testable on the JVM against a fake, exactly like `ExportTarget` is for
 * the other direction.
 *
 * The only write is [writeCover]: one file, one name, inside one series folder, and only when the user granted writing
 * on the tree ([com.smnexstudio.panelglass.core.data.source.SourceFolders.adoptWriting]). Every read throws
 * [SourceGone] when the folder can no longer be read, which is what a revoked permission or a removed SD card looks
 * like; a refused write answers false and leaves the folder exactly as it was.
 */
interface SourceTree {
    /** [uri]'s own display name. */
    suspend fun name(uri: Uri): String

    /** [uri]'s direct children, hidden ones included (the scan skips them). */
    suspend fun children(uri: Uri): List<SourceEntry>

    /** A text file's bytes as UTF-8, at most [maxBytes]; null when it cannot be read. */
    suspend fun read(uri: Uri, maxBytes: Int): String?

    /** An archive's page candidates and its `ComicInfo.xml`; null when it cannot be opened or is not an archive. */
    suspend fun archive(uri: Uri): SourceArchive?

    /**
     * Writes [bytes] as `cover.jpg` inside the series folder [directory], and only that: a `cover.jpg` already there
     * belongs to Mihon or to an earlier pick, so it is left alone and this answers false rather than replacing it.
     * False too when the grant cannot write or the folder is gone.
     */
    suspend fun writeCover(directory: Uri, bytes: ByteArray): Boolean
}

/** The picked folder, or a folder inside it, can no longer be read: the grant is gone or the folder was removed. */
class SourceGone(message: String, cause: Throwable? = null) : IOException(message, cause)

@Singleton
class SystemSourceTree @Inject constructor(@ApplicationContext private val context: Context) : SourceTree {
    private val resolver get() = context.contentResolver

    /** Where an archive inside an archive is unpacked while it is read; the scan's own, so no import shares it. */
    private val scratch = StudioCaches.dir(context, StudioCaches.SOURCE_SCAN)

    /** A picker returns the tree grant, not a URI for the root document itself. Nested documents already have an id. */
    private fun asDocument(uri: Uri): Uri {
        val segments = uri.pathSegments
        return if (segments.size == 2 && segments.first() == "tree") {
            DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        } else uri
    }

    override suspend fun name(uri: Uri): String = withContext(Dispatchers.IO) {
        runCatching {
            resolver.query(asDocument(uri), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast(':').orEmpty()
    }

    override suspend fun children(uri: Uri): List<SourceEntry> = withContext(Dispatchers.IO) {
        val document = runCatching { asDocument(uri) }
            .getOrElse { throw SourceGone("the folder cannot be listed", it) }
        val children = runCatching {
            DocumentsContract.buildChildDocumentsUriUsingTree(document, DocumentsContract.getDocumentId(document))
        }.getOrElse { throw SourceGone("the folder cannot be listed", it) }
        val signal = currentCoroutineContext()[ScanSignal]?.signal
        val cursor = try {
            resolver.query(children, PROJECTION, null, null, null, signal)
        } catch (cancelled: android.os.OperationCanceledException) {
            // The screen gave up on this scan: that is a cancelled read, not a folder that went away.
            throw kotlinx.coroutines.CancellationException("the folder read was cancelled")
        } catch (e: SecurityException) {
            throw SourceGone("the folder's permission is gone", e)
        } catch (e: IllegalArgumentException) {
            throw SourceGone("the folder is gone", e)
        } ?: throw SourceGone("the folder is gone")
        cursor.use { c ->
            val entries = ArrayList<SourceEntry>(c.count)
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                entries += SourceEntry(
                    name = name,
                    uri = DocumentsContract.buildDocumentUriUsingTree(document, c.getString(0)),
                    directory = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = if (c.isNull(3)) 0L else c.getLong(3),
                )
            }
            // A provider can answer a folder that is no longer there with no rows, which is the same answer as an empty
            // folder - and "your library is empty" is the wrong thing to tell someone whose folder was deleted or moved
            // out of the grant. The folder's own row is asked for before an empty listing is believed.
            if (entries.isEmpty() && !documentExists(document)) throw SourceGone("the folder is gone")
            entries
        }
    }

    /**
     * Whether [uri]'s own document is still there: the provider answering the folder's own row, which a folder that
     * exists always has. A query that throws or hands back no cursor at all is "cannot tell", and "cannot tell" keeps the
     * empty listing: a scan that guessed "gone" would ask for a folder that is fine.
     */
    private fun documentExists(uri: Uri): Boolean = runCatching {
        resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() }
            ?: true
    }.getOrDefault(true)

    override suspend fun read(uri: Uri, maxBytes: Int): String? = withContext(Dispatchers.IO) {
        runCatching { resolver.openInputStream(uri)?.use { String(it.readAtMost(maxBytes), Charsets.UTF_8) } }.getOrNull()
    }

    override suspend fun archive(uri: Uri): SourceArchive? = withContext(Dispatchers.IO) {
        val pfd = runCatching { resolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return@withContext null
        try {
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { stream ->
                stream.channel.use { channel ->
                    val names = ArrayList<String>()
                    // A scan killed mid-archive left its unpacking here, and the per-entry delete it would have run
                    // never did: this archive starts from an empty folder rather than on top of that.
                    //
                    // One folder per call, and not the shared one cleared in place: the Mihon screen scanning a folder
                    // while a batch scans the same one deleted the other's unpacked inner archives under it, and the
                    // chapter came back with no page count - or with the wrong one - for no reason the user could see.
                    val work = File(scratch, "scan-" + System.nanoTime())
                    var xml: String? = null
                    val info = try {
                        work.mkdirs()
                        ArchiveReader(ImportLimits(), work).read(
                            channel, onImage = { name, _ -> names += name }, onXml = { if (xml == null) xml = it },
                        )
                    } finally {
                        work.deleteRecursively()
                    }
                    SourceArchive(names, info, xml)
                }
            }
        } catch (e: IOException) {
            // An archive the importer refuses (RAR, encrypted, a lie about its own sizes) is a chapter with no page
            // count, not a scan that fails: the row says so and the rest of the series still lists.
            null
        } catch (e: RuntimeException) {
            // commons-compress throws its own unchecked exceptions (a 7z header needing more memory than allowed).
            null
        } catch (e: OutOfMemoryError) {
            // An archive can cost the heap its memory before its index is read (a file declaring half a million
            // entries), and an Error is what nothing above this catches: the Mihon screen would die on every open. One
            // chapter with no page count is what the row can say, and the rest of the series still lists.
            null
        }
    }

    override suspend fun writeCover(directory: Uri, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            // A name already taken is answered by the provider with a second file ("cover (1).jpg"), so the folder is
            // asked first: an existing cover.jpg is never replaced.
            if (children(directory).any { it.name.equals(COVER_NAME, ignoreCase = true) }) return@runCatching false
            val doc = DocumentsContract.createDocument(resolver, asDocument(directory), "image/jpeg", COVER_NAME)
                ?: return@runCatching false
            // The document exists from the create onwards, so a write that fails used to leave an empty cover.jpg in the
            // user's own folder - and the check above then refused to replace it for good, leaving Mihon a blank cover.
            // It is taken away again instead, so the next save starts from a folder that has no cover at all.
            val written = runCatching { resolver.openOutputStream(doc, "wt")?.use { it.write(bytes) } != null }
                .getOrDefault(false)
            if (!written) runCatching { DocumentsContract.deleteDocument(resolver, doc) }
            written
        }.getOrElse { false }
    }

    private companion object {
        const val COVER_NAME = "cover.jpg"

        val PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SourceTreeModule {
    @Binds
    abstract fun sourceTree(impl: SystemSourceTree): SourceTree
    @Binds
    abstract fun chapterWriter(impl: ChapterSaver): ChapterWriter
    @Binds
    abstract fun chapterCopier(impl: SourceCopier): ChapterCopier
    @Binds
    abstract fun summarySource(impl: SummaryTranslator): SummarySource
}
