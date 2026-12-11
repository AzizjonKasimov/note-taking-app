package com.azizjon.notes.people.followup

import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonEntity
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who is due to be contacted again (Notes 2.14). Made-up people only. */
class KeepInTouchTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val today = LocalDate.of(2026, 12, 11)

    private fun millis(day: LocalDate) = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun person(id: Long, name: String, added: LocalDate = LocalDate.of(2026, 1, 1), days: Int? = null, later: String = "", self: Boolean = false, archived: Boolean = false) =
        PersonEntity(id = id, name = name, createdAt = millis(added), updatedAt = millis(added), keepInTouchDays = days, snoozedUntil = later, isSelf = self, archived = archived)

    private fun note(id: Long, personId: Long, day: LocalDate, text: String = "Talked.", origin: String = InteractionEntity.ORIGIN_ASSISTANT) =
        InteractionEntity(id = id, personId = personId, note = text, occurredAt = millis(day), createdAt = millis(day), origin = origin)

    private fun status(snapshot: NetworkSnapshot, id: Long) = KeepInTouch.statuses(snapshot, zone).single { it.person.id == id }

    @Test
    fun everyoneIsDueThreeMonthsAfterTheirLatestNote() {
        val snapshot = NetworkSnapshot(
            people = listOf(person(1, "Dana Whitfield")),
            interactions = listOf(note(1, 1, LocalDate.of(2026, 8, 1)), note(2, 1, LocalDate.of(2026, 9, 2))),
        )
        val dana = status(snapshot, 1)
        assertEquals(LocalDate.of(2026, 9, 2), dana.lastTalk)
        assertEquals(LocalDate.of(2026, 12, 1), dana.dueOn)
        assertTrue(dana.isDue(today))
        assertEquals("10 days late", KeepInTouch.whenDue(dana, today))
    }

    @Test
    fun someoneWithoutNotesCountsFromWhenTheyWereAdded() {
        val snapshot = NetworkSnapshot(people = listOf(person(1, "Priya Raman", added = LocalDate.of(2026, 11, 1))))
        val priya = status(snapshot, 1)
        assertNull(priya.lastNote)
        assertEquals("Added 2 months ago", KeepInTouch.lastTalkLabel(priya, LocalDate.of(2027, 1, 5)))
        assertEquals(LocalDate.of(2027, 1, 30), priya.dueOn)
        assertFalse(priya.isDue(today))
    }

    @Test
    fun aWebLookupIsNotATalk() {
        val snapshot = NetworkSnapshot(
            people = listOf(person(1, "Jordan Kim")),
            interactions = listOf(note(1, 1, LocalDate.of(2026, 6, 1)), note(2, 1, LocalDate.of(2026, 12, 1), origin = InteractionEntity.ORIGIN_WEB)),
        )
        assertEquals(LocalDate.of(2026, 6, 1), status(snapshot, 1).lastTalk)
    }

    @Test
    fun aRhythmOfTheirOwnOrNever() {
        val talk = LocalDate.of(2026, 11, 1)
        val snapshot = NetworkSnapshot(
            people = listOf(person(1, "Monthly", days = 30), person(2, "Never", days = 0)),
            interactions = listOf(note(1, 1, talk), note(2, 2, LocalDate.of(2020, 1, 1))),
        )
        assertEquals(LocalDate.of(2026, 12, 1), status(snapshot, 1).dueOn)
        assertNull(status(snapshot, 2).dueOn)
        assertFalse(status(snapshot, 2).isDue(today))
        assertEquals("never", KeepInTouch.whenDue(status(snapshot, 2), today))
    }

    @Test
    fun laterPutsSomeoneOffButNeverBringsThemSooner() {
        val talk = LocalDate.of(2026, 9, 1)
        val snapshot = NetworkSnapshot(
            people = listOf(person(1, "Put off", later = "2026-12-18"), person(2, "Old later", later = "2026-10-01"), person(3, "Bad date", later = "soon")),
            interactions = listOf(note(1, 1, talk), note(2, 2, talk), note(3, 3, talk)),
        )
        assertEquals(LocalDate.of(2026, 12, 18), status(snapshot, 1).dueOn)
        assertFalse(status(snapshot, 1).isDue(today))
        assertEquals(LocalDate.of(2026, 11, 30), status(snapshot, 2).dueOn)
        assertEquals(LocalDate.of(2026, 11, 30), status(snapshot, 3).dueOn)
    }

    @Test
    fun theUserAndArchivedPeopleAreLeftOut() {
        val old = LocalDate.of(2025, 1, 1)
        val snapshot = NetworkSnapshot(
            people = listOf(person(1, "Me", added = old, self = true), person(2, "Gone", added = old, archived = true), person(3, "Sam Lee", added = old)),
        )
        assertEquals(listOf(3L), KeepInTouch.due(snapshot, today, zone).map { it.person.id })
    }

    @Test
    fun theLongestOverdueComeFirst() {
        val snapshot = NetworkSnapshot(
            people = listOf(person(1, "Recent"), person(2, "Oldest"), person(3, "Also old"), person(4, "Not yet")),
            interactions = listOf(
                note(1, 1, LocalDate.of(2026, 9, 10)),
                note(2, 2, LocalDate.of(2026, 5, 1)),
                note(3, 3, LocalDate.of(2026, 5, 1)),
                note(4, 4, LocalDate.of(2026, 12, 1)),
            ),
        )
        assertEquals(listOf("Also old", "Oldest", "Recent"), KeepInTouch.due(snapshot, today, zone).map { it.person.name })
    }

    @Test
    fun wordsForTheScreens() {
        assertEquals("every 3 months", KeepInTouch.rhythm(90))
        assertEquals("every month", KeepInTouch.rhythm(30))
        assertEquals("every year", KeepInTouch.rhythm(365))
        assertEquals("never", KeepInTouch.rhythm(0))
        assertEquals("every 45 days", KeepInTouch.rhythm(45))
        assertEquals(listOf("1 month", "2 months", "3 months", "6 months", "1 year", "Never"), KeepInTouch.CHOICES.map(KeepInTouch::choiceLabel))
        assertEquals("3 months ago", KeepInTouch.ago(LocalDate.of(2026, 9, 2), today))
        assertEquals("yesterday", KeepInTouch.ago(today.minusDays(1), today))
        assertEquals("2 weeks ago", KeepInTouch.ago(today.minusDays(15), today))
        assertEquals("2 Sep 2026", KeepInTouch.date(LocalDate.of(2026, 9, 2)))
    }

    @Test
    fun copyMessageTakesTheMessageAtTheEndOfTheIdeas() {
        val ideas = """
            1. Ask how the move to Seoul went.
            2. Invite them to the meetup on 19 December.

            Message:
            Hi Dana! How was the move to Seoul?
            We have a meetup on 19 December, and you are welcome to come.
        """.trimIndent()
        assertEquals("Hi Dana! How was the move to Seoul?\nWe have a meetup on 19 December, and you are welcome to come.", KeepInTouch.ideasMessage(ideas))
        assertEquals("Hi Dana!", KeepInTouch.ideasMessage("1. Say hello.\nmessage: Hi Dana!"))
        assertNull(KeepInTouch.ideasMessage("Saved on Dana Whitfield that she is moving to Seoul."))
        assertNull(KeepInTouch.ideasMessage("1. Ask about the move.\nMessage:"))
    }

    @Test
    fun theLastTalkIsCutAtAWord() {
        val long = "Dana Whitfield is moving to Seoul in December and is looking for a frontend role at a small company that builds tools for designers and their teams."
        val snapshot = NetworkSnapshot(people = listOf(person(1, "Dana Whitfield")), interactions = listOf(note(1, 1, today, text = long)))
        val text = KeepInTouch.lastTalkText(status(snapshot, 1), max = 60)!!
        assertTrue(text, text.length <= 60 && text.endsWith("…") && text.startsWith("Dana Whitfield is moving to Seoul"))
        assertEquals("Ideas to follow up with Dana Whitfield (person 1)", KeepInTouch.ideasRequest(snapshot.people.single()))
    }
}
