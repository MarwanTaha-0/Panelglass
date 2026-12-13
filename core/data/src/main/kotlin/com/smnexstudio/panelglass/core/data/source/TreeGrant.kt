package com.smnexstudio.panelglass.core.data.source

import android.net.Uri
import android.provider.DocumentsContract

/** One persisted grant, as `ContentResolver.persistedUriPermissions` reports it. */
data class HeldGrant(val uri: String, val read: Boolean, val write: Boolean)

/**
 * Whether one of [held] is a grant on the tree [uri] names.
 *
 * Compared by authority and tree id rather than by the whole string. A URI is written in one place and read in another -
 * saved with `Uri.toString()`, parsed back, reported by the platform - and the two spellings of one folder need not be
 * identical: a tree id that comes back encoded (`primary%3ADownload` against `primary:Download`), a trailing slash, or a
 * document URI built from the same tree all describe the grant this app holds. An exact string compare answers "no
 * grant" for any of those, and it does so for every folder the picker can return, which is a screen that says a folder
 * it just took cannot be read.
 *
 * [needWrite] asks for the writing grant instead of the reading one. A URI that is not a tree falls back to the plain
 * string compare, because there is no tree id to compare.
 */
fun treeGranted(uri: String, held: List<HeldGrant>, needWrite: Boolean = false): Boolean {
    val tree = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
    val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
    return held.any { grant ->
        (if (needWrite) grant.write else grant.read) && sameTree(grant.uri, tree, id)
    }
}

private fun sameTree(other: String, tree: Uri, id: String?): Boolean {
    if (other == tree.toString()) return true
    val parsed = runCatching { Uri.parse(other) }.getOrNull() ?: return false
    if (parsed.authority != tree.authority) return false
    if (id == null) return false
    // getTreeDocumentId decodes the path segment it reads, so the two ids are compared as the folder's own name.
    return runCatching { DocumentsContract.getTreeDocumentId(parsed) }.getOrNull() == id
}
