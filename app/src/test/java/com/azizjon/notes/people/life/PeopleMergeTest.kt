package com.azizjon.notes.people.life

import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** People's files merged record by record (Notes 2.7). Made-up people only. */
class PeopleMergeTest {
    private fun person(vararg extra: Pair<String, Any>) = JSONObject()
        .put("id", 12).put("name", "Dana Whitfield").put("location", "Berlin").put("contact", "dana@example.test")
        .put("tags", "design").put("createdAt", 1_000).put("updatedAt", 2_000)
        .apply { extra.forEach { (k, v) -> put(k, v) } }

    private fun need(id: Int, text: String) = JSONObject().put("id", id).put("personId", 12).put("text", text)
        .put("status", "active").put("lastConfirmedAt", 20).put("createdAt", 20)

    private fun note(id: Int, text: String, at: Int) = JSONObject().put("id", id).put("personId", 12).put("note", text)
        .put("occurredAt", at).put("createdAt", at).put("origin", "manual")

    private fun file(person: JSONObject = person(), needs: List<JSONObject> = emptyList(), notes: List<JSONObject> = emptyList()) =
        PeopleMerge.write(person, mapOf("needs" to needs, "interactions" to notes), 10)

    private fun needs(text: String) = PeopleMerge.parse(text).sections.getValue("needs").map { it.optString("text") }

    @Test
    fun changesToDifferentRecordsAreBothKept() {
        val base = file(needs = listOf(need(1, "Needs a bookkeeper."), need(2, "Wants a mentor.")))
        val phone = file(needs = listOf(need(1, "Needs a bookkeeper by March."), need(2, "Wants a mentor.")))
        val pc = file(needs = listOf(need(1, "Needs a bookkeeper."), need(2, "Wants a robotics mentor.")))

        assertEquals(listOf("Needs a bookkeeper by March.", "Wants a robotics mentor."), needs(PeopleMerge.merge(base, phone, pc)))
    }

    @Test
    fun whereBothChangedOneRecordTheFilesVersionWins() {
        val base = file(needs = listOf(need(1, "Needs a bookkeeper.")))
        val phone = file(needs = listOf(need(1, "Needs an accountant.")))
        val pc = file(needs = listOf(need(1, "Needs a tax adviser.")))

        assertEquals(listOf("Needs a tax adviser."), needs(PeopleMerge.merge(base, phone, pc)))
    }

    @Test
    fun aRecordRemovedOnOneSideAndChangedOnTheOtherIsKeptChanged() {
        val base = file(needs = listOf(need(1, "Needs a bookkeeper."), need(2, "Wants a mentor.")))
        val phone = file(needs = listOf(need(1, "Needs a bookkeeper by March.")))
        val pc = file(needs = listOf(need(2, "Wants a mentor.")))

        // Need 1: removed on the PC, changed on the phone, so kept. Need 2: removed on the phone, as it was on the PC.
        assertEquals(listOf("Needs a bookkeeper by March."), needs(PeopleMerge.merge(base, phone, pc)))
    }

    @Test
    fun eachFieldOfThePersonMergesOnItsOwn() {
        val base = file()
        val phone = file(person(("location" to "Seoul")))
        val pc = file(person(("tags" to "design, investors")))

        val merged = PeopleMerge.parse(PeopleMerge.merge(base, phone, pc)).person
        assertEquals("Seoul", merged.getString("location"))
        assertEquals("design, investors", merged.getString("tags"))
    }

    @Test
    fun keepInTouchFieldsMergeOnTheirOwnAndComeBackToTheDefault() {
        val base = file(person("keepInTouchDays" to 90))
        // The phone puts them off; an agent on the PC sets every month.
        val phone = file(person("keepInTouchDays" to 90, "snoozedUntil" to "2026-12-18"))
        val pc = file(person("keepInTouchDays" to 30))
        val merged = PeopleMerge.parse(PeopleMerge.merge(base, phone, pc)).person
        assertEquals(30, merged.getInt("keepInTouchDays"))
        assertEquals("2026-12-18", merged.getString("snoozedUntil"))

        // Taken off on one side and left alone on the other: back to everyone's default.
        val back = PeopleMerge.parse(PeopleMerge.merge(base, file(), base)).person
        assertFalse(back.has("keepInTouchDays"))
    }

    @Test
    fun keepInTouchFieldsAnAgentWritesAreReadOrRefused() {
        val zone = ZoneId.of("Asia/Seoul")
        fun read(vararg extra: Pair<String, Any>) = PeopleMerge.imported(PeopleMerge.parse(file(person(*extra))), 0L, zone).person

        assertEquals(30, read("keepInTouchDays" to 30).keepInTouchDays)
        assertEquals(30, read("keepInTouchDays" to "30").keepInTouchDays)
        assertEquals(0, read("keepInTouchDays" to 0).keepInTouchDays)
        assertNull(read().keepInTouchDays)
        assertEquals("2027-01-05", read("snoozedUntil" to " 2027-01-05 ").snoozedUntil)
        assertEquals("", read("snoozedUntil" to "").snoozedUntil)
        listOf("keepInTouchDays" to -1, "keepInTouchDays" to 3651, "keepInTouchDays" to "monthly", "keepInTouchDays" to 1.5, "snoozedUntil" to "next week")
            .forEach { bad ->
                assertTrue("$bad must be refused", runCatching { read(bad) }.exceptionOrNull() is com.azizjon.notes.people.data.PeopleDataException)
            }
    }

    @Test
    fun aFileWithoutTheContactValueKeepsThePhonesOne() {
        // Files written before 2.7 have no "contact": the phone's stays.
        val old = file(person().apply { remove("contact") })
        val merged = PeopleMerge.parse(PeopleMerge.merge(old, file(), old)).person
        assertEquals("dana@example.test", merged.getString("contact"))
    }

    @Test
    fun recordsAnAgentAddsWithoutAnIdAreKeptAndReadAsNew() {
        val base = file(notes = listOf(note(5, "Coffee.", 10)))
        val agentNote = JSONObject().put("note", "Talked at the meetup.").put("date", "2026-11-28")
        val pc = file(notes = listOf(note(5, "Coffee.", 10), agentNote))

        val merged = PeopleMerge.merge(base, base, pc)
        val notes = PeopleMerge.parse(merged).sections.getValue("interactions")
        assertEquals(2, notes.size)
        val zone = ZoneId.of("Asia/Seoul")
        val imported = PeopleMerge.imported(PeopleMerge.parse(merged), now = 99, zone = zone)
        val added = imported.interactions.single { it.note == "Talked at the meetup." }
        assertEquals(0L, added.id)
        assertEquals(LocalDate.of(2026, 11, 28).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), added.occurredAt)
        assertFalse(imported.keepContact)
        assertEquals("dana@example.test", imported.person.contact)
    }

    @Test
    fun aRecordWithoutAnIdThatTheBaseHeldIsNotAddedAgain() {
        // The phone took in an agent's fact (giving it id 9) but its file still held the fact
        // without one when the agent added a second.
        val agentFact = JSONObject().put("text", "Dana Whitfield is moving to Seoul.").put("date", "2026-11-28")
        val secondFact = JSONObject().put("text", "Dana Whitfield speaks Korean.").put("date", "2026-11-29")
        fun facts(vararg records: JSONObject) = PeopleMerge.write(person(), mapOf("facts" to records.toList()), 10)
        val base = facts(agentFact)
        val phone = facts(JSONObject().put("id", 9).put("personId", 12).put("text", "Dana Whitfield is moving to Seoul.").put("lastConfirmedAt", 5).put("createdAt", 5))
        val pc = facts(agentFact, secondFact)

        val merged = PeopleMerge.parse(PeopleMerge.merge(base, phone, pc)).sections.getValue("facts")

        assertEquals(listOf("Dana Whitfield is moving to Seoul.", "Dana Whitfield speaks Korean."), merged.map { it.getString("text") })
        assertEquals(9L, merged.first().getLong("id"))
    }

    @Test
    fun aNewPersonsFileHasEveryIdDropped() {
        val imported = PeopleMerge.imported(PeopleMerge.parse(file(needs = listOf(need(7, "Wants a mentor.")))), 99, ZoneId.of("UTC"), asNew = true)
        assertEquals(0L, imported.person.id)
        assertEquals(listOf(0L), imported.needs.map { it.id })
    }

    @Test
    fun theSyncMergesOnlyPeoplesFiles() {
        val base = file(needs = listOf(need(1, "Needs a bookkeeper.")))
        val phone = file(needs = listOf(need(1, "Needs a bookkeeper."), need(2, "Wants a mentor.")))
        val pc = file(needs = listOf(need(1, "Needs a bookkeeper."), need(3, "Looks for a flat.")))
        val bytes = PeopleMerge.fileMerger.merge("people/dana-whitfield-12.json", base.toByteArray(), phone.toByteArray(), pc.toByteArray())!!
        assertEquals(3, needs(bytes.toString(Charsets.UTF_8)).size)

        assertNull(PeopleMerge.fileMerger.merge("inbox/a.md", null, "a".toByteArray(), "b".toByteArray()))
        // An unreadable side goes to the line merge, which keeps both versions for the user.
        assertNull(PeopleMerge.fileMerger.merge("people/dana-whitfield-12.json", base.toByteArray(), "{oops".toByteArray(), pc.toByteArray()))
    }

    @Test
    fun theSameFileWrittenDifferentlyIsTheSame() {
        val text = file(needs = listOf(need(1, "Needs a bookkeeper.")))
        val reordered = JSONObject(text).toString(2)
        assertTrue(PeopleMerge.sameFile(text, reordered))
        assertFalse(PeopleMerge.sameFile(text, file(needs = listOf(need(1, "Needs a tax adviser.")))))
    }
}
