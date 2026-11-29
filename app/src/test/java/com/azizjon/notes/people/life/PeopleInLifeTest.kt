package com.azizjon.notes.people.life

import com.azizjon.notes.assistant.FolderRepo
import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.MemoryNetworkDao
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.NetworkRepository
import com.azizjon.notes.people.data.PersonEntity
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** People's files as the master copy (Notes 2.7): what changed in them elsewhere comes into People. Made-up people only. */
class PeopleInLifeTest {
    private class Repo(val folder: FolderRepo) : PeopleRepo {
        /** While true, nothing the phone writes lands, as when it is offline. */
        var offline = false
        override fun isCloned() = true
        override suspend fun <T> readTree(block: (NoteFiles) -> T): T = folder.read(block)
        override suspend fun commitEdit(edit: (read: (String) -> String?) -> FileEdit?): Set<String> {
            if (offline) throw IOException("offline")
            return folder.commitEdit(edit)
        }
        override suspend fun isPrivateOnGitHub(): Boolean? = null
    }

    private val dao = MemoryNetworkDao()
    private val repository = NetworkRepository(dao)
    private val folder = FolderRepo.create(mapOf("people/README.md" to "# People\n"))
    private val repo = Repo(folder)
    private val baseDir = Files.createTempDirectory("people-base").toFile()
    private val people = PeopleInLife(repo, repository, PeopleBase(baseDir), ownsFolder = { true }, zone = { ZoneId.of("UTC") })

    private fun seed(): Pair<Long, Long> = runBlocking {
        val dana = dao.insertPerson(PersonEntity(name = "Dana Whitfield", contact = "dana@example.test", createdAt = 1, updatedAt = 1))
        dao.insertInteraction(InteractionEntity(personId = dana, note = "Coffee at the fair.", occurredAt = 10, createdAt = 10))
        dao.insertNeed(NeedEntity(personId = dana, text = "Needs a bookkeeper.", lastConfirmedAt = 10, createdAt = 10))
        val priya = dao.insertPerson(PersonEntity(name = "Priya Raman", createdAt = 1, updatedAt = 1))
        dana to priya
    }

    private fun path(name: String, id: Long) = "people/$name-$id.json"

    /** What an agent on the PC does: changes a file and commits it. */
    private fun pc(path: String, text: String?) {
        val file = File(folder.root, path)
        if (text == null) file.delete() else file.apply { parentFile.mkdirs() }.writeText(text)
    }

    private fun edit(path: String, change: (JSONObject) -> Unit): String {
        val json = JSONObject(folder.text(path)!!)
        change(json)
        return json.toString()
    }

    @Test
    fun theFilesHoldContactValuesAndAPcChangeComesIntoPeople() = runBlocking {
        val (dana, _) = seed()
        people.save()
        val danaPath = path("dana-whitfield", dana)
        assertEquals("dana@example.test", JSONObject(folder.text(danaPath)!!).getJSONObject("person").getString("contact"))

        // An agent changes the need and adds a fact without an id, with a date.
        pc(danaPath, edit(danaPath) { json ->
            json.getJSONArray("needs").getJSONObject(0).put("text", "Needs a bookkeeper by March.")
            json.getJSONArray("facts").put(JSONObject().put("text", "Dana Whitfield is moving to Seoul.").put("date", "2026-11-28"))
        })
        val took = people.takeInChanges()

        assertEquals(listOf("Dana Whitfield"), took.changed)
        assertEquals("Needs a bookkeeper by March.", dao.allNeeds().single().text)
        val fact = dao.allFacts().single()
        assertTrue(fact.id > 0)
        // The phone writes the file back with the new record's id.
        assertEquals(fact.id, JSONObject(folder.text(danaPath)!!).getJSONArray("facts").getJSONObject(0).getLong("id"))
        assertEquals("dana@example.test", dao.person(dana)!!.contact)
        // Taken in once: the next look finds nothing new.
        assertFalse(people.takeInChanges().anything)
    }

    @Test
    fun anAgentsNewPersonGetsAnIdAndAFileNamedAfterIt() = runBlocking {
        seed()
        people.save()
        val jordan = JSONObject().put("format", "notes-people-person").put("version", 1)
            .put("person", JSONObject().put("name", "Jordan Kim").put("location", "Daejeon"))
            .put("interactions", JSONArray().put(JSONObject().put("note", "Met at a made-up meetup.").put("date", "2026-11-28")))
        pc("people/jordan-kim-new.json", jordan.toString())

        val took = people.takeInChanges()

        assertEquals(listOf("Jordan Kim"), took.changed)
        val id = dao.allPeople().single { it.name == "Jordan Kim" }.id
        assertNotNull(folder.text(path("jordan-kim", id)))
        assertNull(folder.text("people/jordan-kim-new.json"))
        assertEquals(1, dao.allInteractions().count { it.personId == id })
        assertFalse(people.takeInChanges().anything)
    }

    @Test
    fun aNewPersonsFileChangedAgainBeforeThePhoneReplacedItChangesTheSamePerson() = runBlocking {
        seed()
        people.save()
        val jordan = JSONObject().put("format", "notes-people-person").put("version", 1)
            .put("person", JSONObject().put("name", "Jordan Kim"))
            .put("interactions", JSONArray().put(JSONObject().put("note", "Met at a made-up meetup.").put("date", "2026-11-28")))
        pc("people/jordan-kim-new.json", jordan.toString())
        // Taken in while what the phone writes back does not land.
        repo.offline = true
        people.takeInChanges()
        repo.offline = false
        // The agent adds a note to the same file meanwhile.
        jordan.getJSONArray("interactions").put(JSONObject().put("note", "Jordan Kim wants a designer.").put("date", "2026-11-29"))
        pc("people/jordan-kim-new.json", jordan.toString())

        people.takeInChanges()

        val jordans = dao.allPeople().filter { it.name == "Jordan Kim" }
        assertEquals(1, jordans.size)
        assertEquals(listOf("Jordan Kim wants a designer.", "Met at a made-up meetup."), dao.allInteractions().filter { it.personId == jordans.single().id }.map { it.note }.sorted())
        assertNull(folder.text("people/jordan-kim-new.json"))
        assertNotNull(folder.text(path("jordan-kim", jordans.single().id)))
        assertFalse(people.takeInChanges().anything)
    }

    @Test
    fun aRecordTakenInIsNotTakenAgainWhenTheFileStillHoldsItWithoutAnId() = runBlocking {
        val (dana, _) = seed()
        people.save()
        val danaPath = path("dana-whitfield", dana)
        pc(danaPath, edit(danaPath) { it.getJSONArray("facts").put(JSONObject().put("text", "Dana Whitfield is moving to Seoul.")) })
        repo.offline = true
        people.takeInChanges()
        repo.offline = false
        pc(danaPath, edit(danaPath) { it.getJSONArray("facts").put(JSONObject().put("text", "Dana Whitfield speaks Korean.")) })

        people.takeInChanges()

        assertEquals(listOf("Dana Whitfield is moving to Seoul.", "Dana Whitfield speaks Korean."), dao.allFacts().map { it.text }.sorted())
        assertTrue(JSONObject(folder.text(danaPath)!!).getJSONArray("facts").let { facts -> (0 until facts.length()).all { facts.getJSONObject(it).getLong("id") > 0 } })
    }

    @Test
    fun aFileRemovedOnThePcRemovesThePerson() = runBlocking {
        val (_, priya) = seed()
        people.save()
        pc(path("priya-raman", priya), null)

        assertEquals(listOf("Priya Raman"), people.takeInChanges().removed)
        assertNull(dao.person(priya))
    }

    @Test
    fun manyFilesRemovedAtOnceAreKeptAndPutBack() = runBlocking {
        seed()
        (1..6).forEach { dao.insertPerson(PersonEntity(name = "Person $it", createdAt = 1, updatedAt = 1)) }
        people.save()
        dao.allPeople().filter { it.name.startsWith("Person") }.forEach { pc(PeopleFiles.pathOf(it), null) }

        val took = people.takeInChanges()

        assertEquals(6, took.held.size)
        assertTrue(took.saveDue)
        assertEquals(8, dao.allPeople().size)
        people.save()
        assertEquals(8, File(folder.root, "people").listFiles { f -> PeopleFiles.isPersonFile("people/${f.name}") }!!.size)
    }

    @Test
    fun anUnreadableFileIsReportedAndThePhonesVersionGoesBack() = runBlocking {
        val (dana, _) = seed()
        people.save()
        val danaPath = path("dana-whitfield", dana)
        val good = folder.text(danaPath)
        pc(danaPath, "{ this is not json")

        val took = people.takeInChanges()

        assertTrue(took.unreadable.single().startsWith("dana-whitfield-$dana.json"))
        assertEquals("Needs a bookkeeper.", dao.allNeeds().single().text)
        people.save()
        assertEquals(good, folder.text(danaPath))
    }

    @Test
    fun whenBothChangedOnePersonBothChangesAreKept() = runBlocking {
        val (dana, _) = seed()
        people.save()
        val danaPath = path("dana-whitfield", dana)
        // The phone changes the need (not saved yet); the PC adds a fact to the same person.
        dao.updateNeed(dao.allNeeds().single().copy(text = "Needs a bookkeeper by March."))
        pc(danaPath, edit(danaPath) { it.getJSONArray("facts").put(JSONObject().put("text", "Dana Whitfield is moving to Seoul.")) })

        people.takeInChanges()

        assertEquals("Needs a bookkeeper by March.", dao.allNeeds().single().text)
        assertEquals(1, dao.allFacts().size)
        people.save()
        val saved = JSONObject(folder.text(danaPath)!!)
        assertEquals("Needs a bookkeeper by March.", saved.getJSONArray("needs").getJSONObject(0).getString("text"))
        assertEquals(1, saved.getJSONArray("facts").length())
    }

    @Test
    fun whereBothChangedOneRecordTheFilesVersionWins() = runBlocking {
        val (dana, _) = seed()
        people.save()
        val danaPath = path("dana-whitfield", dana)
        dao.updateNeed(dao.allNeeds().single().copy(text = "Needs an accountant."))
        pc(danaPath, edit(danaPath) { it.getJSONArray("needs").getJSONObject(0).put("text", "Needs a tax adviser.") })

        people.takeInChanges()

        assertEquals("Needs a tax adviser.", dao.allNeeds().single().text)
    }

    @Test
    fun theFirstLookTakesFilesWrittenBeforeAsWhatThePhoneWroteAndTheSaveAddsContacts() = runBlocking {
        val (dana, _) = seed()
        // Files as 2.6 wrote them: no contact value.
        val old = PeopleFiles.personFile(dao.person(dana)!!.copy(contact = ""), repository.snapshot())
            .let { JSONObject(it).apply { getJSONObject("person").remove("contact") }.toString() }
        pc(path("dana-whitfield", dana), old)

        assertTrue(people.takeInChanges().firstLook)
        assertEquals("dana@example.test", dao.person(dana)!!.contact)
        people.save()
        assertEquals("dana@example.test", JSONObject(folder.text(path("dana-whitfield", dana))!!).getJSONObject("person").getString("contact"))
    }

    @Test
    fun theFirstLookTakesTheFileOfSomeoneDeletedOnThePhoneAsRemoved() = runBlocking {
        val (dana, _) = seed()
        // Files as 2.6 left them: Dana's, and one for a person deleted on the phone before that
        // delete was saved.
        pc(path("dana-whitfield", dana), PeopleFiles.personFile(dao.person(dana)!!, repository.snapshot()))
        pc("people/tomas-reyes-99.json", PeopleFiles.personFile(PersonEntity(id = 99, name = "Tomas Reyes", createdAt = 1, updatedAt = 1), repository.snapshot()))

        assertTrue(people.takeInChanges().firstLook)
        people.save()

        assertNull(dao.allPeople().firstOrNull { it.name == "Tomas Reyes" })
        assertNull(folder.text("people/tomas-reyes-99.json"))
        assertFalse(people.takeInChanges().anything)
    }

    @Test
    fun aReportClearedOnThePcIsClearedHere() = runBlocking {
        seed()
        repository.recordFeedback(AiFeedbackEntity(stage = "agent", label = "wrong_target", userMessage = "Met Dana.", assistantMessage = "Saved.", appVersion = "2.7", createdAt = 40))
        people.save()
        pc(PeopleFiles.REPORTS, edit(PeopleFiles.REPORTS) { it.put("reports", JSONArray()) })

        assertTrue(people.takeInChanges().reportsChanged)
        assertTrue(repository.allFeedback().isEmpty())
    }

    @Test
    fun aPersonRenamedOnThePhoneLeavesOneFile() = runBlocking {
        val (dana, _) = seed()
        people.save()
        dao.updatePerson(dao.person(dana)!!.copy(name = "Dana Whitfield-Kim"))
        people.save()
        assertNull(folder.text(path("dana-whitfield", dana)))
        assertNotNull(folder.text(path("dana-whitfield-kim", dana)))
        assertFalse(people.takeInChanges().anything)
    }
}
