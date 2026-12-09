package com.azizjon.notes.reminders

import com.azizjon.notes.ui.EventFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventFilesTest {
    private val list = """# Upcoming

open: intro/not-an-event.md

## Events

### 2026-12-09 17:00 · Book club meeting
where: the corner café
open: meetups/plans/book-club-cheat-sheet.md
- [ ] 2026-12-09 Send them a thank-you message
open: `cooking/guides/bulgogi.html`
open: meetups/plans/book-club-cheat-sheet.md
open: ../outside.md
open: meetups/plans/agenda.pdf
open: ./meetups/plans/agenda.md

### 2026-12-10 10:30 · English class
where: the center

## Follow-ups

open: follow-ups/not-an-event.md
"""

    @Test
    fun anEventsOpenLinesGiveItsFilesInOrderEachOnce() {
        val up = ReminderPlan.parseUpcoming(list)
        val (meeting, english) = up.events
        assertEquals(
            listOf("meetups/plans/book-club-cheat-sheet.md", "cooking/guides/bulgogi.html", "meetups/plans/agenda.md"),
            EventFiles.of(up, meeting),
        )
        assertEquals(emptyList<String>(), EventFiles.of(up, english))
        // For the reminder tools it stays one of the event's key: value lines.
        assertEquals("./meetups/plans/agenda.md", meeting.meta["open"])
    }

    @Test
    fun aFileIsNamedByItsTitleAndMissingOnlyWhenTheListWouldHaveIt() {
        val titles = mapOf("meetups/plans/book-club-cheat-sheet.md" to "Book club: cheat sheet", "cooking/guides/bulgogi.html" to "Bulgogi")
        val sheet = EventFile.of("meetups/plans/book-club-cheat-sheet.md", titles)
        assertEquals("Book club: cheat sheet", sheet.title)
        assertFalse(sheet.page || sheet.missing)
        val guide = EventFile.of("cooking/guides/bulgogi.html", titles)
        assertTrue(guide.page && !guide.missing)
        val gone = EventFile.of("meetups/plans/agenda.md", titles)
        assertEquals("agenda", gone.title)
        assertTrue(gone.missing)
        assertTrue(EventFile.of("cooking/guides/nohutlu-tavuk.html", titles).missing)
        // A page outside a guides folder is not in the notes list, so it may still be on the phone.
        assertFalse(EventFile.of("meetups/posters/meetup-18.html", titles).missing)
    }
}
