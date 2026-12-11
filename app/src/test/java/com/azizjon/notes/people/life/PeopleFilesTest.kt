package com.azizjon.notes.people.life

import com.azizjon.notes.people.data.AffiliationEntity
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.CapabilityEntity
import com.azizjon.notes.people.data.FactEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PeopleDataException
import com.azizjon.notes.people.data.PeoplePayload
import com.azizjon.notes.people.data.PersonEntity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up people only. */
class PeopleFilesTest {
    private val dana = PersonEntity(
        id = 12, name = "Dana Whitfield", location = "Berlin", contact = "dana@example.test",
        relationship = "Met at a design fair", createdAt = 1_000, updatedAt = 2_000, aliases = "Dana W",
    )
    private val minsu = PersonEntity(id = 7, name = "김민수 (Lumen CTO)", createdAt = 3_000, updatedAt = 4_000)
    private val payload = PeoplePayload(
        NetworkSnapshot(
            people = listOf(dana, minsu),
            interactions = listOf(
                InteractionEntity(id = 1, personId = 12, note = "Older talk.", occurredAt = 10, createdAt = 10),
                InteractionEntity(id = 2, personId = 12, note = "Newer talk.", occurredAt = 20, createdAt = 20, origin = InteractionEntity.ORIGIN_ASSISTANT),
                InteractionEntity(id = 3, personId = 7, note = "Coffee.", occurredAt = 30, createdAt = 30),
            ),
            needs = listOf(NeedEntity(id = 4, personId = 12, text = "Needs a bookkeeper.", lastConfirmedAt = 20, createdAt = 20, sourceInteractionId = 2)),
            capabilities = listOf(CapabilityEntity(id = 5, personId = 7, text = "Knows seed investors.", lastConfirmedAt = 30, createdAt = 30)),
            affiliations = listOf(AffiliationEntity(id = 6, personId = 12, organization = "Lumen Labs", role = "Advisor", current = true, lastConfirmedAt = 20, createdAt = 20)),
            facts = listOf(FactEntity(id = 8, personId = 7, text = "Volunteers at a shelter.", lastConfirmedAt = 30, createdAt = 30)),
        ),
        feedback = listOf(AiFeedbackEntity(id = 9, stage = "agent", label = "wrong_target", userMessage = "Met Dana.", assistantMessage = "Saved.", appVersion = "2.5", createdAt = 40)),
    )

    @Test
    fun eachPersonGetsAFileNamedAfterThemAndTheReportsGetTheirs() {
        assertEquals(
            listOf("people/김민수-lumen-cto-7.json", "people/dana-whitfield-12.json", "people/reports.json"),
            PeopleFiles.files(payload).keys.toList(),
        )
        assertEquals("person-3.json", PeopleFiles.fileName(PersonEntity(id = 3, name = "🙂", createdAt = 1, updatedAt = 1)))
    }

    @Test
    fun everythingComesBackContactValuesToo() {
        val back = PeopleFiles.read(PeopleFiles.files(payload))

        // From 2.7 the files are People's master copy, so they hold contact values too.
        assertEquals(payload.snapshot.people.sortedBy { it.id }, back.snapshot.people)
        assertEquals(payload.snapshot.interactions.sortedBy { it.id }, back.snapshot.interactions.sortedBy { it.id })
        assertEquals(payload.snapshot.needs, back.snapshot.needs)
        assertEquals(payload.snapshot.capabilities, back.snapshot.capabilities)
        assertEquals(payload.snapshot.affiliations, back.snapshot.affiliations)
        assertEquals(payload.snapshot.facts, back.snapshot.facts)
        assertEquals(payload.feedback, back.feedback)
    }

    @Test
    fun theContactValueIsWrittenAndEachRecordIsOneLine() {
        val dana = PeopleFiles.files(payload).getValue("people/dana-whitfield-12.json")

        assertEquals("dana@example.test", JSONObject(dana).getJSONObject("person").getString("contact"))
        // One line per record: a change to one note changes one line, so git keeps a small change.
        assertTrue(dana.lines().any { it.startsWith("{\"id\":2") || it.contains("\"note\":\"Newer talk.\"") })
        // Newest note first, as a reader wants them.
        assertTrue(dana.indexOf("Newer talk.") < dana.indexOf("Older talk."))
    }

    @Test
    fun keepInTouchFieldsAreWrittenOnlyWhenSet() {
        // A person on the defaults keeps the file they had before 2.14, so the update rewrites nobody.
        val plain = JSONObject(PeopleFiles.files(payload).getValue("people/dana-whitfield-12.json")).getJSONObject("person")
        assertFalse(plain.has("keepInTouchDays"))
        assertFalse(plain.has("snoozedUntil"))

        val set = payload.copy(
            snapshot = payload.snapshot.copy(people = listOf(dana.copy(keepInTouchDays = 30, snoozedUntil = "2026-12-18"), minsu.copy(keepInTouchDays = 0))),
        )
        val back = PeopleFiles.read(PeopleFiles.files(set)).snapshot.people.associateBy { it.id }
        assertEquals(30, back.getValue(12).keepInTouchDays)
        assertEquals("2026-12-18", back.getValue(12).snoozedUntil)
        assertEquals(0, back.getValue(7).keepInTouchDays)
        assertEquals("", back.getValue(7).snoozedUntil)
    }

    @Test
    fun theSameRecordsWriteTheSameFiles() {
        // Saving again after no change must change nothing, or every save would commit every person.
        assertEquals(PeopleFiles.files(payload), PeopleFiles.files(payload.copy()))
    }

    @Test
    fun onlyPeoplesOwnFilesCount() {
        assertTrue(PeopleFiles.isPersonFile("people/dana-whitfield-12.json"))
        assertFalse(PeopleFiles.isPersonFile("people/reports.json"))
        assertFalse(PeopleFiles.isPersonFile("people/drafts/20261128T201530Z-1a2b3c4d.txt"))
        assertFalse(PeopleFiles.isPersonFile("people/README.md"))
        assertFalse(PeopleFiles.isPersonFile("inbox/dana.json"))
    }

    @Test
    fun brokenOrForeignFilesAreRefusedBeforeAnythingIsWritten() {
        val files = PeopleFiles.files(payload)
        // A record pointing at a note that is not there.
        val broken = files + ("people/dana-whitfield-12.json" to files.getValue("people/dana-whitfield-12.json").replace("\"sourceInteractionId\":2", "\"sourceInteractionId\":99"))
        assertThrows(PeopleDataException::class.java) { PeopleFiles.read(broken) }
        assertThrows(PeopleDataException::class.java) { PeopleFiles.read(mapOf("people/x-1.json" to "not json")) }
        assertThrows(PeopleDataException::class.java) { PeopleFiles.read(mapOf("people/x-1.json" to """{"format":"something-else","version":1}""")) }
    }

    @Test
    fun theCommitSaysWhoseFilesChanged() {
        val names = mapOf("people/dana-whitfield-12.json" to "Dana Whitfield", "people/priya-raman-3.json" to "Priya Raman")
        assertEquals(
            "People: Dana Whitfield, Priya Raman",
            PeopleStore.commitMessage(mapOf("people/dana-whitfield-12.json" to "x", "people/priya-raman-3.json" to "y"), names),
        )
        assertEquals(
            "People: reports, removed tomas-reyes-4",
            PeopleStore.commitMessage(mapOf("people/tomas-reyes-4.json" to null, "people/reports.json" to "z"), names),
        )
        val many = (1..5).associate { "people/p-$it.json" to "x" }
        assertEquals("People: p-1, p-2, p-3, and 2 more", PeopleStore.commitMessage(many, emptyMap()))
        // A rename and an agent's new person, now under their own names: neither is a removal.
        assertEquals(
            "People: Dana Whitfield-Kim, Jordan Kim",
            PeopleStore.commitMessage(
                mapOf(
                    "people/dana-whitfield-12.json" to null, "people/dana-whitfield-kim-12.json" to "x",
                    "people/jordan-kim-new.json" to null, "people/jordan-kim-13.json" to "y",
                ),
                mapOf("people/dana-whitfield-kim-12.json" to "Dana Whitfield-Kim", "people/jordan-kim-13.json" to "Jordan Kim"),
            ),
        )
    }

    @Test
    fun aFilesIdIsTheNumberAtTheEndOfItsName() {
        assertEquals(12L, PeopleFiles.idOf("people/dana-whitfield-12.json"))
        assertEquals(7L, PeopleFiles.idOf("people/person-7.json"))
        assertEquals(null, PeopleFiles.idOf("people/notes.json"))
        assertEquals(null, PeopleFiles.idOf("people/jordan-kim-new.json"))
    }

    @Test
    fun aDraftsNameSaysWhenItWasQueued() {
        assertEquals(1_764_360_930_000L, PeopleDrafts.queuedAt("20251128T201530Z-1a2b3c4d"))
        assertEquals(null, PeopleDrafts.queuedAt("not-a-time"))
    }
}
