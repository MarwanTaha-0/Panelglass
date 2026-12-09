package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.feature.studio.export.ExportTargets
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where a batch's finished chapters go, resolved at the moment they are written rather than when the batch started.
 *
 * A save is checked again for every chapter because the two ways it can stop are both things that happen to a phone
 * while a batch runs: the user revokes the folder's access, or the SD card the folder sits on is taken out. Asking the
 * destination each time turns that into a typed answer the batch can stop on, instead of a write failing halfway
 * through a chapter. The Mihon library folder the app remembers for scanning is read-only on purpose, so it is not a
 * save destination: a batch that writes asks for a folder it holds the write grant on, and says so when it has none.
 */
@Singleton
class SaveDestination @Inject constructor(private val targets: ExportTargets) {

    /** What a batch can do about saving right now. */
    sealed interface Ready {
        /** [save] writes into the picked folder, in [format]. */
        data class Ok(val save: LocalSave, val format: SaveFormat) : Ready

        /** No folder has been picked for saving yet: a batch runs, and nothing is written back. */
        data object NotChosen : Ready

        /** A folder was picked and the app no longer holds write access to it (revoked, or the card is gone). */
        data object PermissionLost : Ready
    }

    /**
     * The save to use for a chapter, from the picked folder [uri] and the chosen [format]; both are read from settings
     * by the caller so this stays a plain decision with no storage behind it.
     */
    fun ready(uri: String?, format: SaveFormat): Ready {
        if (uri.isNullOrBlank()) return Ready.NotChosen
        // open() is the permission check: it returns null exactly when the persisted grant is gone.
        val target = targets.open(uri) ?: return Ready.PermissionLost
        return Ready.Ok(LocalSave(target), format)
    }

    /** Keeps read and write access to [uri] (a tree the picker returned); false when it cannot be kept. */
    fun choose(uri: String): Boolean = targets.adopt(uri)
}
