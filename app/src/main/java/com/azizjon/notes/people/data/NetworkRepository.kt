package com.azizjon.notes.people.data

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

    /** Positions the person still holds, current ones first for display. */
    fun currentAffiliationsFor(personId: Long): List<AffiliationEntity> =
        affiliationsFor(personId).filter { it.current }

    /** A one-line summary of where someone works now, for cards and lists. */
    fun affiliationSummary(personId: Long): String =
        currentAffiliationsFor(personId).filterNot { it.isEducation }.joinToString(" · ") { it.label }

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
 * People's records for the People tab's screens and the check-in. Each change is one block of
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
        )
        val person = PersonNames.withNames(profile, existing, PersonNames.split(draft.aliases))
        require(person.name.isNotBlank()) { "Name is required" }
        dao.savePerson(person)
    }

    /** The check-in's "Already saved": [name] becomes one of the person's other names. */
    suspend fun addOtherName(personId: Long, name: String): PersonEntity = change {
        dao.addAlias(personId, name, System.currentTimeMillis())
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

    suspend fun deleteFact(item: FactEntity) = change {
        dao.deleteFact(item.id)
        dao.touchPerson(item.personId, System.currentTimeMillis())
    }

    suspend fun addAffiliation(personId: Long, organization: String, role: String, education: Boolean = false) = change {
        val cleanOrganization = organization.trim()
        val cleanRole = role.trim()
        require(cleanOrganization.isNotBlank() || cleanRole.isNotBlank()) {
            "An organization or a role is required"
        }
        val now = System.currentTimeMillis()
        dao.insertAffiliation(
            AffiliationEntity(
                personId = personId,
                organization = cleanOrganization,
                role = cleanRole,
                lastConfirmedAt = now,
                createdAt = now,
                kind = if (education) AffiliationEntity.KIND_EDUCATION else AffiliationEntity.KIND_WORK,
            ),
        )
        dao.touchPerson(personId, now)
    }

    suspend fun setAffiliationCurrent(item: AffiliationEntity, current: Boolean) = change {
        val now = System.currentTimeMillis()
        dao.saveAffiliation(item.copy(current = current, lastConfirmedAt = now))
        dao.touchPerson(item.personId, now)
    }

    suspend fun deleteAffiliation(item: AffiliationEntity) = change {
        dao.deleteAffiliation(item.id)
        dao.touchPerson(item.personId, System.currentTimeMillis())
    }

    suspend fun addCapability(personId: Long, text: String) = change {
        val clean = text.trim()
        require(clean.isNotBlank()) { "Capability or resource is required" }
        val now = System.currentTimeMillis()
        dao.insertCapability(CapabilityEntity(personId = personId, text = clean, lastConfirmedAt = now, createdAt = now))
        dao.touchPerson(personId, now)
    }

    /**
     * Sends a note filed against the wrong person, and everything it created,
     * to the right one.
     */
    suspend fun moveInteraction(interactionId: Long, destination: MoveDestination): MoveResult = change {
        dao.moveInteraction(interactionId, destination, System.currentTimeMillis())
    }

    suspend fun deleteInteraction(item: InteractionEntity) = change {
        dao.deleteInteraction(item.id)
        dao.touchPerson(item.personId, System.currentTimeMillis())
    }

    suspend fun deleteNeed(item: NeedEntity) = change {
        dao.deleteNeed(item.id)
        dao.touchPerson(item.personId, System.currentTimeMillis())
    }

    /** Marks that the user helped with a need, or takes that back. The need stays open either way. */
    suspend fun setNeedHelped(item: NeedEntity, helped: Boolean) = change {
        val now = System.currentTimeMillis()
        if (dao.setNeedHelpedAt(item.id, if (helped) now else null) == 0) throw IllegalArgumentException(NEED_GONE)
        dao.touchPerson(item.personId, now)
    }

    /**
     * Closes a need that was solved or no longer applies, or reopens it.
     *
     * Dated today either way, the same as marking a position past: the user has
     * just confirmed what state it is in.
     */
    suspend fun setNeedActive(item: NeedEntity, active: Boolean) = change {
        val now = System.currentTimeMillis()
        val status = if (active) NeedEntity.STATUS_ACTIVE else NeedEntity.STATUS_CLOSED
        if (dao.setNeedStatus(item.id, status, now) == 0) throw IllegalArgumentException(NEED_GONE)
        dao.touchPerson(item.personId, now)
    }

    /** The check-in's "still open": the need is unchanged, only re-dated. */
    suspend fun confirmNeed(item: NeedEntity) = change {
        val now = System.currentTimeMillis()
        if (dao.confirmNeed(item.id, now) == 0) throw IllegalArgumentException(NEED_GONE)
        dao.touchPerson(item.personId, now)
    }

    /** The check-in's "still there". */
    suspend fun confirmAffiliation(item: AffiliationEntity) = change {
        val now = System.currentTimeMillis()
        if (dao.confirmAffiliation(item.id, now) == 0) throw IllegalArgumentException(POSITION_GONE)
        dao.touchPerson(item.personId, now)
    }

    /** The check-in's "left": kept as a past position, dated today. */
    suspend fun endAffiliation(item: AffiliationEntity) = change {
        val now = System.currentTimeMillis()
        if (dao.endAffiliation(item.id, now) == 0) throw IllegalArgumentException(POSITION_GONE)
        dao.touchPerson(item.personId, now)
    }

    suspend fun deleteCapability(item: CapabilityEntity) = change {
        dao.deleteCapability(item.id)
        dao.touchPerson(item.personId, System.currentTimeMillis())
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
        private const val NEED_GONE = "That need no longer exists"
        private const val POSITION_GONE = "That position no longer exists"

        /** Caps so one enormous note cannot bloat the people's files or a report. */
        const val MAX_FEEDBACK_NOTE_CHARACTERS = 1_000
        const val MAX_FEEDBACK_TEXT_CHARACTERS = 4_000
        const val MAX_FEEDBACK_DETAIL_CHARACTERS = 8_000
    }
}
