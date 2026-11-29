package com.azizjon.notes.people.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.azizjon.notes.NotesApplication
import com.azizjon.notes.assistant.AssistantComposer
import com.azizjon.notes.people.checkin.ChatSources
import com.azizjon.notes.people.checkin.CheckinEntity
import com.azizjon.notes.people.checkin.CheckinList
import com.azizjon.notes.people.checkin.CheckinRules
import com.azizjon.notes.people.checkin.CheckinSettingsState
import com.azizjon.notes.people.checkin.EveningCheckin
import com.azizjon.notes.people.checkin.NewPersonItem
import com.azizjon.notes.people.data.AffiliationEntity
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.CapabilityEntity
import com.azizjon.notes.people.data.FactEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.MoveDestination
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonDraft
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.life.SaveUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FeedbackUiState(val reports: List<AiFeedbackEntity> = emptyList())

/**
 * The People tab's screens: the records, the check-in, the needs, and People's settings. Since
 * Notes 2.6 the assistant is the one in the Today box, so what the check-in starts for it goes into
 * that box ([AssistantComposer]).
 */
class NetworkViewModel(application: Application) : AndroidViewModel(application) {
    private val notes = application as NotesApplication
    private val app = notes.people
    private val context: Application = application
    private val repository = app.repository
    private val saveStore = app.saveState
    private val peopleInLife = app.peopleInLife
    private val saver = app.saver

    val snapshot: StateFlow<NetworkSnapshot> = repository.observeSnapshot().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        NetworkSnapshot(),
    )

    val saveState: StateFlow<SaveUiState> = saver.state

    /** How many people came over from Network App on the phone, or null until "Move to Notes" there. */
    private val _movedFromNetworkApp = MutableStateFlow(saveStore.movedFromNetworkApp)
    val movedFromNetworkApp: StateFlow<Int?> = _movedFromNetworkApp.asStateFlow()

    /**
     * The move from Network App happens in a screen of its own, so the activity asks again on
     * coming back, and a save the move left due starts then.
     */
    fun refreshAfterMove() {
        _movedFromNetworkApp.value = saveStore.movedFromNetworkApp
        saver.refresh()
        if (saveStore.status.saveNeeded) saver.schedule()
    }

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val feedbackState: StateFlow<FeedbackUiState> = repository.observeFeedback()
        .map(::FeedbackUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FeedbackUiState())

    /** A section another part of the app asked to show, such as the evening check-in's notification. */
    private val _requestedSection = MutableStateFlow<AppSection?>(null)
    val requestedSection: StateFlow<AppSection?> = _requestedSection.asStateFlow()

    /** A person another part of the app asked to open, such as a link under the assistant's reply on Today. */
    private val _requestedPerson = MutableStateFlow<Long?>(null)
    val requestedPerson: StateFlow<Long?> = _requestedPerson.asStateFlow()

    private val checkins = app.checkins
    private val checkinSettingsStore = app.checkinSettings

    private val _checkinSettings = MutableStateFlow(checkinSettingsStore.state)
    val checkinSettings: StateFlow<CheckinSettingsState> = _checkinSettings.asStateFlow()

    /** Re-evaluated hourly as well, so a "later" comes back without waiting for a change. */
    val checkinList: StateFlow<CheckinList> = combine(
        checkins.observe(),
        snapshot,
        flow {
            while (true) {
                emit(Unit)
                delay(CHECKIN_REFRESH_MS)
            }
        },
    ) { rows, network, _ -> CheckinRules.build(rows, network, System.currentTimeMillis()) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CheckinList())

    init {
        if (saveStore.status.saveNeeded) saver.schedule()
        refreshCheckinSources()
        // People's files arrive with a sync of the notes repo, or with its first download on a new
        // phone, where an empty People offers to load them.
        viewModelScope.launch {
            app.life.sync.map { it.lastSyncAt }.distinctUntilChanged().collect { saver.refreshFolderPeople() }
        }
    }

    fun showMessage(value: String) {
        _message.value = value
    }

    fun clearMessage() {
        _message.value = null
    }

    fun savePerson(draft: PersonDraft, onSaved: (Long) -> Unit = {}) = mutate {
        val id = repository.savePerson(draft)
        onSaved(id)
    }

    fun deletePerson(person: PersonEntity, onDeleted: () -> Unit = {}) = mutate {
        repository.deletePerson(person)
        onDeleted()
    }

    fun addInteraction(personId: Long, note: String) = mutate {
        repository.addInteraction(personId, note)
    }

    fun addNeed(personId: Long, text: String) = mutate {
        repository.addNeed(personId, text)
    }

    fun addCapability(personId: Long, text: String) = mutate {
        repository.addCapability(personId, text)
    }

    fun addAffiliation(personId: Long, organization: String, role: String, education: Boolean) = mutate {
        repository.addAffiliation(personId, organization, role, education)
    }

    fun addFact(personId: Long, text: String) = mutate { repository.addFact(personId, text) }

    /** Moves a note filed against the wrong person onto the right one, from the person screen. */
    fun moveInteraction(
        interactionId: Long,
        destination: MoveDestination,
        onMoved: (Long) -> Unit = {},
    ) = mutate {
        val result = repository.moveInteraction(interactionId, destination)
        showMessage("Moved ${result.summary} to ${result.personName}")
        onMoved(result.personId)
    }

    fun deleteFact(item: FactEntity) = mutate { repository.deleteFact(item) }

    fun setAffiliationCurrent(item: AffiliationEntity, current: Boolean) = mutate {
        repository.setAffiliationCurrent(item, current)
    }

    fun deleteAffiliation(item: AffiliationEntity) = mutate { repository.deleteAffiliation(item) }

    fun deleteInteraction(item: InteractionEntity) = mutate { repository.deleteInteraction(item) }
    fun deleteNeed(item: NeedEntity) = mutate { repository.deleteNeed(item) }
    fun deleteCapability(item: CapabilityEntity) = mutate { repository.deleteCapability(item) }

    // Each tap takes the card off the list being looked at, so say where it went.
    fun setNeedHelped(item: NeedEntity, helped: Boolean) = mutate {
        repository.setNeedHelped(item, helped)
        showMessage(if (helped) "Moved to Helped" else "Moved back to To help")
    }

    fun setNeedActive(item: NeedEntity, active: Boolean) = mutate {
        repository.setNeedActive(item, active)
        showMessage(if (active) "Reopened" else "Moved to Closed")
    }

    fun openSection(section: AppSection) {
        _requestedSection.value = section
    }

    fun clearRequestedSection() {
        _requestedSection.value = null
    }

    fun openPerson(personId: Long) {
        _requestedPerson.value = personId
    }

    fun clearRequestedPerson() {
        _requestedPerson.value = null
    }

    /**
     * Starts a message about someone from the check-in, in the Today box. The user finishes and
     * sends it; the assistant then files it like anything else they tell it.
     */
    private fun prefillAssistant(text: String) {
        notes.composer.prefill(text.take(AssistantComposer.MAX_CHARACTERS))
    }

    /**
     * The name is quoted because it is exactly how the phone or the chat app
     * shows the person, which the assistant keeps as another name when they
     * turn out to be saved under a different one.
     */
    fun checkinAddPerson(item: NewPersonItem) {
        val where = when (val source = item.sources.first()) {
            CheckinEntity.SOURCE_CONTACTS -> "saved in my phone"
            else -> "wrote to me on ${ChatSources.label(source)}"
        }
        prefillAssistant("\"${item.name}\" ($where): ")
        setCheckinStatus(item.refs, CheckinEntity.STATUS_DONE)
    }

    /**
     * The check-in's "Already saved". Only the name is saved: its rows keep
     * their answers, so a recent chat with the person can still be asked about
     * under Talked to recently.
     */
    fun checkinLinkPerson(item: NewPersonItem, personId: Long) = mutate {
        val person = repository.addOtherName(personId, item.name)
        showMessage("Saved \"${item.name}\" as another name for ${if (person.isSelf) "you" else person.name}")
    }

    fun checkinAddNote(name: String, refs: List<String>) {
        prefillAssistant("About $name: ")
        if (refs.isNotEmpty()) setCheckinStatus(refs, CheckinEntity.STATUS_DONE)
    }

    fun setCheckinStatus(refs: List<String>, status: String) {
        viewModelScope.launch {
            try {
                checkins.setStatus(refs, status)
            } catch (error: Exception) {
                showMessage(error.message ?: "Could not save that answer")
            }
        }
    }

    fun skipAllNewPeople() {
        val people = checkinList.value.newPeople
        setCheckinStatus(people.flatMap { it.refs }, CheckinEntity.STATUS_NEVER)
        showMessage("Skipped ${people.size} people")
    }

    fun setRecordCheckinStatus(ref: String, status: String) {
        viewModelScope.launch {
            try {
                checkins.setRecordStatus(ref, status)
            } catch (error: Exception) {
                showMessage(error.message ?: "Could not save that answer")
            }
        }
    }

    // Record answers change the network, so they go through mutate() and the save marker.
    fun confirmNeedStillOpen(item: NeedEntity) = mutate { repository.confirmNeed(item) }

    fun closeNeedFromCheckin(item: NeedEntity) = mutate {
        repository.setNeedActive(item, false)
        showMessage("Moved to Closed on the Needs tab")
    }

    fun confirmPosition(item: AffiliationEntity) = mutate { repository.confirmAffiliation(item) }

    fun endPosition(item: AffiliationEntity) = mutate {
        repository.endAffiliation(item)
        showMessage("Marked as a past position. Tell the assistant on Today where they are now.")
    }

    fun setEveningReminder(enabled: Boolean, minutes: Int) {
        checkinSettingsStore.setEvening(enabled, minutes)
        refreshCheckinSettings()
        EveningCheckin.schedule(context, checkinSettingsStore.state, replace = true)
    }

    fun setContactsSource(enabled: Boolean) {
        checkinSettingsStore.setContacts(enabled)
        refreshCheckinSettings()
        if (enabled) refreshCheckinSources()
    }

    fun setChatsSource(enabled: Boolean) {
        checkinSettingsStore.setChats(enabled)
        refreshCheckinSettings()
    }

    /** Picks up contacts saved since the last look. Cheap: names only. */
    fun refreshCheckinSources() {
        if (!checkinSettingsStore.state.contactsEnabled) return
        viewModelScope.launch {
            try {
                checkins.refreshContacts()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // The address book was unreadable this time; the next look will try again.
            }
        }
    }

    private fun refreshCheckinSettings() {
        _checkinSettings.value = checkinSettingsStore.state
    }

    fun deleteFeedback(id: Long) {
        viewModelScope.launch {
            try {
                repository.deleteFeedback(id)
                saver.markDue()
                saver.schedule()
            } catch (error: Exception) {
                showMessage(error.message ?: "Could not delete the report")
            }
        }
    }

    fun clearAllFeedback() {
        viewModelScope.launch {
            try {
                repository.clearFeedback()
                // Deleting reports changes what the next save should write.
                saver.markDue()
                saver.schedule()
                showMessage("All assistant reports deleted")
            } catch (error: Exception) {
                showMessage(error.message ?: "Could not delete the reports")
            }
        }
    }

    fun saveNow() = saver.saveNow { showMessage(it) }

    /** The save held back because it removes many people's files, once the user confirmed that they are gone. */
    fun saveRemovingPeople() = saver.saveNow(allowRemovals = true) { showMessage(it) }

    /** For test builds: whether this one writes the notes repo's people folder and takes its drafts. */
    fun setTestBuildOwnsFolder(owns: Boolean) {
        saveStore.testBuildOwnsFolder = owns
        saver.refresh()
        saver.refreshFolderPeople()
        app.drafts.refresh()
    }

    /** Fills an empty People from the files in the notes repo, as on a new phone. */
    fun loadFromLife() {
        if (saver.state.value.busy) return
        viewModelScope.launch {
            if (repository.snapshot().people.isNotEmpty()) {
                showMessage("People already has people, so nothing was loaded")
                return@launch
            }
            saver.setBusy(true)
            try {
                val loaded = peopleInLife.load()
                repository.replaceAll(loaded.snapshot, loaded.feedback)
                // The assistant's Undo would point at rows that were just replaced.
                notes.assistant.clear()
                showMessage("Loaded ${loaded.snapshot.people.size} people from your notes repo")
            } catch (e: Exception) {
                showMessage(e.message ?: "Could not load people from your notes repo")
            } finally {
                saver.setBusy(false)
            }
        }
    }

    private fun mutate(block: suspend () -> Unit) {
        viewModelScope.launch {
            saver.markDue()
            try {
                block()
                saver.schedule()
            } catch (e: Exception) {
                showMessage(e.message ?: "Could not save the change")
            }
        }
    }

    companion object {
        private const val CHECKIN_REFRESH_MS = 60 * 60 * 1000L
    }
}
