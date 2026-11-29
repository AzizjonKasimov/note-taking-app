package com.azizjon.notes.people.life

import com.azizjon.notes.assistant.FolderRepo
import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.people.checkin.CheckinEntity
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.FactEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.MemoryNetworkDao
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.NetworkRepository
import com.azizjon.notes.people.data.PersonDraft
import com.azizjon.notes.people.data.PersonEntity
import java.io.File
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.PersonIdent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** People kept only in their files (Notes 2.8): what a change writes, and what a look after a sync takes in. Made-up people only. */
class PeopleStoreTest {
    private class Repo(val folder: FolderRepo) : PeopleRepo {
        /** While true, nothing the phone writes lands, as when the disk refuses it. */
        var failing = false
        override fun isCloned() = true
        override suspend fun <T> readTree(block: (NoteFiles) -> T): T = folder.read(block)
        override suspend fun commitEdit(edit: (read: (String) -> String?) -> FileEdit?): Set<String> {
            if (failing) throw IOException("the disk is full")
            return folder.commitEdit(edit)
        }
        override suspend fun isPrivateOnGitHub(): Boolean? = null
    }

    private class Local : PeopleLocal {
        override var idMarks: Map<String, Long> = emptyMap()
        override var privateAnswer: PrivateAnswer? = null
        override var lastSavedAt: Long = 0L
        override var movedOffDatabase: Boolean = false
    }

    private val folder = FolderRepo.create(mapOf("people/README.md" to "# People\n"))
    private val repo = Repo(folder)
    private val local = Local()
    private var owns = true

    private fun store(legacy: LegacyPeople? = null, checkins: MutableList<CheckinEntity> = mutableListOf()) =
        PeopleStore(repo, local, ownsFolder = { owns }, zone = { ZoneId.of("UTC") }, legacy = legacy, legacyCheckins = { checkins += it })

    private val people = store()
    private val repository = NetworkRepository(people.dao, people)

    /** What a sync brings in from the PC: the file as an agent changed it there, committed. */
    private fun pc(path: String, text: String?) {
        val file = File(folder.root, path)
        if (text == null) file.delete() else file.apply { parentFile.mkdirs() }.writeText(text)
        Git.open(folder.root).use { git ->
            git.add().addFilepattern(".").call()
            git.add().addFilepattern(".").setUpdate(true).call()
            val who = PersonIdent("PC", "pc@example.invalid")
            git.commit().setAuthor(who).setCommitter(who).setMessage("PC").call()
        }
    }

    private fun sync(change: () -> Unit) = runBlocking { people.aroundSync { change() } }

    private fun edit(path: String, change: (JSONObject) -> Unit): String {
        val json = JSONObject(folder.text(path)!!)
        change(json)
        return json.toString()
    }

    private fun path(name: String, id: Long) = "people/$name-$id.json"

    private suspend fun dana(): Long = repository.savePerson(PersonDraft(name = "Dana Whitfield", contact = "dana@example.test", location = "Berlin"))

    @Test
    fun aChangeIsInThePersonsFileAndCommittedWhenItReturns() = runBlocking {
        val id = dana()
        repository.addNeed(id, "Dana Whitfield needs a bookkeeper.")

        val file = JSONObject(folder.text(path("dana-whitfield", id))!!)
        assertEquals("dana@example.test", file.getJSONObject("person").getString("contact"))
        assertEquals("Dana Whitfield needs a bookkeeper.", file.getJSONArray("needs").getJSONObject(0).getString("text"))
        assertEquals(listOf("People: Dana Whitfield", "People: Dana Whitfield"), folder.log().take(2))
        assertTrue(folder.uncommitted().isEmpty())
    }

    @Test
    fun anotherStartReadsThePeopleFromTheirFiles() = runBlocking {
        val id = dana()
        repository.addInteraction(id, "Coffee at the made-up fair.", occurredAt = 10)
        val commits = folder.log().size

        val again = store()
        val snapshot = NetworkRepository(again.dao, again).snapshot()

        assertEquals(listOf("Dana Whitfield"), snapshot.people.map { it.name })
        assertEquals("dana@example.test", snapshot.people.single().contact)
        assertEquals(listOf("Coffee at the made-up fair."), snapshot.interactions.map { it.note })
        assertEquals("reading them writes nothing", commits, folder.log().size)
    }

    @Test
    fun aRenameMovesTheFileAndADeleteRemovesIt() = runBlocking {
        val id = dana()
        repository.savePerson(PersonDraft(id = id, name = "Dana Whitfield-Kim", contact = "dana@example.test"))
        assertNull(folder.text(path("dana-whitfield", id)))
        assertNotNull(folder.text(path("dana-whitfield-kim", id)))
        assertEquals("People: Dana Whitfield-Kim", folder.log().first())

        repository.deletePerson(people.dao.person(id)!!)
        assertNull(folder.text(path("dana-whitfield-kim", id)))
        assertEquals("People: removed dana-whitfield-kim-$id", folder.log().first())
    }

    @Test
    fun aChangeThatCannotBeWrittenIsTakenBack() = runBlocking {
        val id = dana()
        repo.failing = true

        assertThrows(PeopleSaveException::class.java) { runBlocking { repository.addNeed(id, "Dana Whitfield needs a bookkeeper.") } }

        assertTrue(people.dao.allNeeds().isEmpty())
        assertTrue(people.status.value.error!!.contains("the disk is full"))
        repo.failing = false
        repository.addNeed(id, "Dana Whitfield needs a bookkeeper.")
        assertEquals(1, JSONObject(folder.text(path("dana-whitfield", id))!!).getJSONArray("needs").length())
    }

    @Test
    fun aPcEditComesInAfterASyncWithIdsForItsNewRecords() = runBlocking {
        val id = dana()
        repository.addNeed(id, "Dana Whitfield needs a bookkeeper.")
        val danaPath = path("dana-whitfield", id)

        sync {
            pc(danaPath, edit(danaPath) { json ->
                json.getJSONArray("needs").getJSONObject(0).put("text", "Dana Whitfield needs a bookkeeper by March.")
                json.getJSONArray("facts").put(JSONObject().put("text", "Dana Whitfield is moving to Seoul.").put("date", "2026-11-28"))
            })
        }

        assertEquals("Dana Whitfield needs a bookkeeper by March.", people.dao.allNeeds().single().text)
        val fact = people.dao.allFacts().single()
        assertTrue(fact.id > 0)
        assertEquals(java.time.LocalDate.of(2026, 11, 28).atTime(12, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli(), fact.lastConfirmedAt)
        assertEquals(fact.id, JSONObject(folder.text(danaPath)!!).getJSONArray("facts").getJSONObject(0).getLong("id"))
        assertEquals("People: Dana Whitfield (taken in from elsewhere)", folder.log().first())
        assertEquals("Took in changes to Dana Whitfield", people.status.value.lastTakeIn)
        // The next look finds nothing new.
        val commits = folder.log().size
        sync { }
        assertEquals(commits, folder.log().size)
    }

    @Test
    fun aChangeToAFileASyncChangedMeanwhileIsMadeAgainOnWhatTheFileSaysNow() = runBlocking {
        val id = dana()
        val danaPath = path("dana-whitfield", id)
        // A sync has put the PC's change in place, and People has not read it yet.
        pc(danaPath, edit(danaPath) { it.getJSONObject("person").put("location", "Seoul") })

        repository.addFact(id, "Dana Whitfield speaks Korean.")

        val file = JSONObject(folder.text(danaPath)!!)
        assertEquals("Seoul", file.getJSONObject("person").getString("location"))
        assertEquals("Dana Whitfield speaks Korean.", file.getJSONArray("facts").getJSONObject(0).getString("text"))
        assertEquals("Seoul", people.dao.person(id)!!.location)
    }

    @Test
    fun anAgentsNewPersonGetsAnIdAndAFileNamedAfterIt() = runBlocking {
        dana()
        val jordan = JSONObject().put("format", "notes-people-person").put("version", 1)
            .put("person", JSONObject().put("name", "Jordan Kim").put("location", "Daejeon"))
            .put("interactions", JSONArray().put(JSONObject().put("note", "Met at a made-up meetup.").put("date", "2026-11-28").put("origin", "assistant")))

        sync { pc("people/jordan-kim-new.json", jordan.toString()) }

        val id = people.dao.allPeople().single { it.name == "Jordan Kim" }.id
        assertNotNull(folder.text(path("jordan-kim", id)))
        assertNull(folder.text("people/jordan-kim-new.json"))
        assertEquals(InteractionEntity.ORIGIN_ASSISTANT, people.dao.allInteractions().single { it.personId == id }.origin)
        assertEquals("People: Jordan Kim (taken in from elsewhere)", folder.log().first())
    }

    @Test
    fun aNewPersonsFileChangedAgainBeforeItWasReplacedChangesTheSamePerson() = runBlocking {
        dana()
        val jordan = JSONObject().put("format", "notes-people-person").put("version", 1)
            .put("person", JSONObject().put("name", "Jordan Kim"))
            .put("interactions", JSONArray().put(JSONObject().put("note", "Met at a made-up meetup.").put("date", "2026-11-28")))
        // Taken in while the phone cannot write its own file for them.
        repo.failing = true
        sync { pc("people/jordan-kim-new.json", jordan.toString()) }
        repo.failing = false
        assertNotNull(folder.text("people/jordan-kim-new.json"))

        jordan.getJSONArray("interactions").put(JSONObject().put("note", "Jordan Kim wants a designer.").put("date", "2026-11-29"))
        sync { pc("people/jordan-kim-new.json", jordan.toString()) }

        val jordans = people.dao.allPeople().filter { it.name == "Jordan Kim" }
        assertEquals(1, jordans.size)
        assertEquals(listOf("Jordan Kim wants a designer.", "Met at a made-up meetup."), people.dao.allInteractions().filter { it.personId == jordans.single().id }.map { it.note }.sorted())
        assertNull(folder.text("people/jordan-kim-new.json"))
        assertNotNull(folder.text(path("jordan-kim", jordans.single().id)))
    }

    @Test
    fun aFileRemovedElsewhereRemovesThePersonButManyAtOnceComeBack() = runBlocking {
        val dana = dana()
        val others = (1..6).map { repository.savePerson(PersonDraft(name = "Person $it")) }

        sync { pc(path("dana-whitfield", dana), null) }
        assertNull(people.dao.person(dana))
        assertEquals("Removed Dana Whitfield", people.status.value.lastTakeIn)

        sync { others.forEachIndexed { i, id -> pc(path("person-${i + 1}", id), null) } }
        assertEquals(6, people.dao.allPeople().size)
        assertEquals(6, File(folder.root, "people").listFiles { f -> f.name.startsWith("person-") }!!.size)
        assertTrue(people.status.value.lastTakeIn!!.startsWith("Kept 6 people"))
    }

    @Test
    fun anUnreadableFileIsReportedAndThePhonesVersionGoesBack() = runBlocking {
        val id = dana()
        val danaPath = path("dana-whitfield", id)
        val good = folder.text(danaPath)

        sync { pc(danaPath, "{ this is not json") }

        assertTrue(people.status.value.lastTakeIn!!.contains("not read dana-whitfield-$id.json"))
        assertEquals("Dana Whitfield", people.dao.person(id)!!.name)
        assertEquals(good, folder.text(danaPath))
    }

    @Test
    fun aRenameHereAndAChangeOnThePcToTheOldFileMergeIntoOne() = runBlocking {
        val id = dana()
        val oldPath = path("dana-whitfield", id)
        val pcVersion = edit(oldPath) { it.getJSONObject("person").put("location", "Seoul") }
        repository.savePerson(PersonDraft(id = id, name = "Dana Whitfield-Kim", contact = "dana@example.test", location = "Berlin"))

        // The sync keeps the PC's changed old file beside the phone's renamed one.
        sync { pc(oldPath, pcVersion) }

        val person = people.dao.person(id)!!
        assertEquals("Dana Whitfield-Kim", person.name)
        assertEquals("Seoul", person.location)
        assertNull(folder.text(oldPath))
        assertEquals("Seoul", JSONObject(folder.text(path("dana-whitfield-kim", id))!!).getJSONObject("person").getString("location"))
    }

    @Test
    fun theReportsComeAndGoWithTheirFile() = runBlocking {
        repository.recordFeedback(AiFeedbackEntity(stage = "agent", label = "wrong_target", userMessage = "Met Dana.", assistantMessage = "Saved.", appVersion = "2.8", createdAt = 40))
        assertEquals(1, JSONObject(folder.text(PeopleFiles.REPORTS)!!).getJSONArray("reports").length())

        sync { pc(PeopleFiles.REPORTS, edit(PeopleFiles.REPORTS) { it.put("reports", JSONArray()) }) }

        assertTrue(repository.allFeedback().isEmpty())
        assertEquals("Took in changes to the reports", people.status.value.lastTakeIn)
    }

    @Test
    fun aTestBuildThatDoesNotOwnTheFolderKeepsItsChangesInMemory() = runBlocking {
        val id = dana()
        val commits = folder.log().size
        owns = false
        people.reload()

        repository.addNeed(id, "Dana Whitfield needs a bookkeeper.")

        assertEquals(1, people.dao.allNeeds().size)
        assertEquals(commits, folder.log().size)
        assertEquals(0, JSONObject(folder.text(path("dana-whitfield", id))!!).getJSONArray("needs").length())
    }

    @Test
    fun anIdIsNeverGivenTwiceAfterAnotherStart() = runBlocking {
        val first = dana()
        repository.deletePerson(people.dao.person(first)!!)

        val again = store()
        val next = NetworkRepository(again.dao, again).savePerson(PersonDraft(name = "Priya Raman"))

        assertTrue(next > first)
    }

    @Test
    fun nothingIsWrittenOnceGitHubSaysTheRepoIsPublic() = runBlocking {
        val id = dana()
        local.privateAnswer = PrivateAnswer(isPrivate = false, at = System.currentTimeMillis())

        val failure = assertThrows(PeopleSaveException::class.java) { runBlocking { repository.addNeed(id, "Dana Whitfield needs a bookkeeper.") } }

        assertEquals(PeopleStore.PUBLIC, failure.message)
        assertTrue(people.dao.allNeeds().isEmpty())
    }

    @Test
    fun theOldDatabaseIsReadOnceItsUnsavedChangeWrittenAndItsCheckinsHandedOn() = runBlocking {
        // Files as 2.7 left them: Dana, and Priya, whom 2.7 had deleted without saving that yet.
        val before = MemoryNetworkDao()
        val dana = before.insertPerson(PersonEntity(name = "Dana Whitfield", createdAt = 1, updatedAt = 1))
        val priya = before.insertPerson(PersonEntity(name = "Priya Raman", createdAt = 1, updatedAt = 1))
        val written = mapOf(
            dana to PeopleFiles.personFile(before.person(dana)!!, before.recordsOf(dana)),
            priya to PeopleFiles.personFile(before.person(priya)!!, before.recordsOf(priya)),
        )
        pc(path("dana-whitfield", dana), written.getValue(dana))
        pc(path("priya-raman", priya), written.getValue(priya))
        // The database: a need on Dana not saved yet, Priya gone, a check-in answer.
        before.insertNeed(NeedEntity(personId = dana, text = "Dana Whitfield needs a bookkeeper.", lastConfirmedAt = 5, createdAt = 5))
        before.deletePersonById(priya)
        val checkin = CheckinEntity("contact:abc", CheckinEntity.SOURCE_CONTACTS, "Dana W", 1, 1, CheckinEntity.STATUS_NEVER, 1)
        var deleted = false
        val legacy = object : LegacyPeople {
            override fun exists() = !deleted
            override fun read() = LegacyPeople.Contents(
                snapshot = runBlocking { NetworkRepository(before).snapshot() },
                feedback = emptyList(),
                checkins = listOf(checkin),
                idMarks = mapOf("people" to 40L),
                base = { written[it] },
                baseReports = null,
            )
            override fun delete() {
                deleted = true
            }
        }
        val handed = mutableListOf<CheckinEntity>()

        val moved = store(legacy, handed)
        val snapshot = NetworkRepository(moved.dao, moved).snapshot()

        assertEquals(listOf("Dana Whitfield"), snapshot.people.map { it.name })
        assertEquals("Dana Whitfield needs a bookkeeper.", snapshot.needs.single().text)
        assertEquals(1, JSONObject(folder.text(path("dana-whitfield", dana))!!).getJSONArray("needs").length())
        assertNull(folder.text(path("priya-raman", priya)))
        assertEquals(listOf(checkin), handed)
        assertTrue(deleted && local.movedOffDatabase)
        // Ids carry on from the highest the database gave out.
        assertTrue(NetworkRepository(moved.dao, moved).savePerson(PersonDraft(name = "Jordan Kim")) > 40)
    }

    @Test
    fun theMoveOffTheDatabaseKeepsTheSideThatChangedSince2Point7LastWrote() {
        fun file(location: String, needs: List<String> = emptyList()) = MemoryNetworkDao().let { dao ->
            runBlocking {
                val id = dao.insertPerson(PersonEntity(id = 12, name = "Dana Whitfield", location = location, createdAt = 1, updatedAt = 1))
                needs.forEachIndexed { i, text -> dao.insertNeed(NeedEntity(id = i + 1L, personId = id, text = text, lastConfirmedAt = 5, createdAt = 5)) }
                PeopleFiles.personFile(dao.person(id)!!, dao.recordsOf(id))
            }
        }
        val base = file("Berlin")
        assertEquals(LegacyMerge.Decision.KeepFile, LegacyMerge.decide(base, base, base))
        assertEquals(LegacyMerge.Decision.Take(file("Seoul")), LegacyMerge.decide(file("Seoul"), base, base))
        assertEquals(LegacyMerge.Decision.KeepFile, LegacyMerge.decide(base, file("Seoul"), base))
        val both = LegacyMerge.decide(file("Seoul"), file("Berlin", listOf("Needs a bookkeeper.")), base) as LegacyMerge.Decision.Take
        assertTrue(both.text.contains("Seoul") && both.text.contains("Needs a bookkeeper."))
        // Deleted on the phone and not saved yet; added on the phone and not saved yet; removed elsewhere.
        assertEquals(LegacyMerge.Decision.Remove, LegacyMerge.decide(null, base, base))
        assertEquals(LegacyMerge.Decision.Take(base), LegacyMerge.decide(base, null, null))
        assertEquals(LegacyMerge.Decision.KeepFile, LegacyMerge.decide(base, null, base))
        // A file the database never had, and 2.7 never wrote: new from elsewhere.
        assertEquals(LegacyMerge.Decision.KeepFile, LegacyMerge.decide(null, base, null))
        assertFalse(LegacyMerge.decide(base, file("Seoul"), null) is LegacyMerge.Decision.Take)
    }

    @Test
    fun observersSeeAWholeChangeOnceItIsWritten() = runBlocking {
        val id = dana()
        repository.addFact(id, "Dana Whitfield is moving to Seoul.")
        val facts: List<FactEntity> = people.dao.observeFacts().first()
        assertEquals(listOf("Dana Whitfield is moving to Seoul."), facts.map { it.text })
    }
}
