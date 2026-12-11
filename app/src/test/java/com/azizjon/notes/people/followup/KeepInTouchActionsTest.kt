package com.azizjon.notes.people.followup

import com.azizjon.notes.people.data.MemoryNetworkDao
import com.azizjon.notes.people.data.MemoryTransactions
import com.azizjon.notes.people.data.NetworkRepository
import com.azizjon.notes.people.data.PersonEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Done, its Undo, Later, and how often, on People's records (Notes 2.14). Made-up people only. */
class KeepInTouchActionsTest {
    private val dao = MemoryNetworkDao()
    private val repository = NetworkRepository(dao, MemoryTransactions(dao))

    private fun dana(later: String = ""): Long = runBlocking {
        dao.insertPerson(PersonEntity(name = "Dana Whitfield", createdAt = 1, updatedAt = 1, snoozedUntil = later))
    }

    @Test
    fun doneSavesANoteThatStartsTheCountAgainAndEndsALater() = runBlocking<Unit> {
        val id = dana(later = "2026-12-18")
        val done = repository.reachedOut(id, now = 5_000)

        val note = dao.interaction(done.noteId)!!
        assertEquals("Reached out to Dana Whitfield.", note.note)
        assertEquals(5_000L, note.occurredAt)
        assertEquals("", dao.person(id)!!.snoozedUntil)

        repository.undoReachedOut(id, done)
        assertNull(dao.interaction(done.noteId))
        assertEquals("2026-12-18", dao.person(id)!!.snoozedUntil)
    }

    @Test
    fun undoLeavesANoteThatWasChangedSince() = runBlocking<Unit> {
        val id = dana()
        val done = repository.reachedOut(id, now = 5_000)
        dao.updateInteraction(dao.interaction(done.noteId)!!.copy(note = "Reached out to Dana Whitfield about the fair."))

        repository.undoReachedOut(id, done)
        assertEquals("Reached out to Dana Whitfield about the fair.", dao.interaction(done.noteId)!!.note)
    }

    @Test
    fun howOftenAndLaterAreSavedOnThePerson() = runBlocking<Unit> {
        val id = dana()
        repository.setKeepInTouch(id, 30)
        assertEquals(30, dao.person(id)!!.keepInTouchDays)
        repository.setKeepInTouch(id, 0)
        assertEquals(0, dao.person(id)!!.keepInTouchDays)
        repository.setKeepInTouch(id, null)
        assertNull(dao.person(id)!!.keepInTouchDays)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.setKeepInTouch(id, -3) } }

        repository.putOff(id, "2026-12-18")
        assertEquals("2026-12-18", dao.person(id)!!.snoozedUntil)
        repository.putOff(id, "")
        assertEquals("", dao.person(id)!!.snoozedUntil)
    }

    @Test
    fun editingAPersonKeepsTheirRhythm() = runBlocking<Unit> {
        val id = dana()
        repository.setKeepInTouch(id, 60)
        repository.putOff(id, "2026-12-18")
        repository.savePerson(com.azizjon.notes.people.data.PersonDraft(id = id, name = "Dana Whitfield-Kim"))
        val person = dao.person(id)!!
        assertTrue(person.name == "Dana Whitfield-Kim" && person.keepInTouchDays == 60 && person.snoozedUntil == "2026-12-18")
    }
}
