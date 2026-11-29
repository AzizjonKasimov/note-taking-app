package com.azizjon.notes.people.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * People's database in memory, for tests on the PC, where Room cannot run: every query People's
 * tools and the assistant's store use, behaving as the Room queries do. Ids count up from 1 and are
 * never reused (Room's autoGenerate), a deleted person takes their notes and records along, and a
 * deleted note leaves the records that cite it without a source (the foreign keys' CASCADE and
 * SET_NULL). The observers return what is there now.
 */
class MemoryNetworkDao : NetworkDao() {
    private val people = sortedMapOf<Long, PersonEntity>()
    private val notes = sortedMapOf<Long, InteractionEntity>()
    private val needs = sortedMapOf<Long, NeedEntity>()
    private val capabilities = sortedMapOf<Long, CapabilityEntity>()
    private val affiliations = sortedMapOf<Long, AffiliationEntity>()
    private val facts = sortedMapOf<Long, FactEntity>()
    private val feedback = sortedMapOf<Long, AiFeedbackEntity>()
    private val lastIds = mutableMapOf<String, Long>()

    /** Everything, so a failed transaction can put it back. */
    class State internal constructor(internal val tables: List<Map<Long, Any>>, internal val lastIds: Map<String, Long>)

    @Suppress("UNCHECKED_CAST")
    private val tables: List<MutableMap<Long, Any>>
        get() = listOf(people, notes, needs, capabilities, affiliations, facts, feedback) as List<MutableMap<Long, Any>>

    fun save(): State = State(tables.map { LinkedHashMap(it) }, HashMap(lastIds))

    fun restore(state: State) {
        tables.zip(state.tables).forEach { (table, saved) ->
            table.clear()
            table.putAll(saved)
        }
        lastIds.clear()
        lastIds.putAll(state.lastIds)
    }

    private fun <T> insert(table: MutableMap<Long, T>, name: String, id: Long, row: (Long) -> T): Long {
        val assigned = if (id != 0L) id else (lastIds[name] ?: 0L) + 1
        check(assigned !in table) { "UNIQUE constraint failed: $name.id" }
        lastIds[name] = maxOf(lastIds[name] ?: 0L, assigned)
        table[assigned] = row(assigned)
        return assigned
    }

    private fun <T> update(table: MutableMap<Long, T>, id: Long, row: T) {
        if (id in table) table[id] = row
    }

    private fun <T> updateWhere(table: MutableMap<Long, T>, where: (T) -> Boolean, change: (T) -> T): Int {
        val matched = table.filterValues(where)
        matched.forEach { (id, row) -> table[id] = change(row) }
        return matched.size
    }

    /** What the foreign keys do when notes go: the records citing them lose their source. */
    private fun forgetSources(removed: Set<Long>) {
        if (removed.isEmpty()) return
        updateWhere(needs, { it.sourceInteractionId in removed }) { it.copy(sourceInteractionId = null) }
        updateWhere(capabilities, { it.sourceInteractionId in removed }) { it.copy(sourceInteractionId = null) }
        updateWhere(affiliations, { it.sourceInteractionId in removed }) { it.copy(sourceInteractionId = null) }
        updateWhere(facts, { it.sourceInteractionId in removed }) { it.copy(sourceInteractionId = null) }
    }

    private fun removePerson(id: Long) {
        if (people.remove(id) == null) return
        val gone = notes.filterValues { it.personId == id }.keys
        gone.forEach(notes::remove)
        listOf(needs, capabilities, affiliations, facts).forEach { table ->
            @Suppress("UNCHECKED_CAST")
            (table as MutableMap<Long, Any>).entries.removeAll { (_, row) ->
                when (row) {
                    is NeedEntity -> row.personId == id
                    is CapabilityEntity -> row.personId == id
                    is AffiliationEntity -> row.personId == id
                    is FactEntity -> row.personId == id
                    else -> false
                }
            }
        }
        forgetSources(gone)
    }

    override fun observePeople(): Flow<List<PersonEntity>> = flowOf(people.values.toList())
    override fun observeInteractions(): Flow<List<InteractionEntity>> = flowOf(notes.values.toList())
    override fun observeNeeds(): Flow<List<NeedEntity>> = flowOf(needs.values.toList())
    override fun observeCapabilities(): Flow<List<CapabilityEntity>> = flowOf(capabilities.values.toList())
    override fun observeAffiliations(): Flow<List<AffiliationEntity>> = flowOf(affiliations.values.toList())
    override fun observeFacts(): Flow<List<FactEntity>> = flowOf(facts.values.toList())

    override suspend fun person(id: Long): PersonEntity? = people[id]
    override suspend fun personByName(name: String): PersonEntity? = people.values.firstOrNull { it.name.equals(name, ignoreCase = true) }
    override suspend fun interaction(id: Long): InteractionEntity? = notes[id]
    override suspend fun need(id: Long): NeedEntity? = needs[id]
    override suspend fun capability(id: Long): CapabilityEntity? = capabilities[id]
    override suspend fun affiliation(id: Long): AffiliationEntity? = affiliations[id]
    override suspend fun fact(id: Long): FactEntity? = facts[id]

    override suspend fun insertPerson(person: PersonEntity): Long = insert(people, "people", person.id) { person.copy(id = it) }
    override suspend fun updatePerson(person: PersonEntity) = update(people, person.id, person)
    override suspend fun clearOtherSelfRecords(keepId: Long) {
        updateWhere(people, { it.isSelf && it.id != keepId }) { it.copy(isSelf = false) }
    }

    override suspend fun deletePerson(person: PersonEntity) = removePerson(person.id)
    override suspend fun deletePersonById(id: Long) = removePerson(id)

    override suspend fun insertInteraction(interaction: InteractionEntity): Long =
        insert(notes, "interactions", interaction.id) { interaction.copy(id = it) }
    override suspend fun updateInteraction(interaction: InteractionEntity) = update(notes, interaction.id, interaction)
    override suspend fun insertNeed(need: NeedEntity): Long = insert(needs, "needs", need.id) { need.copy(id = it) }
    override suspend fun updateNeed(need: NeedEntity) = update(needs, need.id, need)
    override suspend fun insertCapability(capability: CapabilityEntity): Long =
        insert(capabilities, "capabilities", capability.id) { capability.copy(id = it) }
    override suspend fun updateCapability(capability: CapabilityEntity) = update(capabilities, capability.id, capability)

    override suspend fun deleteInteraction(id: Long) {
        if (notes.remove(id) != null) forgetSources(setOf(id))
    }

    override suspend fun deleteNeed(id: Long) {
        needs.remove(id)
    }

    override suspend fun setNeedHelpedAt(id: Long, helpedAt: Long?): Int = updateWhere(needs, { it.id == id }) { it.copy(helpedAt = helpedAt) }
    override suspend fun setNeedStatus(id: Long, status: String, confirmedAt: Long): Int =
        updateWhere(needs, { it.id == id }) { it.copy(status = status, lastConfirmedAt = confirmedAt) }
    override suspend fun confirmNeed(id: Long, confirmedAt: Long): Int = updateWhere(needs, { it.id == id }) { it.copy(lastConfirmedAt = confirmedAt) }
    override suspend fun confirmAffiliation(id: Long, confirmedAt: Long): Int =
        updateWhere(affiliations, { it.id == id }) { it.copy(lastConfirmedAt = confirmedAt) }
    override suspend fun endAffiliation(id: Long, confirmedAt: Long): Int =
        updateWhere(affiliations, { it.id == id }) { it.copy(current = false, lastConfirmedAt = confirmedAt) }

    override suspend fun deleteCapability(id: Long) {
        capabilities.remove(id)
    }

    override suspend fun insertAffiliation(affiliation: AffiliationEntity): Long =
        insert(affiliations, "affiliations", affiliation.id) { affiliation.copy(id = it) }
    override suspend fun saveAffiliation(affiliation: AffiliationEntity) = update(affiliations, affiliation.id, affiliation)

    override suspend fun deleteAffiliation(id: Long) {
        affiliations.remove(id)
    }

    override suspend fun insertFact(fact: FactEntity): Long = insert(facts, "facts", fact.id) { fact.copy(id = it) }
    override suspend fun updateFact(fact: FactEntity) = update(facts, fact.id, fact)

    override suspend fun deleteFact(id: Long) {
        facts.remove(id)
    }

    override suspend fun touchPerson(personId: Long, updatedAt: Long) {
        updateWhere(people, { it.id == personId }) { it.copy(updatedAt = updatedAt) }
    }

    override suspend fun setAliases(personId: Long, aliases: String, updatedAt: Long) {
        updateWhere(people, { it.id == personId }) { it.copy(aliases = aliases, updatedAt = updatedAt) }
    }

    override suspend fun allPeople(): List<PersonEntity> = people.values.toList()
    override suspend fun allInteractions(): List<InteractionEntity> = notes.values.toList()
    override suspend fun allNeeds(): List<NeedEntity> = needs.values.toList()
    override suspend fun allCapabilities(): List<CapabilityEntity> = capabilities.values.toList()
    override suspend fun allAffiliations(): List<AffiliationEntity> = affiliations.values.toList()
    override suspend fun allFacts(): List<FactEntity> = facts.values.toList()

    override suspend fun interactionsOf(personId: Long): List<InteractionEntity> = notes.values.filter { it.personId == personId }
    override suspend fun needsOf(personId: Long): List<NeedEntity> = needs.values.filter { it.personId == personId }
    override suspend fun capabilitiesOf(personId: Long): List<CapabilityEntity> = capabilities.values.filter { it.personId == personId }
    override suspend fun affiliationsOf(personId: Long): List<AffiliationEntity> = affiliations.values.filter { it.personId == personId }
    override suspend fun factsOf(personId: Long): List<FactEntity> = facts.values.filter { it.personId == personId }

    override suspend fun countOwnedRows(personId: Long): Int =
        notes.values.count { it.personId == personId } + needs.values.count { it.personId == personId } +
            capabilities.values.count { it.personId == personId } + affiliations.values.count { it.personId == personId } +
            facts.values.count { it.personId == personId }

    override suspend fun countDerivedRows(interactionId: Long): Int =
        needs.values.count { it.sourceInteractionId == interactionId } + capabilities.values.count { it.sourceInteractionId == interactionId } +
            affiliations.values.count { it.sourceInteractionId == interactionId } + facts.values.count { it.sourceInteractionId == interactionId }

    override suspend fun repointInteraction(id: Long, personId: Long): Int = updateWhere(notes, { it.id == id }) { it.copy(personId = personId) }
    override suspend fun repointNeeds(interactionId: Long, personId: Long): Int =
        updateWhere(needs, { it.sourceInteractionId == interactionId }) { it.copy(personId = personId) }
    override suspend fun repointCapabilities(interactionId: Long, personId: Long): Int =
        updateWhere(capabilities, { it.sourceInteractionId == interactionId }) { it.copy(personId = personId) }
    override suspend fun repointAffiliations(interactionId: Long, personId: Long): Int =
        updateWhere(affiliations, { it.sourceInteractionId == interactionId }) { it.copy(personId = personId) }
    override suspend fun repointFacts(interactionId: Long, personId: Long): Int =
        updateWhere(facts, { it.sourceInteractionId == interactionId }) { it.copy(personId = personId) }

    override suspend fun moveAllInteractions(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(notes, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }
    override suspend fun moveAllNeeds(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(needs, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }
    override suspend fun moveAllCapabilities(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(capabilities, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }
    override suspend fun moveAllAffiliations(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(affiliations, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }
    override suspend fun moveAllFacts(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(facts, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }

    override fun observeFeedback(): Flow<List<AiFeedbackEntity>> = flowOf(feedback.values.sortedByDescending { it.createdAt })
    override suspend fun allFeedback(): List<AiFeedbackEntity> = feedback.values.sortedBy { it.createdAt }
    override suspend fun insertFeedback(feedback: AiFeedbackEntity): Long =
        insert(this.feedback, "ai_feedback", feedback.id) { feedback.copy(id = it) }

    override suspend fun deleteFeedback(id: Long) {
        feedback.remove(id)
    }

    override suspend fun clearFeedback() = feedback.clear()
    override suspend fun clearInteractions() = notes.clear()
    override suspend fun clearNeeds() = needs.clear()
    override suspend fun clearCapabilities() = capabilities.clear()
    override suspend fun clearAffiliations() = affiliations.clear()
    override suspend fun clearFacts() = facts.clear()
    override suspend fun clearPeople() = people.clear()

    override suspend fun restorePeople(people: List<PersonEntity>) = people.forEach { insertPerson(it) }
    override suspend fun restoreInteractions(interactions: List<InteractionEntity>) = interactions.forEach { insertInteraction(it) }
    override suspend fun restoreNeeds(needs: List<NeedEntity>) = needs.forEach { insertNeed(it) }
    override suspend fun restoreCapabilities(capabilities: List<CapabilityEntity>) = capabilities.forEach { insertCapability(it) }
    override suspend fun restoreAffiliations(affiliations: List<AffiliationEntity>) = affiliations.forEach { insertAffiliation(it) }
    override suspend fun restoreFacts(facts: List<FactEntity>) = facts.forEach { insertFact(it) }
    override suspend fun restoreFeedback(feedback: List<AiFeedbackEntity>) = feedback.forEach { insertFeedback(it) }
}

/** Transactions for [MemoryNetworkDao]: a block that fails leaves everything as it was, as Room's do. */
class MemoryTransactions(private val dao: MemoryNetworkDao) : PeopleTransactions {
    private var depth = 0

    override suspend fun <R> run(block: suspend () -> R): R {
        val outermost = depth == 0
        val saved = if (outermost) dao.save() else null
        depth++
        try {
            return block()
        } catch (failure: Throwable) {
            saved?.let(dao::restore)
            throw failure
        } finally {
            depth--
        }
    }
}

/** An assistant store over an empty in-memory database, and the database, for seeding. */
fun memoryPeople(): Pair<AssistantStore, MemoryNetworkDao> {
    val dao = MemoryNetworkDao()
    return AssistantStore(dao, MemoryTransactions(dao)) to dao
}
