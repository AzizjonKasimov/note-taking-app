package com.azizjon.notes.people.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * People's records in memory (Notes 2.8, in place of the database): every query People's screens,
 * its tools, and the assistant's store use, behaving as the database's did. Ids count up and are
 * never reused ([idMarks]), a deleted person takes their notes and records along, and a deleted note
 * leaves the records that cite it without a source (what the foreign keys' CASCADE and SET_NULL did).
 *
 * Not safe for two threads at once by itself: [com.azizjon.notes.people.life.PeopleStore] runs every
 * read and change one at a time and keeps the records in their files, and tests on the PC use it
 * alone. It notes whose records each change touched ([takeTouched]), so only their files are
 * written, and its observers show the records as last [publish]ed, one whole change at a time.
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

    private val touchedPeople = LinkedHashSet<Long>()
    private var touchedReports = false

    /** Everything, so a change that fails can put it back. */
    class State internal constructor(
        internal val tables: List<Map<Long, Any>>,
        internal val lastIds: Map<String, Long>,
        internal val touchedPeople: Set<Long>,
        internal val touchedReports: Boolean,
    )

    @Suppress("UNCHECKED_CAST")
    private val tables: List<MutableMap<Long, Any>>
        get() = listOf(people, notes, needs, capabilities, affiliations, facts, feedback) as List<MutableMap<Long, Any>>

    fun save(): State = State(tables.map { LinkedHashMap(it) }, HashMap(lastIds), LinkedHashSet(touchedPeople), touchedReports)

    fun restore(state: State) {
        tables.zip(state.tables).forEach { (table, saved) ->
            table.clear()
            table.putAll(saved)
        }
        lastIds.clear()
        lastIds.putAll(state.lastIds)
        touchedPeople.clear()
        touchedPeople.addAll(state.touchedPeople)
        touchedReports = state.touchedReports
    }

    /** Whose files the changes since the last call touched: people by id, and whether the reports. */
    class Touched(val people: Set<Long>, val reports: Boolean) {
        val isEmpty: Boolean get() = people.isEmpty() && !reports
    }

    fun takeTouched(): Touched = touched().also { clearTouched() }

    /** Whose files the changes since [clearTouched] touched, leaving that as it is. */
    fun touched(): Touched = Touched(LinkedHashSet(touchedPeople), touchedReports)

    fun clearTouched() {
        touchedPeople.clear()
        touchedReports = false
    }

    /** A person whose file should be written again, though nothing of theirs changed (to put it back). */
    fun markTouched(personId: Long) = touch(personId)

    fun markReportsTouched() {
        touchedReports = true
    }

    /** Forgets every record (not the ids given out), as before reading the files again. */
    fun clearAll() {
        tables.forEach { it.clear() }
        clearTouched()
    }

    /** The highest id each table has given out, so a reloaded store never gives one out again. */
    fun idMarks(): Map<String, Long> = HashMap(lastIds)

    fun raiseIdMarks(marks: Map<String, Long>) {
        marks.forEach { (table, id) -> lastIds[table] = maxOf(lastIds[table] ?: 0L, id) }
    }

    /** The tables as the observers see them. */
    data class Tables(
        val people: List<PersonEntity> = emptyList(),
        val notes: List<InteractionEntity> = emptyList(),
        val needs: List<NeedEntity> = emptyList(),
        val capabilities: List<CapabilityEntity> = emptyList(),
        val affiliations: List<AffiliationEntity> = emptyList(),
        val facts: List<FactEntity> = emptyList(),
        val feedback: List<AiFeedbackEntity> = emptyList(),
    )

    private val published = MutableStateFlow(Tables())

    /** Shows the records as they are now to every observer, once a whole change has landed. */
    fun publish() {
        published.value = Tables(
            people.values.toList(), notes.values.toList(), needs.values.toList(), capabilities.values.toList(),
            affiliations.values.toList(), facts.values.toList(), feedback.values.toList(),
        )
    }

    /** One person's records, for their file. */
    fun recordsOf(personId: Long): NetworkSnapshot = NetworkSnapshot(
        people = listOfNotNull(people[personId]),
        interactions = notes.values.filter { it.personId == personId },
        needs = needs.values.filter { it.personId == personId },
        capabilities = capabilities.values.filter { it.personId == personId },
        affiliations = affiliations.values.filter { it.personId == personId },
        facts = facts.values.filter { it.personId == personId },
    )

    private fun touch(personId: Long?) {
        if (personId != null && personId > 0) touchedPeople += personId
    }

    private fun <T> insert(table: MutableMap<Long, T>, name: String, id: Long, owner: (T) -> Long?, row: (Long) -> T): Long {
        val assigned = if (id != 0L) id else (lastIds[name] ?: 0L) + 1
        check(assigned !in table) { "UNIQUE constraint failed: $name.id" }
        lastIds[name] = maxOf(lastIds[name] ?: 0L, assigned)
        val made = row(assigned)
        table[assigned] = made
        touch(owner(made))
        return assigned
    }

    private fun <T> update(table: MutableMap<Long, T>, id: Long, row: T, owner: (T) -> Long?) {
        val old = table[id] ?: return
        table[id] = row
        touch(owner(old))
        touch(owner(row))
    }

    private fun <T> updateWhere(table: MutableMap<Long, T>, owner: (T) -> Long?, where: (T) -> Boolean, change: (T) -> T): Int {
        val matched = table.filterValues(where)
        matched.forEach { (id, row) ->
            val changed = change(row)
            table[id] = changed
            touch(owner(row))
            touch(owner(changed))
        }
        return matched.size
    }

    private fun <T> remove(table: MutableMap<Long, T>, id: Long, owner: (T) -> Long?): T? =
        table.remove(id)?.also { touch(owner(it)) }

    private val personOwner: (PersonEntity) -> Long? = { it.id }
    private val noteOwner: (InteractionEntity) -> Long? = { it.personId }
    private val needOwner: (NeedEntity) -> Long? = { it.personId }
    private val capabilityOwner: (CapabilityEntity) -> Long? = { it.personId }
    private val affiliationOwner: (AffiliationEntity) -> Long? = { it.personId }
    private val factOwner: (FactEntity) -> Long? = { it.personId }

    /** What the foreign keys did when notes went: the records citing them lose their source. */
    private fun forgetSources(removed: Set<Long>) {
        if (removed.isEmpty()) return
        updateWhere(needs, needOwner, { it.sourceInteractionId in removed }) { it.copy(sourceInteractionId = null) }
        updateWhere(capabilities, capabilityOwner, { it.sourceInteractionId in removed }) { it.copy(sourceInteractionId = null) }
        updateWhere(affiliations, affiliationOwner, { it.sourceInteractionId in removed }) { it.copy(sourceInteractionId = null) }
        updateWhere(facts, factOwner, { it.sourceInteractionId in removed }) { it.copy(sourceInteractionId = null) }
    }

    private fun removePerson(id: Long) {
        if (people.remove(id) == null) return
        touch(id)
        val gone = notes.filterValues { it.personId == id }.keys
        gone.forEach(notes::remove)
        needs.values.removeAll { it.personId == id }
        capabilities.values.removeAll { it.personId == id }
        affiliations.values.removeAll { it.personId == id }
        facts.values.removeAll { it.personId == id }
        forgetSources(gone)
    }

    private val peopleOrder = compareByDescending<PersonEntity> { it.isSelf }
        .thenByDescending { it.updatedAt }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }

    override fun observePeople(): Flow<List<PersonEntity>> = published.map { it.people.sortedWith(peopleOrder) }
    override fun observeInteractions(): Flow<List<InteractionEntity>> =
        published.map { tables -> tables.notes.sortedWith(compareByDescending<InteractionEntity> { it.occurredAt }.thenByDescending { it.id }) }
    override fun observeNeeds(): Flow<List<NeedEntity>> =
        published.map { tables -> tables.needs.sortedWith(compareByDescending<NeedEntity> { it.lastConfirmedAt }.thenByDescending { it.id }) }
    override fun observeCapabilities(): Flow<List<CapabilityEntity>> =
        published.map { tables -> tables.capabilities.sortedWith(compareByDescending<CapabilityEntity> { it.lastConfirmedAt }.thenByDescending { it.id }) }
    override fun observeAffiliations(): Flow<List<AffiliationEntity>> = published.map { tables ->
        tables.affiliations.sortedWith(compareByDescending<AffiliationEntity> { it.current }.thenByDescending { it.lastConfirmedAt }.thenByDescending { it.id })
    }
    override fun observeFacts(): Flow<List<FactEntity>> =
        published.map { tables -> tables.facts.sortedWith(compareByDescending<FactEntity> { it.lastConfirmedAt }.thenByDescending { it.id }) }

    override suspend fun person(id: Long): PersonEntity? = people[id]
    override suspend fun personByName(name: String): PersonEntity? = people.values.firstOrNull { it.name.equals(name, ignoreCase = true) }
    override suspend fun interaction(id: Long): InteractionEntity? = notes[id]
    override suspend fun need(id: Long): NeedEntity? = needs[id]
    override suspend fun capability(id: Long): CapabilityEntity? = capabilities[id]
    override suspend fun affiliation(id: Long): AffiliationEntity? = affiliations[id]
    override suspend fun fact(id: Long): FactEntity? = facts[id]

    override suspend fun insertPerson(person: PersonEntity): Long = insert(people, "people", person.id, personOwner) { person.copy(id = it) }
    override suspend fun updatePerson(person: PersonEntity) = update(people, person.id, person, personOwner)
    override suspend fun clearOtherSelfRecords(keepId: Long) {
        updateWhere(people, personOwner, { it.isSelf && it.id != keepId }) { it.copy(isSelf = false) }
    }

    override suspend fun deletePerson(person: PersonEntity) = removePerson(person.id)
    override suspend fun deletePersonById(id: Long) = removePerson(id)

    override suspend fun insertInteraction(interaction: InteractionEntity): Long =
        insert(notes, "interactions", interaction.id, noteOwner) { interaction.copy(id = it) }
    override suspend fun updateInteraction(interaction: InteractionEntity) = update(notes, interaction.id, interaction, noteOwner)
    override suspend fun insertNeed(need: NeedEntity): Long = insert(needs, "needs", need.id, needOwner) { need.copy(id = it) }
    override suspend fun updateNeed(need: NeedEntity) = update(needs, need.id, need, needOwner)
    override suspend fun insertCapability(capability: CapabilityEntity): Long =
        insert(capabilities, "capabilities", capability.id, capabilityOwner) { capability.copy(id = it) }
    override suspend fun updateCapability(capability: CapabilityEntity) = update(capabilities, capability.id, capability, capabilityOwner)

    override suspend fun deleteInteraction(id: Long) {
        if (remove(notes, id, noteOwner) != null) forgetSources(setOf(id))
    }

    override suspend fun deleteNeed(id: Long) {
        remove(needs, id, needOwner)
    }

    override suspend fun setNeedHelpedAt(id: Long, helpedAt: Long?): Int =
        updateWhere(needs, needOwner, { it.id == id }) { it.copy(helpedAt = helpedAt) }
    override suspend fun setNeedStatus(id: Long, status: String, confirmedAt: Long): Int =
        updateWhere(needs, needOwner, { it.id == id }) { it.copy(status = status, lastConfirmedAt = confirmedAt) }
    override suspend fun confirmNeed(id: Long, confirmedAt: Long): Int =
        updateWhere(needs, needOwner, { it.id == id }) { it.copy(lastConfirmedAt = confirmedAt) }
    override suspend fun confirmAffiliation(id: Long, confirmedAt: Long): Int =
        updateWhere(affiliations, affiliationOwner, { it.id == id }) { it.copy(lastConfirmedAt = confirmedAt) }
    override suspend fun endAffiliation(id: Long, confirmedAt: Long): Int =
        updateWhere(affiliations, affiliationOwner, { it.id == id }) { it.copy(current = false, lastConfirmedAt = confirmedAt) }

    override suspend fun deleteCapability(id: Long) {
        remove(capabilities, id, capabilityOwner)
    }

    override suspend fun insertAffiliation(affiliation: AffiliationEntity): Long =
        insert(affiliations, "affiliations", affiliation.id, affiliationOwner) { affiliation.copy(id = it) }
    override suspend fun saveAffiliation(affiliation: AffiliationEntity) = update(affiliations, affiliation.id, affiliation, affiliationOwner)

    override suspend fun deleteAffiliation(id: Long) {
        remove(affiliations, id, affiliationOwner)
    }

    override suspend fun insertFact(fact: FactEntity): Long = insert(facts, "facts", fact.id, factOwner) { fact.copy(id = it) }
    override suspend fun updateFact(fact: FactEntity) = update(facts, fact.id, fact, factOwner)

    override suspend fun deleteFact(id: Long) {
        remove(facts, id, factOwner)
    }

    override suspend fun touchPerson(personId: Long, updatedAt: Long) {
        updateWhere(people, personOwner, { it.id == personId }) { it.copy(updatedAt = updatedAt) }
    }

    override suspend fun setAliases(personId: Long, aliases: String, updatedAt: Long) {
        updateWhere(people, personOwner, { it.id == personId }) { it.copy(aliases = aliases, updatedAt = updatedAt) }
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

    override suspend fun repointInteraction(id: Long, personId: Long): Int =
        updateWhere(notes, noteOwner, { it.id == id }) { it.copy(personId = personId) }
    override suspend fun repointNeeds(interactionId: Long, personId: Long): Int =
        updateWhere(needs, needOwner, { it.sourceInteractionId == interactionId }) { it.copy(personId = personId) }
    override suspend fun repointCapabilities(interactionId: Long, personId: Long): Int =
        updateWhere(capabilities, capabilityOwner, { it.sourceInteractionId == interactionId }) { it.copy(personId = personId) }
    override suspend fun repointAffiliations(interactionId: Long, personId: Long): Int =
        updateWhere(affiliations, affiliationOwner, { it.sourceInteractionId == interactionId }) { it.copy(personId = personId) }
    override suspend fun repointFacts(interactionId: Long, personId: Long): Int =
        updateWhere(facts, factOwner, { it.sourceInteractionId == interactionId }) { it.copy(personId = personId) }

    override suspend fun moveAllInteractions(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(notes, noteOwner, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }
    override suspend fun moveAllNeeds(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(needs, needOwner, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }
    override suspend fun moveAllCapabilities(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(capabilities, capabilityOwner, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }
    override suspend fun moveAllAffiliations(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(affiliations, affiliationOwner, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }
    override suspend fun moveAllFacts(fromPersonId: Long, toPersonId: Long): Int =
        updateWhere(facts, factOwner, { it.personId == fromPersonId }) { it.copy(personId = toPersonId) }

    override fun observeFeedback(): Flow<List<AiFeedbackEntity>> =
        published.map { tables -> tables.feedback.sortedWith(compareByDescending<AiFeedbackEntity> { it.createdAt }.thenByDescending { it.id }) }
    override suspend fun allFeedback(): List<AiFeedbackEntity> = feedback.values.sortedWith(compareBy<AiFeedbackEntity> { it.createdAt }.thenBy { it.id })
    override suspend fun insertFeedback(feedback: AiFeedbackEntity): Long {
        touchedReports = true
        return insert(this.feedback, "ai_feedback", feedback.id, { null }) { feedback.copy(id = it) }
    }

    override suspend fun deleteFeedback(id: Long) {
        if (feedback.remove(id) != null) touchedReports = true
    }

    override suspend fun clearFeedback() {
        if (feedback.isNotEmpty()) touchedReports = true
        feedback.clear()
    }

    override suspend fun clearInteractions() {
        notes.values.forEach { touch(it.personId) }
        notes.clear()
    }

    override suspend fun clearNeeds() {
        needs.values.forEach { touch(it.personId) }
        needs.clear()
    }

    override suspend fun clearCapabilities() {
        capabilities.values.forEach { touch(it.personId) }
        capabilities.clear()
    }

    override suspend fun clearAffiliations() {
        affiliations.values.forEach { touch(it.personId) }
        affiliations.clear()
    }

    override suspend fun clearFacts() {
        facts.values.forEach { touch(it.personId) }
        facts.clear()
    }

    override suspend fun clearPeople() {
        people.keys.forEach(::touch)
        people.clear()
    }

    override suspend fun restorePeople(people: List<PersonEntity>) = people.forEach { insertPerson(it) }
    override suspend fun restoreInteractions(interactions: List<InteractionEntity>) = interactions.forEach { insertInteraction(it) }
    override suspend fun restoreNeeds(needs: List<NeedEntity>) = needs.forEach { insertNeed(it) }
    override suspend fun restoreCapabilities(capabilities: List<CapabilityEntity>) = capabilities.forEach { insertCapability(it) }
    override suspend fun restoreAffiliations(affiliations: List<AffiliationEntity>) = affiliations.forEach { insertAffiliation(it) }
    override suspend fun restoreFacts(facts: List<FactEntity>) = facts.forEach { insertFact(it) }
    override suspend fun restoreFeedback(feedback: List<AiFeedbackEntity>) = feedback.forEach { insertFeedback(it) }
}

/** Changes for a [MemoryNetworkDao] alone, as tests use it: a block that fails leaves everything as it was. */
class MemoryTransactions(private val dao: MemoryNetworkDao) : PeopleTransactions {
    private var depth = 0

    override suspend fun <R> run(block: suspend () -> R): R {
        val outermost = depth == 0
        val saved = if (outermost) dao.save() else null
        depth++
        try {
            return block().also { if (outermost) dao.publish() }
        } catch (failure: Throwable) {
            saved?.let(dao::restore)
            throw failure
        } finally {
            depth--
        }
    }
}
