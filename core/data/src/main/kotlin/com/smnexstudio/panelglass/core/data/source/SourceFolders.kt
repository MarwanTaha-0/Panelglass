package com.smnexstudio.panelglass.core.data.source

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The grant on the folder the user picked as their Mihon library: kept across restarts and droppable on request. It is
 * the counterpart of the export destination's adoption with one difference: the first pick asks for reading alone, so
 * the scan cannot write inside the library by mistake.
 *
 * Writing is a separate, second grant ([adoptWriting]) because the only thing this app may put in a series folder is
 * the cover the user picked there, and a write grant taken silently at the first pick would make that permission
 * invisible to them. Until they grant it, [canWrite] is false and the cover stays in the app's own storage.
 */
interface SourceFolders {
    /** Keeps read access to [uri] (a tree the system picker returned); false when it cannot be kept. */
    fun adopt(uri: Uri): Boolean

    /**
     * Keeps read **and** write access to [uri]; false when the folder is not writable or the grant cannot be kept, in
     * which case the reading grant is all that is held and the caller falls back to it.
     */
    fun adoptWriting(uri: Uri): Boolean

    /** Whether the held grant on [uri] can write, which is what a cover written into the series folder needs. */
    fun canWrite(uri: String): Boolean

    /** Whether [uri]'s read grant is still held. The folder itself may still be gone from the card. */
    fun granted(uri: String): Boolean

    /** Drops the grant on [uri]. The folder and everything in it is left untouched. */
    fun forget(uri: String)

    /** The folder's own name for the screen; null when it cannot be read (its permission is gone). */
    fun label(uri: String): String?

    /** [label], else the last part of the folder's path (`primary:Mihon` → `Mihon`), so a folder is never nameless. */
    fun name(uri: String): String
}

@Singleton
class SystemSourceFolders @Inject constructor(@ApplicationContext private val context: Context) : SourceFolders {
    private val resolver get() = context.contentResolver
    private val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private val writing = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    override fun adopt(uri: Uri): Boolean {
        runCatching { resolver.takePersistableUriPermission(uri, flags) }
        return granted(uri.toString())
    }

    override fun adoptWriting(uri: Uri): Boolean {
        runCatching { resolver.takePersistableUriPermission(uri, writing) }
        return canWrite(uri.toString())
    }

    override fun canWrite(uri: String): Boolean {
        val tree = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
        return resolver.persistedUriPermissions.any { it.uri.toString() == tree.toString() && it.isWritePermission }
    }

    override fun granted(uri: String): Boolean {
        val tree = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
        return resolver.persistedUriPermissions.any { it.uri.toString() == tree.toString() && it.isReadPermission }
    }

    override fun forget(uri: String) {
        val tree = runCatching { Uri.parse(uri) }.getOrNull() ?: return
        // Releasing with a flag the grant does not hold throws, so the writing grant is released first when it is there.
        if (canWrite(uri)) runCatching { resolver.releasePersistableUriPermission(tree, writing) }
        runCatching { resolver.releasePersistableUriPermission(tree, flags) }
    }

    override fun label(uri: String): String? = runCatching {
        val tree = Uri.parse(uri)
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    override fun name(uri: String): String =
        label(uri) ?: Uri.parse(uri).lastPathSegment?.substringAfterLast(':').orEmpty()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SourceFoldersModule {
    @Binds
    abstract fun sourceFolders(impl: SystemSourceFolders): SourceFolders
}
