package com.azizjon.notes.people.data

import com.azizjon.notes.people.followup.KeepInTouch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

data class PersonDraft(
    val id: Long = 0,
    val name: String,
    val location: String = "",
    val contact: String = "",
    val relationship: String = "",
    val tags: String = "",
    val notes: String = "",
    val isSelf: Boolean = false,
    val archived: Boolean = false,
    /** Other names as typed, one per line. */
    val aliases: String = "",
)

data class NetworkSnapshot(
    val people: List<PersonEntity> = emptyList(),
    val interactions: List<InteractionEntity> = emptyList(),
    val needs: List<NeedEntity> = emptyList(),
    val capabilities: List<CapabilityEntity> = emptyList(),
    val affiliations: List<AffiliationEntity> = emptyList(),
    val facts: List<FactEntity> = emptyList(),
) {
    fun person(id: Long): PersonEntity? = people.firstOrNull { it.id == id }
    fun interactionsFor(personId: Long): List<InteractionEntity> = interactions.filter { it.personId == personId }
    fun needsFor(personId: Long): List<NeedEntity> = needs.filter { it.personId == personId }
    fun capabilitiesFor(personId: Long): List<CapabilityEntity> = capabilities.filter { it.personId == personId }
    fun affiliationsFor(personId: Long): List<AffiliationEntity> = affiliations.filter { it.personId == personId }
    fun factsFor(personId: Long): List<FactEntity> = facts.filter { it.personId == personId }

    /**
     * A few words on who each person is, for telling people apart in a long
     * list where a name alone is not enough: what they do now (their study
     * when they hold no job), where they are, and how the user knows them.
     * Empty for someone with none of those saved.
     */
    fun identityLines(): Map<Long, String> {
        val current = affiliations.filter { it.current }.groupBy { it.personId }
        return people.associate { person ->
            val (study, work) = current[person.id].orEmpty().partition { it.isEducation }
            val doing = if (work.isNotEmpty()) work.map { it.label } else study.map(::studyLabel)
            person.id to (doing + person.location + person.relationship)
                .map(String::trim)
                .filter(String::isNotEmpty)
                .joinToString(" · ")
        }
    }

    private fun studyLabel(item: AffiliationEntity): String =
        if (item.role.isBlank()) "Studying at ${item.organization}" else "Studying ${item.label}"
}

/**
 * People's records for the People tab and Today's keep-in-touch reminders. Each change is one block of
 * [transactions], so in the app ([com.azizjon.notes.people.life.PeopleStore]) one tap is one commit
 * of the files it changed; tests may pass [PeopleTransactions.NONE].
 */
class NetworkRepository(
    private val dao: NetworkDao,
    private val transactions: PeopleTransactions = PeopleTransactions.NONE,
) {
    fun observeSnapshot(): Flow<NetworkSnapshot> = combine(
        dao.observePeople(),
        dao.observeInteractions(),
        dao.observeNeeds(),
        dao.observeCapabilities(),
        dao.observeAffiliations(),
        dao.observeFacts(),
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        NetworkSnapshot(
            people = values[0] as List<PersonEntity>,
            interactions = values[1] as List<InteractionEntity>,
            needs = values[2] as List<NeedEntity>,
            capabilities = values[3] as List<CapabilityEntity>,
            affiliations = values[4] as List<AffiliationEntity>,
            facts = values[5] as List<FactEntity>,
        )
    }

    private suspend fun <R> change(block: suspend () -> R): R = transactions.run(block)

    suspend fun savePerson(draft: PersonDraft): Long = change {
        val now = System.currentTimeMillis()
        val existing = if (draft.id == 0L) null else dao.person(draft.id)
        val profile = PersonEntity(
            id = draft.id,
            name = draft.name.trim(),
            location = draft.location.trim(),
            contact = draft.contact.trim(),
            relationship = draft.relationship.trim(),
            tags = draft.tags.trim(),
            notes = draft.notes.trim(),
            isSelf = draft.isSelf,
            archived = draft.archived,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            keepInTouchDays = existing?.keepInTouchDays,
            snoozedUntil = existing?.snoozedUntil.orEmpty(),
        )
        val person = PersonNames.withNames(profile, existing, PersonNames.split(draft.aliases))
        require(person.name.isNotBlank()) { "Name is required" }
        dao.savePerson(person)
    }

    suspend fun deletePerson(person: PersonEntity) = change { dao.deletePerson(person) }

    suspend fun addInteraction(personId: Long, note: String, occurredAt: Long = System.currentTimeMillis()) = change {
        val clean = note.trim()
        require(clean.isNotBlank()) { "Interaction note is required" }
        dao.insertInteraction(InteractionEntity(personId = personId, note = clean, occurredAt = occurredAt, createdAt = System.currentTimeMillis()))
        dao.touchPerson(personId, System.currentTimeMillis())
    }

    suspend fun addNeed(personId: Long, text: String) = change {
        val clean = text.trim()
        require(clean.isNotBlank()) { "Need or goal is required" }
        val now = System.currentTimeMillis()
        dao.insertNeed(NeedEntity(personId = personId, text = clean, lastConfirmedAt = now, createdAt = now))
        dao.touchPerson(personId, now)
    }

    suspend fun addFact(personId: Long, text: String) = change {
        val clean = text.trim()
        require(clean.isNotBlank()) { "A background fact is required" }
        val now = System.currentTimeMillis()
        dao.insertFact(FactEntity(personId = personId, text = clean, lastConfirmedAt = now, createdAt = now))
        dao.touchPerson(personId, now)
    }

    // ---- Keeping in touch (2.14) ----

    /** What Done saved, for its Undo: the note, and the "Later" it ended. */
    class ReachedOut(val noteId: Long, val snoozedUntil: String)

    /**
     * Done on a keep-in-touch reminder: a note dated [now] that the user reached out, which starts
     * the count again, and the end of any "Later".
     */
    suspend fun reachedOut(personId: Long, now: Long = System.currentTimeMillis()): ReachedOut = change {
        val person = dao.person(personId) ?: throw IllegalArgumentException(PERSON_GONE)
        val noteId = dao.insertInteraction(
            InteractionEntity(personId = personId, note = KeepInTouch.reachedOutNote(person), occurredAt = now, createdAt = now),
        )
        dao.updatePerson(person.copy(snoozedUntil = "", updatedAt = now))
        ReachedOut(noteId, person.snoozedUntil)
    }

    /** Undo for [reachedOut]: the note goes, unless it changed since, and the "Later" comes back. */
    suspend fun undoReachedOut(personId: Long, done: ReachedOut) = change {
        val now = System.currentTimeMillis()
        val person = dao.person(personId) ?: throw IllegalArgumentException(PERSON_GONE)
        val note = dao.interaction(done.noteId)
        if (note != null && note.personId == personId && note.note == KeepInTouch.reachedOutNote(person)) dao.deleteInteraction(note.id)
        dao.updatePerson(person.copy(snoozedUntil = done.snoozedUntil, updatedAt = now))
    }

    /** How often to keep in touch with them, in days: null for everyone's default, 0 for never. */
    suspend fun setKeepInTouch(personId: Long, days: Int?): PersonEntity = change {
        require(days == null || days in 0..PeopleJson.MAX_KEEP_IN_TOUCH_DAYS) { "That is not a number of days" }
        val person = dao.person(personId) ?: throw IllegalArgumentException(PERSON_GONE)
        dao.updatePerson(person.copy(keepInTouchDays = days, updatedAt = System.currentTimeMillis()))
        person
    }

    /** "Later": no keep-in-touch reminder names them before [day] (YYYY-MM-DD, or empty to take it back). */
    suspend fun putOff(personId: Long, day: String): PersonEntity = change {
        val person = dao.person(personId) ?: throw IllegalArgumentException(PERSON_GONE)
        dao.updatePerson(person.copy(snoozedUntil = day, updatedAt = System.currentTimeMillis()))
        person
    }

    fun observeFeedback(): Flow<List<AiFeedbackEntity>> = dao.observeFeedback()

    /**
     * Stores one report about a wrong assistant response.
     *
     * The caller passes the response text rather than an id because the chat
     * thread is memory-only: by the time the report is read the message it
     * describes no longer exists anywhere.
     */
    suspend fun recordFeedback(feedback: AiFeedbackEntity): Long = change {
        require(feedback.label.isNotBlank()) { "Choose what went wrong" }
        dao.insertFeedback(
            feedback.copy(
                note = feedback.note.trim().take(MAX_FEEDBACK_NOTE_CHARACTERS),
                userMessage = feedback.userMessage.take(MAX_FEEDBACK_TEXT_CHARACTERS),
                assistantMessage = feedback.assistantMessage.take(MAX_FEEDBACK_TEXT_CHARACTERS),
                assistantDetail = feedback.assistantDetail.take(MAX_FEEDBACK_DETAIL_CHARACTERS),
            ),
        )
    }

    suspend fun allFeedback(): List<AiFeedbackEntity> = transactions.read { dao.allFeedback() }

    suspend fun deleteFeedback(id: Long) = change { dao.deleteFeedback(id) }

    suspend fun clearFeedback() = change { dao.clearFeedback() }

    suspend fun snapshot(): NetworkSnapshot = transactions.read {
        NetworkSnapshot(
            people = dao.allPeople(),
            interactions = dao.allInteractions(),
            needs = dao.allNeeds(),
            capabilities = dao.allCapabilities(),
            affiliations = dao.allAffiliations(),
            facts = dao.allFacts(),
        )
    }

    /** Every record and report at once, as Network App's move into Notes hands them over. */
    suspend fun replaceAll(snapshot: NetworkSnapshot, feedback: List<AiFeedbackEntity>) = change {
        dao.replaceAll(
            people = snapshot.people,
            interactions = snapshot.interactions,
            needs = snapshot.needs,
            capabilities = snapshot.capabilities,
            affiliations = snapshot.affiliations,
            facts = snapshot.facts,
            feedback = feedback,
        )
    }

    companion object {
        private const val PERSON_GONE = "That person is no longer saved"

        /** Caps so one enormous note cannot bloat the people's files or a report. */
        const val MAX_FEEDBACK_NOTE_CHARACTERS = 1_000
        const val MAX_FEEDBACK_TEXT_CHARACTERS = 4_000
        const val MAX_FEEDBACK_DETAIL_CHARACTERS = 8_000
    }
}
