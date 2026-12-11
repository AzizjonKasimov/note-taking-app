package com.azizjon.notes.people.ai

import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.data.memoryPeople
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The people tools' side of keeping in touch (Notes 2.14). Made-up people only. */
class KeepInTouchToolsTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val today = LocalDate.now(zone)
    private val people = memoryPeople()
    private val store = people.first
    private val dao = people.second
    private val tools = PeopleTools(store, clock = { Instant.now() }, zone = { zone })

    private fun millis(day: LocalDate) = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun dana(): Long = runBlocking {
        val id = dao.insertPerson(PersonEntity(name = "Dana Whitfield", createdAt = millis(today.minusDays(200)), updatedAt = 1))
        dao.insertInteraction(InteractionEntity(personId = id, note = "Dana Whitfield is moving to Seoul.", occurredAt = millis(today.minusDays(100)), createdAt = 1))
        dao.publish()
        id
    }

    private fun run(name: String, input: JSONObject, log: AgentTurnLog = AgentTurnLog()) = runBlocking { tools.execute(name, input, log) }

    @Test
    fun getPersonSaysHowOftenTheLastTalkAndTheNextReminder() {
        val id = dana()
        val result = run("get_person", JSONObject().put("person_id", id))
        val keep = JSONObject(result.output).getJSONObject("keep_in_touch")

        assertEquals("every 3 months (everyone's default)", keep.getString("how_often"))
        assertEquals(today.minusDays(100).toString(), keep.getString("last_talk"))
        assertEquals(today.minusDays(10).toString(), keep.getString("next_reminder"))
        assertTrue(keep.getBoolean("due_now"))

        val listed = JSONObject(run("list_people", JSONObject()).output).getJSONArray("people").getJSONObject(0)
        assertEquals(today.minusDays(10).toString(), listed.getString("keep_in_touch_next"))
    }

    @Test
    fun updatePersonSetsHowOftenAndPutsSomeoneOff() {
        val id = dana()
        val log = AgentTurnLog()
        val later = today.plusDays(14).toString()
        val result = run("update_person", JSONObject().put("person_id", id).put("keep_in_touch_days", 30).put("snoozed_until", later), log)

        assertFalse(result.output, result.isError)
        val person = runBlocking { dao.person(id)!! }
        assertEquals(30, person.keepInTouchDays)
        assertEquals(later, person.snoozedUntil)
        assertEquals(listOf("Keep in touch with Dana Whitfield every month", "Put off keeping in touch with Dana Whitfield until $later"), log.saved)

        // Every 3 months is everyone's default, saved as no choice; 0 is never.
        run("update_person", JSONObject().put("person_id", id).put("keep_in_touch_days", 90).put("snoozed_until", ""))
        runBlocking { dao.person(id)!! }.let {
            assertNull(it.keepInTouchDays)
            assertEquals("", it.snoozedUntil)
        }
        val never = AgentTurnLog()
        run("update_person", JSONObject().put("person_id", id).put("keep_in_touch_days", 0), never)
        assertEquals(listOf("No more keep-in-touch reminders about Dana Whitfield"), never.saved)
    }

    @Test
    fun badValuesAreRefusedAndChangeNothing() {
        val id = dana()
        assertTrue(run("update_person", JSONObject().put("person_id", id).put("keep_in_touch_days", -5)).isError)
        assertTrue(run("update_person", JSONObject().put("person_id", id).put("snoozed_until", "next week")).isError)
        runBlocking { dao.person(id)!! }.let {
            assertNull(it.keepInTouchDays)
            assertEquals("", it.snoozedUntil)
        }
    }
}
