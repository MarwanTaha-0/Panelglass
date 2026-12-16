package com.smnexstudio.panelglass.feature.settings

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Settings › Studio › Share the run's log: writes the lines a Studio run kept to a text file and hands it to the phone's
 * own share sheet.
 *
 * A run reports itself through the system log, and that log cannot be read on the phone without a computer - a Play
 * Store log viewer cannot read another app's lines either - so this is the one way those lines leave the phone with
 * nothing plugged into it. The file is written inside the app's own storage, under `files/logs/`, which the app's
 * FileProvider already shares for the update installer: no permission is asked for, and nothing of the user's is written
 * anywhere else.
 */
internal object RunLogShare {

    /** The file's name: the minute it was written, so two shares are told apart in a chat. */
    private val NAME_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")

    /**
     * What the file holds: what the phone and the app are, because a timing line means nothing without them, then the
     * run's own lines as they were written.
     */
    fun text(header: List<String>, lines: List<String>): String =
        (header + listOf("", "---- the run's lines ----", "") + lines).joinToString("\n") + "\n"

    fun fileName(now: LocalDateTime = LocalDateTime.now()): String = "panelglass-run-" + now.format(NAME_STAMP) + ".txt"

    /** Writes [text] to a new file under `files/logs/` and answers it: the caller shares it, or says it failed. */
    fun write(context: Context, text: String): File {
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        return File(dir, fileName()).apply { writeText(text) }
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
