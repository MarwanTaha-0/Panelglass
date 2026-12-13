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
 * What keeping a picked folder's grant did.
 *
 * [failure] is what stopped it, in the platform's own words, so a screen or a log can say why instead of only that it
 * did not work. A take that throws and a grant that is not listed are the same answer here, but not the same fact.
 */
data class GrantResult(val kept: Boolean, val failure: String? = null)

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
    /** Keeps read access to [uri] (a tree the system picker returned), and says what happened. */
    fun adopt(uri: Uri): GrantResult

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

    override fun adopt(uri: Uri): GrantResult {
        // Reported, not swallowed. A take that throws used to be indistinguishable from a grant that was never held, so
        // the only thing a screen could say was "pick it again", for every folder, with nothing to go on.
        val failure = runCatching { resolver.takePersistableUriPermission(uri, flags) }.exceptionOrNull()
        if (granted(uri.toString())) return GrantResult(true)
        val why = failure?.let { t -> t.message?.takeIf { it.isNotBlank() }?.let { "${t::class.java.simpleName}: $it" } ?: t::class.java.simpleName }
        android.util.Log.w(GRANT_TAG, "the grant on $uri was not kept: ${why ?: "not listed"}")
        return GrantResult(false, why)
    }

    override fun adoptWriting(uri: Uri): Boolean {
        runCatching { resolver.takePersistableUriPermission(uri, writing) }
        return canWrite(uri.toString())
    }

    override fun canWrite(uri: String): Boolean = treeGranted(uri, held(), needWrite = true)

    override fun granted(uri: String): Boolean = treeGranted(uri, held())

    /** The grants this app holds, as the comparison rule takes them. */
    private fun held(): List<HeldGrant> = resolver.persistedUriPermissions.map {
        HeldGrant(it.uri.toString(), it.isReadPermission, it.isWritePermission)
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

/** The line a run of a phone can be read back on when a folder's grant is not kept: `adb logcat -s PanelglassGrants`. */
private const val GRANT_TAG = "PanelglassGrants"

@Module
@InstallIn(SingletonComponent::class)
abstract class SourceFoldersModule {
    @Binds
    abstract fun sourceFolders(impl: SystemSourceFolders): SourceFolders
}
