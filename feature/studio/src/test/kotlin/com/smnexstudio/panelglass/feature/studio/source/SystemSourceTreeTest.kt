package com.smnexstudio.panelglass.feature.studio.source

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.source.SystemSourceFolders
import com.smnexstudio.panelglass.feature.studio.export.SystemExportTargets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The picked folder through a real `ContentResolver` and a document provider that answers like the system's: a folder
 * that was deleted or moved out of the grant reads as gone, and a folder that is genuinely empty still reads as empty.
 *
 * The difference is the whole point. A provider may answer a folder that no longer exists with no rows, which is the same
 * answer an empty folder gives, and the screen said "no series here" - a library that looks empty - when the folder had
 * actually been deleted. The folder's own row is what tells the two apart.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemSourceTreeTest {

    private lateinit var provider: FakeDocumentsProvider
    private lateinit var tree: SystemSourceTree
    private val context: Context = ApplicationProvider.getApplicationContext()
    /**
     * A picker returns a bare tree grant. Entries below it are document URIs within that tree.
     */
    private val treeUri: Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Mihon")
    private val root: Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, "primary:Mihon")

    @Before
    fun setUp() {
        provider = Robolectric.buildContentProvider(FakeDocumentsProvider::class.java)
            .create(ProviderInfo().apply { authority = AUTHORITY })
            .get()
        tree = SystemSourceTree(context)
    }

    /** A folder with nothing in it is empty, not gone: the scan says "no series here", which is the truth. */
    @Test
    fun aFolderThatIsReallyEmptyListsAsEmpty() = runBlocking<Unit> {
        provider.folder("primary:Mihon", "Mihon")
        assertEquals(emptyList<SourceEntry>(), tree.children(treeUri))
    }

    /** A folder deleted (or moved out of the grant) answers with no rows: that is gone, and the screen asks for it again. */
    @Test
    fun aFolderThatWasDeletedReadsAsGoneRatherThanEmpty() {
        // The provider still answers the children query, it just holds nothing: exactly what a deleted folder looks like
        // from the app's side, and what used to read as an empty library.
        val gone = try {
            runBlocking { tree.children(treeUri) }
            null
        } catch (e: SourceGone) {
            e
        }
        assertEquals("the folder is gone", gone?.message)
    }

    /** A grant that was revoked is a provider that refuses, which is gone as well. */
    @Test
    fun aRevokedGrantReadsAsGone() {
        provider.refuse = true
        val refused = try {
            runBlocking { tree.children(treeUri) }
            null
        } catch (e: SourceGone) {
            e
        }
        assertEquals("the folder's permission is gone", refused?.message)
    }

    /** A folder that still holds something is listed as it is; the check never runs. */
    @Test
    fun aFolderWithChildrenIsListed() = runBlocking<Unit> {
        provider.folder("primary:Mihon", "Mihon")
        provider.file("primary:Mihon/Blue Box", "Blue Box", "vnd.android.document/directory", "primary:Mihon")
        provider.file("primary:Mihon/cover.jpg", "cover.jpg", "image/jpeg", "primary:Mihon", size = 120)
        val children = tree.children(root)
        assertEquals(listOf("Blue Box", "cover.jpg"), children.map { it.name })
        assertEquals(listOf(true, false), children.map { it.directory })
        assertEquals(120L, children.last().size)
    }

    @Test
    fun bothPickerRootsListAndScanThroughTheContentResolver() = runBlocking<Unit> {
        val roots = listOf(MihonSide.SOURCE to "primary:Mihon", MihonSide.SAVE to "primary:Download/Translated")
        val source = DocumentsContract.buildTreeDocumentUri(AUTHORITY, roots[0].second)
        val save = DocumentsContract.buildTreeDocumentUri(AUTHORITY, roots[1].second)
        // These are the production adoption calls used by the two picker callbacks. Robolectric persists the modes
        // actually passed to ContentResolver; it does not emulate the device picker's temporary grant or OEM policy.
        val folders = SystemSourceFolders(context)
        assertTrue(folders.adopt(source).kept)
        assertTrue(SaveDestination(SystemExportTargets(context)).choose(save.toString()))
        val persisted = context.contentResolver.persistedUriPermissions.associateBy { it.uri }
        assertEquals(true, persisted[source]?.isReadPermission)
        assertEquals(false, persisted[source]?.isWritePermission)
        assertEquals(true, persisted[save]?.isReadPermission)
        assertEquals(true, persisted[save]?.isWritePermission)

        for ((side, id) in roots) {
            val series = "$id/Blue Box"
            val chapter = "$series/Chapter 1"
            provider.folder(id, "Picked folder")
            provider.folder(series, "Blue Box", id)
            provider.folder(chapter, "Chapter 1", series)
            provider.file("$chapter/001.jpg", "001.jpg", "image/jpeg", chapter, size = 120)

            val picked = Uri.parse(checkNotNull(rootFor(side, source.toString(), save.toString())))
            assertEquals(2, picked.pathSegments.size)
            assertTrue("$side must pass the read grant gate before scanning", folders.granted(picked.toString()))
            assertEquals("Picked folder", tree.name(picked))
            val child = tree.children(picked).single()
            assertEquals(series, DocumentsContract.getDocumentId(child.uri))
            val found = MihonScan(tree).library(picked).single()
            assertEquals("Blue Box", found.name)
            assertEquals("Chapter 1", found.chapters.single().name)
            assertEquals(1, found.pages)
        }
    }

    /** The series' own ComicInfo is read through the same provider, so the tree's read path is exercised too. */
    @Test
    fun aTextFileIsReadBack() = runBlocking<Unit> {
        provider.folder("primary:Mihon", "Mihon")
        provider.file("primary:Mihon/ComicInfo.xml", "ComicInfo.xml", "text/xml", "primary:Mihon", text = "<ComicInfo/>")
        val doc = tree.children(root).single()
        assertEquals("<ComicInfo/>", tree.read(doc.uri, 1024))
    }

    /**
     * A document provider over an in-memory tree: a folder is a document whose children are the documents under it, and
     * a document that is not there answers with no rows at all - the behaviour this test exists to tell apart from an
     * empty folder.
     */
    class FakeDocumentsProvider : ContentProvider() {
        private class Doc(val name: String, val mime: String, val parent: String?, val size: Long, val text: String?)

        private val docs = LinkedHashMap<String, Doc>()

        /** Answers every query with the provider's own refusal, the way a revoked grant does. */
        var refuse = false

        fun folder(id: String, name: String, parent: String? = null) {
            docs[id] = Doc(name, DocumentsContract.Document.MIME_TYPE_DIR, parent, 0, null)
        }

        fun file(id: String, name: String, mime: String, parent: String, size: Long = 0, text: String? = null) {
            docs[id] = Doc(name, mime, parent, size, text)
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?,
        ): Cursor? {
            if (refuse) throw SecurityException("permission denied for $uri")
            val columns = projection ?: arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val segments = uri.pathSegments
            require(segments.size in 4..5 && segments[0] == "tree" && segments[2] == "document")
            // content://auth/tree/<tree>/document/<id>/children lists <id>'s children.
            if (segments.size == 5 && segments.last() == "children") {
                val parent = segments[segments.size - 2]
                val cursor = MatrixCursor(columns)
                docs.forEach { (id, doc) ->
                    if (doc.parent == parent) cursor.addRow(row(columns, id, doc))
                }
                return cursor
            }
            // content://auth/tree/<tree>/document/<id> is one document's own row: nothing when it is not there.
            val id = segments.lastOrNull().orEmpty()
            val doc = docs[id] ?: return MatrixCursor(columns)
            return MatrixCursor(columns).apply { addRow(row(columns, id, doc)) }
        }

        private fun row(columns: Array<out String>, id: String, doc: Doc): Array<Any?> = columns.map { column ->
            when (column) {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID -> id
                DocumentsContract.Document.COLUMN_DISPLAY_NAME -> doc.name
                DocumentsContract.Document.COLUMN_MIME_TYPE -> doc.mime
                DocumentsContract.Document.COLUMN_SIZE -> doc.size
                DocumentsContract.Document.COLUMN_FLAGS -> 0
                else -> null
            }
        }.toTypedArray()

        override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor? {
            val id = uri.pathSegments.lastOrNull().orEmpty()
            val text = docs[id]?.text ?: return null
            val file = java.io.File.createTempFile("doc", ".txt", context?.cacheDir)
            file.writeText(text)
            return android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private companion object {
        const val AUTHORITY = "com.smnexstudio.panelglass.test.documents"
    }
}
