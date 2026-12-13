package com.smnexstudio.panelglass.core.data.source

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Whether the app still holds the grant on the folder it saved.
 *
 * The saved value and the platform's own report of the grant are two spellings of one folder, and they are not always
 * the same string: a tree id comes back encoded (`primary%3ADownload` for `primary:Download`), a trailing slash is
 * dropped, a document URI is built from the same tree. The screen that shipped compared the whole string, so any of
 * those read as "no grant" - and every folder the picker can return could hit it. These cases are the ones that
 * comparison got wrong.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TreeGrantTest {

    private val tree = "content://com.android.externalstorage.documents/tree/primary%3AMihon"

    private fun held(uri: String, read: Boolean = true, write: Boolean = true) = listOf(HeldGrant(uri, read, write))

    @Test
    fun theSameSpellingIsAGrant() {
        assertTrue(treeGranted(tree, held(tree)))
    }

    /** The form the platform reports back: the same tree id, written with the colon unencoded. */
    @Test
    fun anUnencodedTreeIdIsTheSameTree() {
        val reported = "content://com.android.externalstorage.documents/tree/primary:Mihon"
        assertTrue(treeGranted(tree, held(reported)))
        assertTrue(treeGranted(reported, held(tree)))
    }

    @Test
    fun aTrailingSlashIsTheSameTree() {
        assertTrue(treeGranted("$tree/", held(tree)))
        assertTrue(treeGranted(tree, held("$tree/")))
    }

    /** A folder that merely starts with the same letters is not the granted folder. */
    @Test
    fun aDifferentFolderInTheSameProviderIsNotAGrant() {
        val other = "content://com.android.externalstorage.documents/tree/primary%3AMihon2"
        assertFalse(treeGranted(other, held(tree)))
    }

    @Test
    fun aDifferentProviderIsNotAGrant() {
        val other = "content://com.android.providers.downloads.documents/tree/primary%3AMihon"
        assertFalse(treeGranted(other, held(tree)))
    }

    @Test
    fun aReadGrantDoesNotCoverWriting() {
        assertTrue(treeGranted(tree, held(tree, read = true, write = false)))
        assertFalse(treeGranted(tree, held(tree, read = true, write = false), needWrite = true))
    }

    @Test
    fun noGrantAtAll() {
        assertFalse(treeGranted(tree, emptyList()))
    }

    /** A document URI has no tree id to compare, so it falls back to the plain string. */
    @Test
    fun aNonTreeUriIsComparedAsWritten() {
        val doc = "content://com.android.externalstorage.documents/document/primary%3AMihon"
        assertTrue(treeGranted(doc, held(doc)))
        assertFalse(treeGranted(doc, held(tree)))
    }
}
