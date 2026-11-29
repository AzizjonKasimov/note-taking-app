package com.azizjon.notes.people.life

import com.azizjon.notes.life.LifeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SaveUiState(
    val status: SaveStatus,
    /** Whether this build saves People to the notes repo: always, but a test build only once switched on. */
    val owns: Boolean,
    /** How many people's files the notes repo holds, once looked at. */
    val folderPeople: Int? = null,
    val busy: Boolean = false,
    /** How many people's files the last save would have removed, when it was held back for that; 0 otherwise. */
    val removalsWaiting: Int = 0,
    /** What the last look took in of changes made to the files elsewhere, in one line; null when nothing. */
    val lastTakeIn: String? = null,
)

/**
 * Saves People's records to the notes repo's people folder ([PeopleInLife.save]) a moment after
 * they change, for the whole app: the People tab changes records, and so does the assistant in the
 * Today box (from Notes 2.6), whose turns go on while no People screen is open. After each sync it
 * takes in what changed in the files elsewhere ([PeopleInLife.takeInChanges], from 2.7, when the
 * files became the master copy).
 */
class PeopleSaver(
    private val peopleInLife: PeopleInLife,
    private val saveStore: PeopleSaveState,
    private val scope: CoroutineScope,
    /** When the notes repo last synced, so each sync is followed by a look at the people folder. */
    syncs: Flow<Long>,
) {
    private val _state = MutableStateFlow(SaveUiState(saveStore.status, peopleInLife.owns))
    val state: StateFlow<SaveUiState> = _state.asStateFlow()

    private val saving = Mutex()
    private var job: Job? = null

    init {
        scope.launch { syncs.distinctUntilChanged().collect { takeIn() } }
    }

    /** Takes in the changes made to the people folder elsewhere, and saves when that leaves files to put back. */
    fun takeIn() {
        scope.launch {
            val took = runCatching { peopleInLife.takeInChanges() }.getOrNull() ?: return@launch
            if (took.anything) {
                _state.update { it.copy(lastTakeIn = took.describe()) }
                refreshFolderPeople()
            }
            if (took.saveDue || saveStore.status.saveNeeded) {
                markDue()
                schedule()
            }
        }
    }

    /** Marks a save due before a change, so one happens even if the app dies before it. */
    fun markDue() {
        saveStore.markSaveNeeded()
        refresh()
    }

    /** Saves shortly after a change, so a burst of changes is one commit. */
    fun schedule() {
        if (!peopleInLife.owns) return
        job?.cancel()
        job = scope.launch {
            delay(SAVE_DELAY_MS)
            perform(allowRemovals = false)
        }
    }

    /** Saves now; [onDone] hears how it went. [allowRemovals] is the user's go-ahead to remove many people's files. */
    fun saveNow(allowRemovals: Boolean = false, onDone: (String) -> Unit) {
        job?.cancel()
        job = scope.launch { onDone(perform(allowRemovals)) }
    }

    fun setBusy(busy: Boolean) {
        _state.update { it.copy(busy = busy) }
    }

    fun refresh() {
        _state.update { it.copy(status = saveStore.status, owns = peopleInLife.owns) }
    }

    fun refreshFolderPeople() {
        scope.launch {
            val count = runCatching { peopleInLife.folderPeople() }.getOrNull()
            _state.update { it.copy(folderPeople = count) }
        }
    }

    /** What happened, in words for the user. */
    private suspend fun perform(allowRemovals: Boolean): String = saving.withLock {
        setBusy(true)
        saveStore.markAttemptStarted()
        refresh()
        try {
            val saved = peopleInLife.save(allowRemovals)
            // Files changed elsewhere meanwhile wait for the next look, and this save stays due.
            if (saved.complete) saveStore.markSaved() else saveStore.markSaveNeeded()
            _state.update { it.copy(removalsWaiting = 0) }
            refresh()
            refreshFolderPeople()
            "Saved ${saved.people} people to your notes repo"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            val message = e.message ?: "Saving to your notes repo failed"
            saveStore.markFailed(message)
            _state.update { it.copy(removalsWaiting = (e as? PeopleRemovalException)?.removing ?: 0) }
            refresh()
            message
        } finally {
            setBusy(false)
        }
    }

    private companion object {
        const val SAVE_DELAY_MS = 1_500L
    }
}

/**
 * Drafts a session on the PC left in the notes repo (`people/drafts/`), oldest first. They wait in
 * the Today box from Notes 2.6, and come with a sync of the notes repo.
 */
class PcDrafts(
    private val peopleInLife: PeopleInLife,
    private val scope: CoroutineScope,
    life: LifeRepository,
) {
    private val _drafts = MutableStateFlow<List<InboxDraft>>(emptyList())
    val drafts: StateFlow<List<InboxDraft>> = _drafts.asStateFlow()

    init {
        scope.launch { life.sync.map { it.lastSyncAt }.distinctUntilChanged().collect { refresh() } }
    }

    /** Reads the drafts waiting in the phone's copy of the notes repo. */
    fun refresh() {
        scope.launch { _drafts.value = runCatching { peopleInLife.drafts() }.getOrDefault(emptyList()) }
    }

    /** Hides the draft at once, so a second tap cannot use it twice, then removes its file from the notes repo. */
    fun take(id: String): InboxDraft? {
        val draft = _drafts.value.firstOrNull { it.id == id } ?: return null
        _drafts.update { list -> list.filterNot { it.id == id } }
        scope.launch { runCatching { peopleInLife.takeDraft(id) } }
        return draft
    }
}
