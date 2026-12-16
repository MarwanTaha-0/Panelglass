package com.smnexstudio.panelglass.core.model

import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * The last lines a Studio run wrote, kept in memory so they can be sent from the phone.
 *
 * A run says what it did through the system log, and that log cannot be read on the phone without a computer: the line
 * per cleaned page, what each fill by the cleanup model cost, and the chapter's own read, translate and clean times.
 * This keeps the newest of them so Settings › Studio can write them to a file and hand it to the share sheet, which is
 * the only way a log leaves the phone with nothing plugged into it.
 *
 * A ring buffer with a cap, because a batch runs for hours and this is a diagnostic rather than a record: the newest
 * lines are the ones that say what is happening now. Thread-safe, since a run writes from its own thread while the
 * settings screen reads.
 */
object RunLog {
    /** How many lines are kept: a chapter of forty pages writes about forty of them, so this is a few chapters. */
    const val MAX_LINES = 800

    private val stamp: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val lines = ArrayDeque<String>()

    /** Keeps [line] with the wall clock beside it; the app's log keeps the same text without the time. */
    fun add(line: String) {
        val stamped = LocalTime.now().format(stamp) + "  " + line
        synchronized(lines) {
            if (lines.size >= MAX_LINES) lines.removeFirst()
            lines.addLast(stamped)
        }
    }

    /** The lines kept, oldest first: what the share row writes. */
    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

    fun clear() = synchronized(lines) { lines.clear() }
}
