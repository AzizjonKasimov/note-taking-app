package com.azizjon.notes.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.azizjon.notes.NotesApplication
import com.azizjon.notes.life.Pages
import com.azizjon.notes.life.TextMerge
import com.azizjon.notes.people.data.NetworkRepository
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.followup.KeepInTouch
import com.azizjon.notes.people.followup.KeepInTouchActions
import com.azizjon.notes.reminders.ChangeResult
import com.azizjon.notes.reminders.Digest
import com.azizjon.notes.reminders.EventFiles
import com.azizjon.notes.reminders.Item
import com.azizjon.notes.reminders.ItemKind
import com.azizjon.notes.reminders.ItemRef
import com.azizjon.notes.reminders.Priority
import com.azizjon.notes.reminders.ReminderEdits
import com.azizjon.notes.reminders.ReminderPlan
import com.azizjon.notes.reminders.Reminders
import com.azizjon.notes.reminders.Upcoming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

sealed interface TodayState {
    data object Loading : TodayState
    data object NoList : TodayState

    /**
     * [allLate] holds every late task once he asked to see the older ones too; [files], the files
     * each event names on its `open:` lines, by the event's line.
     */
    class Ready(
        val up: Upcoming,
        val digest: Digest,
        val day: LocalDate,
        val clash: Boolean,
        val allLate: List<Item>?,
        val files: Map<Int, List<EventFile>> = emptyMap(),
    ) : TodayState
}

/**
 * A file an event names on an `open:` line ([EventFiles]), as Today shows it: [page] opens in the
 * guide viewer, the rest in the read view; [missing] is a file the phone's copy of the repo lacks.
 */
class EventFile(val path: String, val title: String, val page: Boolean, val missing: Boolean) {
    companion object {
        /** [path] as Today shows it, named by its title in [titles] (the notes list's) when it has one. */
        fun of(path: String, titles: Map<String, String>): EventFile {
            val page = Pages.isPage(path)
            val title = titles[path] ?: path.substringAfterLast('/').substringBeforeLast('.')
            // Every Markdown file and listed page is in the notes list; another page may still be there.
            val missing = path !in titles && (!page || Pages.isListed(path))
            return EventFile(path, title, page, missing)
        }
    }
}

/** A line for the snackbar, with a way to undo the change when there is one. */
class TodayMessage(val text: String, val undo: (() -> Unit)? = null)

/**
 * The Today screen: what the morning reminder lists, kept live, and the changes made there; and from
 * 2.14 who to keep in touch with, from People's records.
 */
class TodayViewModel(
    private val reminders: Reminders,
    people: NetworkRepository,
    private val keepInTouch: KeepInTouchActions,
) : ViewModel() {
    private val day = MutableStateFlow(LocalDate.now())
    private val showAllLate = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<TodayMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<TodayMessage> = _messages.asSharedFlow()

    val state: StateFlow<TodayState> =
        combine(reminders.listText, reminders.indexRead, day, showAllLate, reminders.fileTitles) { text, read, today, allLate, titles ->
            when {
                text == null && !read -> TodayState.Loading
                text == null -> TodayState.NoList
                else -> {
                    val up = ReminderPlan.parseUpcoming(text)
                    val digest = ReminderPlan.digest(up, today)
                    TodayState.Ready(
                        up = up,
                        digest = digest,
                        day = today,
                        clash = TextMerge.hasConflict(text),
                        allLate = if (allLate) lateTasks(up, digest) else null,
                        files = up.events
                            .associate { ev -> ev.line to EventFiles.of(up, ev).map { EventFile.of(it, titles) } }
                            .filterValues { it.isNotEmpty() },
                    )
                }
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodayState.Loading)

    /** Everyone due to be contacted again today, longest overdue first; Today shows the first few. */
    val dueToKeepInTouch: StateFlow<List<KeepInTouch.Status>> =
        combine(people.observeSnapshot(), day) { snapshot, today -> KeepInTouch.due(snapshot, today, ZoneId.systemDefault()) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // Today moves on at midnight while the screen stays open.
        viewModelScope.launch {
            while (true) {
                val now = LocalDateTime.now()
                delay(Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toMillis() + 1_000)
                day.value = LocalDate.now()
            }
        }
    }

    val remindersOn: Boolean get() = reminders.enabled
    val warnings: List<String> get() = reminders.warnings

    /** The screen came back: the day may have changed. */
    fun onResume() {
        day.value = LocalDate.now()
    }

    fun toggleAllLate() = showAllLate.update { !it }

    fun done(up: Upcoming, item: Item) = mark(up, item, 'x', "Done")

    fun skip(up: Upcoming, item: Item) = mark(up, item, '-', "Skipped")

    fun move(up: Upcoming, item: Item, to: LocalDate) {
        val ref = ReminderEdits.ref(up, item)
        val label = ReminderPlan.label(item)
        val from = item.date
        viewModelScope.launch {
            when (val result = reminders.move(ref, label, to)) {
                ChangeResult.DONE -> {
                    val after = ReminderEdits.move(ref.raw, ItemRef(0, ref.raw), to)?.let { ItemRef(ref.line, it) }
                    val undo = if (after != null && from != null) ({ moveBack(after, label, from) }) else null
                    _messages.emit(TodayMessage("Moved to ${ReminderPlan.fmtDay(to)}: ${ReminderPlan.plainText(item)}", undo))
                }
                else -> _messages.emit(problem(result))
            }
        }
    }

    /** Marks the item "do first" or "can wait", or takes its mark away ([Priority.NORMAL]). */
    fun setPriority(up: Upcoming, item: Item, priority: Priority) {
        val ref = ReminderEdits.ref(up, item)
        val label = ReminderPlan.label(item)
        val before = item.priority
        viewModelScope.launch {
            when (val result = reminders.setPriority(ref, label, priority)) {
                ChangeResult.DONE -> {
                    val after = ReminderEdits.setPriority(ref.raw, ItemRef(0, ref.raw), priority)?.let { ItemRef(ref.line, it) }
                    val verb = when (priority) {
                        Priority.FIRST -> "Do first"
                        Priority.WAIT -> "Can wait"
                        Priority.NORMAL -> "Mark taken off"
                    }
                    _messages.emit(TodayMessage("$verb: ${ReminderPlan.plainText(item)}", after?.let { { priorityBack(it, label, before) } }))
                }
                else -> _messages.emit(problem(result))
            }
        }
    }

    // ---- Keeping in touch (2.14) ----

    fun reachedOut(person: PersonEntity) = keepInTouchChange { keepInTouch.done(person) }

    fun later(person: PersonEntity) = keepInTouchChange { keepInTouch.later(person) }

    fun ideas(person: PersonEntity) = keepInTouch.ideas(person)

    /** Each tap is a commit of that person's file; the snackbar says what changed, with Undo. */
    private fun keepInTouchChange(change: suspend () -> KeepInTouchActions.Outcome) {
        viewModelScope.launch {
            val outcome = try {
                change()
            } catch (e: Exception) {
                _messages.emit(TodayMessage(e.message ?: "Could not save that."))
                return@launch
            }
            _messages.emit(
                TodayMessage(outcome.text) {
                    viewModelScope.launch {
                        try {
                            outcome.undo()
                        } catch (e: Exception) {
                            _messages.emit(TodayMessage(e.message ?: "Could not undo that."))
                        }
                    }
                },
            )
        }
    }

    /** Ticks a question and keeps the answer in the list's inbox, for the next Claude session. */
    fun answer(up: Upcoming, item: Item, answer: String) {
        val ref = ReminderEdits.ref(up, item)
        viewModelScope.launch {
            when (val result = reminders.answer(ref, ReminderPlan.label(item), answer)) {
                ChangeResult.DONE -> _messages.emit(TodayMessage("Answer saved. The next Claude session puts it where it belongs."))
                else -> _messages.emit(problem(result))
            }
        }
    }

    private fun mark(up: Upcoming, item: Item, mark: Char, verb: String) {
        val ref = ReminderEdits.ref(up, item)
        val label = ReminderPlan.label(item)
        val before = item.mark
        viewModelScope.launch {
            when (val result = reminders.setMark(ref, label, mark)) {
                ChangeResult.DONE -> {
                    val after = ReminderEdits.setMark(ref.raw, ItemRef(0, ref.raw), mark)?.let { ItemRef(ref.line, it) }
                    _messages.emit(TodayMessage("$verb: ${ReminderPlan.plainText(item)}", after?.let { { markBack(it, label, before) } }))
                }
                else -> _messages.emit(problem(result))
            }
        }
    }

    private fun markBack(ref: ItemRef, label: String, mark: Char) {
        viewModelScope.launch {
            reminders.setMark(ref, label, mark).takeIf { it != ChangeResult.DONE }?.let { _messages.emit(problem(it)) }
        }
    }

    private fun priorityBack(ref: ItemRef, label: String, priority: Priority) {
        viewModelScope.launch {
            reminders.setPriority(ref, label, priority).takeIf { it != ChangeResult.DONE }?.let { _messages.emit(problem(it)) }
        }
    }

    private fun moveBack(ref: ItemRef, label: String, to: LocalDate) {
        viewModelScope.launch {
            reminders.move(ref, label, to).takeIf { it != ChangeResult.DONE }?.let { _messages.emit(problem(it)) }
        }
    }

    private fun problem(result: ChangeResult) = TodayMessage(
        when (result) {
            ChangeResult.NOT_FOUND -> "That item changed in the meantime, so nothing changed. Look at it again."
            ChangeResult.CLASH -> "The list holds both the phone's and the PC's version of some lines. Settle that first."
            ChangeResult.NO_LIST -> "This repo has no reminder list."
            ChangeResult.DONE -> ""
        },
    )

    companion object {
        /** Every late task, oldest first, for "Show older": all but those under "Do first" and "Can wait". */
        fun lateTasks(up: Upcoming, digest: Digest): List<Item> {
            val elsewhere = (digest.first + digest.wait).toSet()
            return up.items
                .filter { it.open && it.kind != ItemKind.ASK && it.event?.cancelled != true && (it.date?.isBefore(digest.day) == true) }
                .filter { it !in elsewhere }
                .sortedBy { it.date }
        }

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as NotesApplication
                TodayViewModel(app.reminders, app.people.repository, app.keepInTouch)
            }
        }
    }
}
