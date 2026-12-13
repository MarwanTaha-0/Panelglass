package com.smnexstudio.panelglass.core.data.studio

import java.io.File
import java.util.UUID

/**
 * Where Studio pages live: `filesDir/studio/pages/<key>/original.<ext>`, with the page's layers (`clean.png`,
 * `mask.png`) beside it. Once imported, a page never depends on the picker's URI (its permission can be revoked).
 * A page keeps its directory when it is reordered or moved to another chapter, so only a delete touches the files.
 */
class StudioFiles(
    val root: File,
    /**
     * How one directory is moved, and moved back.
     *
     * A parameter because a move is the one step of a delete that can fail without raising anything - a full card, a
     * permission the system took back, a file the provider keeps open - and a test has to be able to make it fail the
     * way a phone does. Everything else here either works or throws.
     */
    private val move: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
    private val removeTrashDir: (File) -> Boolean = { it.deleteRecursively() },
) {
    /** Directories an import is still writing: not in the database yet, and not orphans. */
    private val pending = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * A fresh, empty page directory and its Studio-relative path (`pages/<key>`). It stays pending, safe from
     * [sweepOrphans], until [settle] is called once its page row is saved or the import dropped it.
     */
    fun newPageDir(): Pair<String, File> {
        val rel = "$PAGES/" + UUID.randomUUID().toString().replace("-", "")
        val dir = File(root, rel)
        dir.mkdirs()
        pending += rel
        return rel to dir
    }

    fun settle(rels: Collection<String>) {
        pending.removeAll(rels.toSet())
    }

    /** A Studio-relative path as a file. Only paths under the Studio root resolve; anything else is refused. */
    fun file(rel: String): File {
        val f = File(root, rel).canonicalFile
        require(f.path.startsWith(root.canonicalFile.path + File.separator)) { "outside the Studio root" }
        return f
    }

    /** Deletes a page directory (`pages/<key>`, or a file inside it: its directory goes). */
    fun deletePageDir(relFileOrDir: String) {
        val rel = if (relFileOrDir.count { it == '/' } >= 2) relFileOrDir.substringBeforeLast('/') else relFileOrDir
        if (!rel.startsWith("$PAGES/")) return
        runCatching { file(rel).deleteRecursively() }
    }

    /**
     * The manga's own cover, when the user chose one (`covers/<mangaId>.jpg`, 2 : 3); without it the first page of
     * the first chapter is shown.
     */
    fun cover(mangaId: Long): File = File(root, "$COVERS/$mangaId.jpg")

    // Unused today: Covers.clear deletes the file itself. Kept as the delete a caller can use without knowing the path.
    fun deleteCover(mangaId: Long) { cover(mangaId).delete() }

    /** The page directory a Studio-relative path belongs to (`pages/<key>`, or the directory of a file inside it). */
    fun pageDir(relFileOrDir: String): String =
        if (relFileOrDir.count { it == '/' } >= 2) relFileOrDir.substringBeforeLast('/') else relFileOrDir

    /** Bytes a page directory holds (`pages/<key>`, or a file inside it: its directory): the original and its layers. */
    fun pageBytes(relFileOrDir: String): Long {
        val rel = pageDir(relFileOrDir)
        if (!rel.startsWith("$PAGES/")) return 0
        return runCatching { file(rel).walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0)
    }

    /**
     * Bytes under every page directory, by [pageDir], from one walk of `pages/`: what [pageBytes] answers page by page,
     * for a caller that wants the whole library at once. A library of a few thousand pages is a few thousand directory
     * listings the other way round.
     */
    fun pageBytesByDir(): Map<String, Long> = runCatching {
        val out = HashMap<String, Long>()
        File(root, PAGES).listFiles()?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            var sum = 0L
            dir.walkTopDown().forEach { if (it.isFile) sum += it.length() }
            out["$PAGES/" + dir.name] = sum
        }
        out
    }.getOrDefault(emptyMap())

    // ---- the trash ---------------------------------------------------------------------------------

    /** Where deleted things wait: `trash/<entryId>/…`, with the rows they were made of in `rows.json` beside them. */
    fun trashRoot(): File = File(root, TRASH)

    fun trashDir(entryId: String): File = File(root, "$TRASH/$entryId")

    /**
     * What a move into the trash did: the directories that went, and the ones that refused to.
     *
     * The two lists are different things and are kept apart on purpose. A directory that was never there is a page whose
     * files an earlier crash or the user already took: leaving it out of the entry is honest. A directory that is there
     * and would not move is a page the app could not pick up, and a delete that carries on past it deletes the rows of a
     * page whose art stays behind - where the next sweep of orphans destroys it for good.
     */
    data class TrashMove(val moved: List<String> = emptyList(), val failed: List<String> = emptyList()) {
        /** Every directory that existed went, so the rows of this delete may be removed. */
        val complete: Boolean get() = failed.isEmpty()
    }

    /**
     * Moves page directories into an entry's trash directory, keeping the path they had inside it (`pages/<key>`), so a
     * restore is the same move in reverse.
     */
    fun moveToTrash(entryId: String, rels: List<String>): TrashMove {
        val moved = ArrayList<String>(rels.size)
        val failed = ArrayList<String>()
        for (rel in rels.distinct()) {
            if (!rel.startsWith("$PAGES/")) continue
            val from = File(root, rel)
            // Already gone: nothing to keep, and nothing a restore could bring back.
            if (!from.exists()) continue
            val to = File(trashDir(entryId), rel)
            to.parentFile?.mkdirs()
            if (move(from, to)) moved += rel else failed += rel
        }
        return TrashMove(moved, failed)
    }

    /**
     * Moves page directories out of one entry's trash directory into another, keeping the path they had inside it.
     *
     * A merge does this before the entry it came from is dropped. Moving them from the library root, as a fresh delete
     * does, found nothing there - the folders were already in the other entry - and dropping that entry then took the
     * only copy of those pages with it.
     */
    fun adoptFromTrash(entryId: String, fromEntryId: String, rels: List<String>): TrashMove {
        val moved = ArrayList<String>(rels.size)
        val failed = ArrayList<String>()
        for (rel in rels.distinct()) {
            if (!rel.startsWith("$PAGES/")) continue
            val from = File(trashDir(fromEntryId), rel)
            if (!from.exists()) continue
            val to = File(trashDir(entryId), rel)
            to.parentFile?.mkdirs()
            if (move(from, to)) moved += rel else failed += rel
        }
        return TrashMove(moved, failed)
    }

    /**
     * Moves an entry's page directories back to `pages/<key>`, and answers which of them are still in the trash.
     *
     * A page whose files were already gone is not one of them: there is nothing left to lose. A move the file system
     * refused is, because the entry is only deleted once everything still here has come back, and a path in this list
     * is the reason it is not.
     */
    fun restoreFromTrash(entryId: String, rels: List<String>): List<String> {
        val stuck = ArrayList<String>()
        for (rel in rels.distinct()) {
            if (!rel.startsWith("$PAGES/")) continue
            val from = File(trashDir(entryId), rel)
            if (!from.exists()) continue
            val to = File(root, rel)
            to.parentFile?.mkdirs()
            if (!move(from, to)) stuck += rel
        }
        return stuck
    }

    /** The series' cover into its trash entry, so a restore brings the cover back too. */
    fun moveCoverToTrash(entryId: String, mangaId: Long): Boolean {
        // A cover that was being written when the app died is not a cover: it is deleted here rather than carried into
        // the trash, where a restore would put half a picture back as the series' cover.
        File(cover(mangaId).path + COVER_PART).delete()
        val from = cover(mangaId)
        if (!from.exists()) return false
        val to = File(trashDir(entryId), COVER_IN_TRASH)
        to.parentFile?.mkdirs()
        return move(from, to)
    }

    /** The cover back out of a trash entry, for the series it is restored as (whose id may be a new one). */
    fun restoreCover(entryId: String, mangaId: Long): Boolean {
        val from = File(trashDir(entryId), COVER_IN_TRASH)
        if (!from.exists()) return false
        cover(mangaId).parentFile?.mkdirs()
        return move(from, cover(mangaId))
    }

    /**
     * Bytes an entry's directory holds, files and rows together: what the trash screen reports for it, and what the
     * cap is measured against.
     *
     * Measured from the entry rather than added up as the delete goes, because the rows are written after the page
     * files are counted and are part of what the entry takes: a snapshot holds every page row and every bubble row of
     * what was deleted, so a total of the page files alone was a trash that was bigger than its own index said.
     */
    fun trashBytes(entryId: String): Long =
        runCatching { trashDir(entryId).walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0)

    fun deleteTrashEntry(entryId: String): Boolean = runCatching {
        val dir = trashDir(entryId)
        !dir.exists() || (removeTrashDir(dir) && !dir.exists())
    }.getOrDefault(false)

    /**
     * Removes page directories no page row points at: what a killed import left behind. [known] are the page rows'
     * directories (`pages/<key>`).
     */
    fun sweepOrphans(known: Set<String>): Int {
        val dirs = File(root, PAGES).listFiles() ?: return 0
        var removed = 0
        for (d in dirs) {
            val rel = "$PAGES/${d.name}"
            if (rel !in known && rel !in pending && d.deleteRecursively()) removed++
        }
        return removed
    }

    companion object {
        const val PAGES = "pages"
        const val COVERS = "covers"
        /** The trash: deleted things wait here, under their own entry directory. */
        const val TRASH = "trash"
        /** A trashed series' cover inside its entry (`trash/<entryId>/cover.jpg`). */
        const val COVER_IN_TRASH = "cover.jpg"
        /** A cover being written sits at `covers/<mangaId>.jpg.part` until it is renamed into place. */
        const val COVER_PART = ".part"
        const val ORIGINAL = "original"
        /** The page with the source text removed (rebuilt from the original, the bubbles and the strokes). */
        // Old layers may have erased an untranslated effect: do not reuse their pixels under the new cleanup rule.
        const val CLEAN = "clean-v2.png"
        /** The page's brush strokes, as JSON (`PageStrokes`). */
        const val STROKES = "strokes.json"

        /** A layer file of the page whose original is [pageFile] (`pages/<key>/original.png` → `pages/<key>/clean.png`). */
        fun layer(pageFile: String, name: String) = pageFile.substringBeforeLast('/') + "/" + name
    }
}
