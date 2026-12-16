package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Settings › Studio › Share the run's log: writes the lines a Studio run kept to a text file and hands it to the phone's
 * own share sheet.
 *
 * A run reports itself through the system log, and that log cannot be read on the phone without a computer - a Play
 * Store log viewer cannot read another app's lines either - so this is the one way those lines leave the phone with
 * nothing plugged into it. The file is written inside the app's own storage, under `files/logs/`, which the app's
 * FileProvider already shares for the update installer: no permission is asked for, and nothing of the user's is written
 * anywhere else.
 *
 * **One file, one name, overwritten.** Nothing accumulates in the app: every share writes the same
 * `panelglass-run.txt` over itself, and any other `panelglass-run…` file an older build left in that folder is deleted
 * first. The lines in it are the ones [com.smnexstudio.panelglass.core.model.RunLog] keeps, which is capped in turn, so
 * a batch that runs for hours cannot grow the file past that cap.
 */
internal object RunLogShare {

    /** The one file this ever writes: the name does not change, so a second share replaces the first. */
    const val FILE_NAME = "panelglass-run.txt"

    /** Every name this app has given such a file, the timestamped ones from before the one-file rule included. */
    private const val NAME_PREFIX = "panelglass-run"

    /**
     * What the file holds: what the phone and the app are, because a timing line means nothing without them, then the
     * run's own lines as they were written.
     */
    fun text(header: List<String>, lines: List<String>): String =
        (header + listOf("", "---- the run's lines ----", "") + lines).joinToString("\n") + "\n"

    /** Writes [text] over the one file and answers it: the caller shares it, or says it failed. */
    fun write(context: Context, text: String): File {
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        // A file this app wrote under another name (the timestamped ones an earlier build made) is deleted rather than
        // left beside the new one: one share, one file, and nothing growing run after run.
        dir.listFiles()?.forEach { old -> if (old.name.startsWith(NAME_PREFIX) && old.name != FILE_NAME) old.delete() }
        return File(dir, FILE_NAME).apply { writeText(text) }
    }

    /** Opens the share sheet for [file] through the provider the app already has. */
    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // A chooser from a screen with no activity of its own still needs the new-task flag.
        val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }
    }
}
