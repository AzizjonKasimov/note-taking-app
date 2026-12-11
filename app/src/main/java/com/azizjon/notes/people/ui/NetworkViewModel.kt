package com.azizjon.notes.people.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.azizjon.notes.NotesApplication
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.followup.KeepInTouch
import com.azizjon.notes.people.followup.KeepInTouchActions
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A line for the People tab's snackbar, with a way to take the change back. */
class PeopleMessage(val text: String, val undo: (() -> Unit)? = null)

/**
 * The People tab (from 2.14, keep-in-touch reminders): everyone in People by when they are due to be
 * contacted again, and each person's page. Its changes are Done, Later, and how often
 * ([KeepInTouchActions]); everything else about a person changes through the assistant on Today.
 */
class NetworkViewModel(application: Application) : AndroidViewModel(application) {
    private val notes = application as NotesApplication
    private val repository = notes.people.repository
    private val actions: KeepInTouchActions = notes.keepInTouch

    val snapshot: StateFlow<NetworkSnapshot> = repository.observeSnapshot().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        NetworkSnapshot(),
    )

    /** Today's date, moved on when the tab shows again. */
    private val day = MutableStateFlow(LocalDate.now())
    val today: StateFlow<LocalDate> = day.asStateFlow()

    val overview: StateFlow<KeepInTouch.Overview> =
        combine(snapshot, day) { network, today -> KeepInTouch.overview(network, today, ZoneId.systemDefault()) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), KeepInTouch.Overview(emptyList(), emptyList(), emptyList()))

    private val _messages = MutableSharedFlow<PeopleMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<PeopleMessage> = _messages.asSharedFlow()

    /** A person another part of the app asked to open: a link under the assistant's reply, or a card on Today. */
    private val _requestedPerson = MutableStateFlow<Long?>(null)
    val requestedPerson: StateFlow<Long?> = _requestedPerson.asStateFlow()

    fun onResume() {
        day.value = LocalDate.now()
    }

    fun openPerson(personId: Long) {
        _requestedPerson.value = personId
    }

    fun clearRequestedPerson() {
        _requestedPerson.value = null
    }

    fun reachedOut(person: PersonEntity) = change { actions.done(person) }

    fun later(person: PersonEntity) = change { actions.later(person) }

    fun setEvery(person: PersonEntity, days: Int) = change { actions.setEvery(person, days) }

    fun ideas(person: PersonEntity) = actions.ideas(person)

    /** Each change is a commit of that person's file when it returns; one that cannot be written says why. */
    private fun change(block: suspend () -> KeepInTouchActions.Outcome) {
        viewModelScope.launch {
            val outcome = try {
                block()
            } catch (e: Exception) {
                _messages.emit(PeopleMessage(e.message ?: "Could not save the change"))
                return@launch
            }
            _messages.emit(
                PeopleMessage(outcome.text) {
                    viewModelScope.launch {
                        try {
                            outcome.undo()
                        } catch (e: Exception) {
                            _messages.emit(PeopleMessage(e.message ?: "Could not undo that"))
                        }
                    }
                },
            )
        }
    }
}
