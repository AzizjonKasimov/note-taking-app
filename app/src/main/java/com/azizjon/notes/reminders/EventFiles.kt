package com.azizjon.notes.reminders

import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.life.Pages

/**
 * The files an event names on its `open:` lines, such as a meeting's prep sheet or a cooking guide,
 * each a path from the repo's top:
 *
 * ```
 * ### 2026-12-12 14:00 · Book club meeting
 * where: the corner café
 * open: meetups/plans/2026-12-12-book-club-cheat-sheet.md
 * ```
 *
 * Today shows a button for each: a Markdown file opens in the read view, an HTML page in the guide
 * viewer. To [ReminderPlan] and the reminder bot's `plan.py`, an `open:` line is one more of the
 * event's `key: value` lines: they keep it where it is when they add steps, and move it to
 * `past.md` with its event (`ReminderPlanTest`); only the app reads it, and an event may have
 * several.
 */
object EventFiles {
    private val OPEN_RE = Regex("""^open:\s*(.*?)\s*$""")

    /**
     * The paths on [ev]'s `open:` lines, in order and each once. A path that leaves the repo, or names
     * neither a Markdown file nor an HTML page, is left out.
     */
    fun of(up: Upcoming, ev: Event): List<String> =
        (ev.line + 1 until ev.end)
            .mapNotNull { OPEN_RE.matchEntire(up.lines[it].trim())?.groupValues?.get(1) }
            .map { clean(it) }
            .filter { NoteFiles.isSafePath(it) && (it.endsWith(".md", ignoreCase = true) || Pages.isPage(it)) }
            .distinct()

    /** The path without what an agent may wrap it in: backticks, quotes, or a leading `./`. */
    fun clean(value: String): String = value.trim().trim('`', '"', '\'').trim().removePrefix("./")
}
