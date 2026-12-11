package com.azizjon.notes.people.followup

import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Keeping in touch (Notes 2.14; the user asked on 2026-12-11 for reminders to follow up with the
 * people he knows, so they remember him, and chose "everyone, every 3 months"). Each person comes
 * up again [DEFAULT_DAYS] after their latest note, unless the user gave them a rhythm of their own
 * or "never" ([PersonEntity.keepInTouchDays]), or put them off ([PersonEntity.snoozedUntil]). The
 * latest note stands for the last talk, so telling the assistant about a talk, or Done on Today,
 * starts the count again. Pure, so the screens, the 08:00 reminder, and the tests agree.
 */
object KeepInTouch {
    const val DEFAULT_DAYS = 90

    /** How far "Later" puts someone off. */
    const val LATER_DAYS = 7L

    /** How many Today shows; the rest wait on the People tab, longest overdue first. */
    const val ON_TODAY = 3

    /** The rhythms the screens offer, in days; 0 is never. */
    val CHOICES = listOf(30, 60, 90, 180, 365, 0)

    /** Where one person stands: [dueOn] is null when the user never wants reminding about them. */
    class Status(
        val person: PersonEntity,
        val everyDays: Int,
        val lastTalk: LocalDate,
        /** The latest note about them, the talk that [lastTalk] dates; null when none is saved. */
        val lastNote: InteractionEntity?,
        val dueOn: LocalDate?,
        /** Who they are, in a few words: work, place, how the user knows them ([NetworkSnapshot.identityLines]). */
        val about: String = "",
    ) {
        fun isDue(today: LocalDate): Boolean = dueOn != null && !dueOn.isAfter(today)
    }

    fun everyDays(person: PersonEntity): Int = person.keepInTouchDays ?: DEFAULT_DAYS

    fun snoozedUntil(person: PersonEntity): LocalDate? =
        person.snoozedUntil.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /**
     * Everyone the reminders are about: not the user, not archived. A note from a web lookup (Network
     * App had them) is not a talk, so it does not count.
     */
    fun statuses(snapshot: NetworkSnapshot, zone: ZoneId): List<Status> {
        val talks = snapshot.interactions.filter { it.origin != InteractionEntity.ORIGIN_WEB }.groupBy { it.personId }
        val about = snapshot.identityLines()
        return snapshot.people.filter { !it.isSelf && !it.archived }.map { person ->
            val last = talks[person.id]?.maxWithOrNull(compareBy<InteractionEntity>({ it.occurredAt }, { it.id }))
            val lastTalk = day(last?.occurredAt ?: person.createdAt, zone)
            val every = everyDays(person)
            val due = if (every <= 0) {
                null
            } else {
                val byRhythm = lastTalk.plusDays(every.toLong())
                val later = snoozedUntil(person)
                if (later != null && later.isAfter(byRhythm)) later else byRhythm
            }
            Status(person, every, lastTalk, last, due, about[person.id].orEmpty())
        }
    }

    /** Who is due by [today], longest overdue first. */
    fun due(snapshot: NetworkSnapshot, today: LocalDate, zone: ZoneId): List<Status> =
        statuses(snapshot, zone).filter { it.isDue(today) }.sortedWith(ORDER)

    /** The People tab's lists: who is due now, who comes next, and who the user never wants reminding about. */
    class Overview(val due: List<Status>, val next: List<Status>, val never: List<Status>) {
        val size: Int get() = due.size + next.size + never.size
    }

    fun overview(snapshot: NetworkSnapshot, today: LocalDate, zone: ZoneId): Overview {
        val (never, rest) = statuses(snapshot, zone).partition { it.dueOn == null }
        val (due, next) = rest.sortedWith(ORDER).partition { it.isDue(today) }
        return Overview(due, next, never.sortedBy { it.person.name.lowercase(Locale.ROOT) })
    }

    /** Order of the lists: soonest due first, then by name; nobody without a rhythm. */
    val ORDER: Comparator<Status> = compareBy<Status>({ it.dueOn }, { it.person.name.lowercase(Locale.ROOT) })

    /** "every month", "every 3 months", "every year", "never", or "every 45 days" for a rhythm of an agent's own. */
    fun rhythm(days: Int): String = when (days) {
        0 -> "never"
        7 -> "every week"
        14 -> "every 2 weeks"
        30 -> "every month"
        365 -> "every year"
        else -> if (days % 30 == 0 && days in 60..330) "every ${days / 30} months" else "every $days days"
    }

    /** A chip's label for one of the [CHOICES]. */
    fun choiceLabel(days: Int): String = when (days) {
        0 -> "Never"
        30 -> "1 month"
        365 -> "1 year"
        else -> if (days % 30 == 0) "${days / 30} months" else "$days days"
    }

    /** "Last talk 3 months ago", or "Added 4 months ago" for someone with no note saved. */
    fun lastTalkLabel(status: Status, today: LocalDate): String =
        (if (status.lastNote == null) "Added " else "Last talk ") + ago(status.lastTalk, today)

    /** "today", "yesterday", "5 days ago", "3 weeks ago", "2 months ago", "a year ago". */
    fun ago(day: LocalDate, today: LocalDate): String {
        val days = ChronoUnit.DAYS.between(day, today)
        return when {
            days <= 0 -> "today"
            days == 1L -> "yesterday"
            else -> "${span(days)} ago"
        }
    }

    /** When someone is due, from [today]: "due today", "3 days late", "in 2 weeks", or "never". */
    fun whenDue(status: Status, today: LocalDate): String {
        val due = status.dueOn ?: return "never"
        val days = ChronoUnit.DAYS.between(today, due)
        return when {
            days == 0L -> "due today"
            days < 0 -> "${span(-days)} late"
            days == 1L -> "tomorrow"
            else -> "in ${span(days)}"
        }
    }

    /** "1 day", "6 days", "2 weeks", "3 months", "a year", "2 years": rough, for a glance. */
    private fun span(days: Long): String = when {
        days < 14 -> if (days == 1L) "1 day" else "$days days"
        days < 60 -> "${days / 7} weeks"
        days < 365 -> "${days / 30} months"
        days < 730 -> "a year"
        else -> "${days / 365} years"
    }

    /** What they last talked about: the latest note, cut to [max] characters, or null without one. */
    fun lastTalkText(status: Status, max: Int = 160): String? {
        val text = status.lastNote?.note?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.length <= max) return text
        val cut = text.take(max - 1)
        return cut.substring(0, cut.lastIndexOf(' ').takeIf { it > max / 2 } ?: cut.length).trimEnd(',', ';', ':', ' ') + "…"
    }

    /**
     * What the Ideas button sends the assistant: the person's name and number, so it reads the
     * right person at once. The assistant's prompt says how to answer it (2.14).
     */
    fun ideasRequest(person: PersonEntity): String = "Ideas to follow up with ${person.name} (person ${person.id})"

    /**
     * The message at the end of the assistant's follow-up ideas: what comes after a line that starts
     * with "Message:", the format its prompt asks for; null in any other reply.
     */
    fun ideasMessage(reply: String): String? {
        val lines = reply.lines()
        val at = lines.indexOfLast { MESSAGE_LINE.containsMatchIn(it) }
        if (at < 0) return null
        val first = MESSAGE_LINE.replaceFirst(lines[at], "")
        return (listOf(first) + lines.drop(at + 1)).joinToString("\n").trim().takeIf { it.isNotEmpty() }
    }

    private val MESSAGE_LINE = Regex("^\\s*Message\\s*:\\s*", RegexOption.IGNORE_CASE)

    /** The note that Done saves: the user reached out today, which starts the count again. */
    fun reachedOutNote(person: PersonEntity): String = "Reached out to ${person.name}."

    /** "2 Sep 2026", for the person page. */
    fun date(day: LocalDate): String = day.format(DATE)

    fun day(millis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
}
