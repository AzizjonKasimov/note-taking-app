package com.azizjon.notes.assistant

import com.azizjon.notes.people.ai.ActionState
import com.azizjon.notes.people.ai.PeopleTools
import com.azizjon.notes.people.ai.PendingAction
import com.azizjon.notes.people.ai.carryOut
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.AssistantStore
import com.azizjon.notes.people.data.MemoryNetworkDao
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.data.RowChange
import com.azizjon.notes.people.data.memoryPeople
import com.azizjon.notes.people.feedback.AiFeedbackLabel
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one assistant's conversation (Notes 2.6): People's changes, their Undo, the cards, reports, and the permission. */
class AssistantSessionTest {
    private val clock = { ZonedDateTime.of(2026, 11, 29, 14, 5, 0, 0, ZoneId.of("Asia/Seoul")) }

    private class People(val store: AssistantStore) : PeopleActions {
        var changing = 0
        var changed = 0
        val reports = mutableListOf<AiFeedbackEntity>()
        override fun changing() {
            changing++
        }
        override fun changed() {
            changed++
        }
        override suspend fun undo(rows: List<RowChange>) {
            store.undo(rows, 0L)
        }
        override suspend fun carryOut(action: PendingAction): String = action.carryOut(store)
        override suspend fun report(feedback: AiFeedbackEntity) {
            reports += feedback
        }
    }

    private class Consent(initial: Boolean) : AssistantConsent {
        private val state = MutableStateFlow(initial)
        override val allowed: StateFlow<Boolean> = state
        override fun set(allowed: Boolean) {
            state.value = allowed
        }
    }

    private suspend fun dana(dao: MemoryNetworkDao) = dao.insertPerson(PersonEntity(name = "Dana Whitfield", createdAt = 1L, updatedAt = 1L))

    private fun CoroutineScope.session(
        gateway: AgentGateway,
        store: AssistantStore,
        people: People,
        consent: AssistantConsent? = null,
    ): AssistantSession {
        val repo = FolderRepo.create(mapOf("ideas/projects.md" to "# Project ideas\n"))
        val assistant = Assistant(gateway, AssistantTools(repo), repo, people = PeopleTools(store, beforeWrite = people::changing), clock = clock)
        return AssistantSession(this, assistant, repo, people = people, consent = consent)
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) yield() }

    private fun AssistantSession.last() = exchanges.value.last()

    @Test
    fun aReplysPeopleChangesUndoTogetherAndTheFolderIsSavedAfter() = runBlocking {
        val (store, dao) = memoryPeople()
        val id = dana(dao)
        val people = People(store)
        val gateway = ScriptedGateway(
            listOf(
                "add_note" to JSONObject().put("person_id", id).put("text", "Dana joined Lumen Labs as an advisor.")
                    .put("records", JSONArray().put(JSONObject().put("kind", "position").put("organization", "Lumen Labs").put("role", "Advisor"))),
            ),
            reply = "Saved on Dana that she joined Lumen Labs.",
        )
        val session = session(gateway, store, people)
        assertEquals(AssistantSession.SendResult.SENT, session.send("Dana joined Lumen Labs as an advisor"))
        until { session.last().status == AssistantSession.Status.Done }

        val result = session.last().people
        assertTrue(result.saved.isNotEmpty() && result.canUndo)
        assertTrue(people.changed >= 1)
        assertEquals(1, dao.allAffiliations().size)

        session.undoPeople(session.last().id)
        until { session.last().people.undo == AssistantSession.UndoState.UNDONE }
        assertTrue(dao.allAffiliations().isEmpty() && dao.allInteractions().isEmpty())
        assertTrue(people.changed >= 2)
    }

    @Test
    fun aDeleteWaitsForTheUserAndHappensOnlyOnConfirm() = runBlocking {
        val (store, dao) = memoryPeople()
        val id = dana(dao)
        val people = People(store)
        val gateway = ScriptedGateway(listOf("delete_person" to JSONObject().put("person_id", id)), reply = "Deleting Dana is waiting for you.")
        val session = session(gateway, store, people)
        session.send("Delete Dana Whitfield")
        until { session.last().status == AssistantSession.Status.Done }

        val pending = session.last().people.pending.single()
        assertEquals(ActionState.PENDING, pending.state)
        assertNotNull("Nothing is deleted before the user confirms", dao.person(id))

        session.confirm(session.last().id, pending.action.id)
        until { session.last().people.pending.single().state == ActionState.DONE }
        assertNull(dao.person(id))
        assertEquals("Deleted Dana Whitfield.", session.last().people.pending.single().outcome)
    }

    @Test
    fun keepingADeleteLeavesThePersonAlone() = runBlocking {
        val (store, dao) = memoryPeople()
        val id = dana(dao)
        val gateway = ScriptedGateway(listOf("delete_person" to JSONObject().put("person_id", id)), reply = "Waiting for you.")
        val session = session(gateway, store, People(store))
        session.send("Delete Dana")
        until { session.last().status == AssistantSession.Status.Done }
        val pending = session.last().people.pending.single()
        session.keep(session.last().id, pending.action.id)
        assertEquals(ActionState.KEPT, session.last().people.pending.single().state)
        assertNotNull(dao.person(id))
    }

    @Test
    fun aReportKeepsTheMessageTheReplyAndWhatItDid() = runBlocking {
        val (store, dao) = memoryPeople()
        val id = dana(dao)
        val people = People(store)
        val gateway = ScriptedGateway(
            listOf(
                "find_people" to JSONObject().put("query", "Dana"),
                "add_note" to JSONObject().put("person_id", id).put("text", "Dana studies Spanish."),
            ),
            reply = "Saved on Dana.",
        )
        val session = session(gateway, store, people)
        session.send("Dana studies Spanish")
        until { session.last().status == AssistantSession.Status.Done }
        session.report(session.last().id, AiFeedbackLabel.WRONG_RECORD_TYPE, "Study is education")
        until { people.reports.isNotEmpty() }

        val report = people.reports.single()
        assertEquals("Dana studies Spanish", report.userMessage)
        assertEquals("Saved on Dana.", report.assistantMessage)
        assertEquals(AiFeedbackEntity.Stage.AGENT, report.stage)
        assertTrue(report.assistantDetail.contains("find_people"))
        assertEquals(AiFeedbackLabel.WRONG_RECORD_TYPE.id, session.last().reported)
    }

    @Test
    fun nothingGoesBeforeTheUserAllowsIt() = runBlocking {
        val (store, _) = memoryPeople()
        val consent = Consent(initial = false)
        val gateway = ScriptedGateway(emptyList(), reply = "Hello.")
        val session = session(gateway, store, People(store), consent)
        assertEquals(AssistantSession.SendResult.NEEDS_CONSENT, session.send("Hi"))
        assertTrue(session.exchanges.value.isEmpty())
        assertNull(gateway.system)

        session.allow()
        assertEquals(AssistantSession.SendResult.SENT, session.send("Hi"))
        until { session.last().status == AssistantSession.Status.Done }
        assertEquals("Hello.", session.last().reply)
    }

    @Test
    fun followUpsCarryPeoplesChangesWithTheirRecordAddresses() = runBlocking {
        val (store, dao) = memoryPeople()
        val id = dana(dao)
        val first = ScriptedGateway(
            listOf(
                "add_note" to JSONObject().put("person_id", id).put("text", "Dana can intro seed investors.")
                    .put("records", JSONArray().put(JSONObject().put("kind", "need").put("text", "Dana Whitfield wants seed investors."))),
            ),
            reply = "Saved a need on Dana.",
        )
        val second = ScriptedGateway(emptyList(), reply = "Changed it.")
        val gateways = ArrayDeque(listOf<AgentGateway>(first, second))
        val relay = object : AgentGateway {
            override val configured = true
            var current: AgentGateway = gateways.removeFirst()
            override suspend fun start(
                system: String, input: String, tools: JSONArray, maxSteps: Int, model: String?, effort: String?, images: List<String>,
            ): AgentEvent = current.start(system, input, tools, maxSteps, model, effort, images)
            override suspend fun submit(turnId: String, callId: String, output: String, isError: Boolean) = current.submit(turnId, callId, output, isError)
            override suspend fun cancel(turnId: String) = current.cancel(turnId)
        }
        val session = session(relay, store, People(store))
        session.send("Dana wants seed investors")
        until { session.last().status == AssistantSession.Status.Done }
        relay.current = gateways.removeFirst()
        session.send("That should be a capability")
        until { session.last().status == AssistantSession.Status.Done }

        val input = second.input!!
        assertTrue(input, input.contains("Your changes to people:") && input.contains("need:"))
    }
}
