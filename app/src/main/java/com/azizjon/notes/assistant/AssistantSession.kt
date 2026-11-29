package com.azizjon.notes.assistant

import android.graphics.Bitmap
import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.people.ai.ActionState
import com.azizjon.notes.people.ai.AgentTurnLog
import com.azizjon.notes.people.ai.AttachedPhoto
import com.azizjon.notes.people.ai.PendingAction
import com.azizjon.notes.people.ai.PendingItem
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.RowChange
import com.azizjon.notes.people.feedback.AiFeedbackLabel
import com.azizjon.notes.people.feedback.ReplySnapshot
import com.azizjon.notes.people.feedback.buildFeedback
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the people records add to the assistant's conversation. The app's is People's records, kept
 * in their files in the notes repo; tests pass their own.
 */
interface PeopleActions {
    /** Before the assistant changes People: a save of the people folder is due from then, even if the app dies. */
    fun changing()

    /** After People changed: the people folder is written to the notes repo shortly. */
    fun changed()

    /** Takes back what one reply changed in the people records, all together, or throws when something changed since. */
    suspend fun undo(rows: List<RowChange>)

    /** Carries out a delete or merge the user confirmed, and says what it did. */
    suspend fun carryOut(action: PendingAction): String

    /** Keeps a report of a wrong answer, which is saved with the people in the notes repo. */
    suspend fun report(feedback: AiFeedbackEntity)
}

/**
 * The conversation with the assistant since the app started: each message, how its turn went, and
 * each change it made, with Undo. It lives as long as the app does, so a turn goes on while the
 * user looks at a note or at People, and is kept in memory only.
 *
 * From Notes 2.6 it is the one assistant for everything: a reply can change the notes repo's files,
 * each change with an Undo of its own, and People's records ([PeopleResult]), whose rows undo
 * together, as in People since Network App, since one fact about a person often touches several
 * records. Deletes and merges of people wait on a card for the user.
 */
class AssistantSession(
    private val scope: CoroutineScope,
    private val assistant: Assistant,
    private val repo: AssistantRepo,
    private val choices: AssistantChoiceStore? = null,
    private val people: PeopleActions? = null,
    private val consent: AssistantConsent? = null,
    /** Keeps the app's process going while a turn runs, even if the user leaves the app (a foreground service). */
    private val holding: suspend (suspend () -> Unit) -> Unit = { it() },
    private val appVersion: () -> String = { "" },
    private val now: () -> LocalDateTime = LocalDateTime::now,
) {
    enum class UndoState { KEPT, UNDOING, UNDONE, CANNOT }

    data class ChangeItem(val change: AssistantChange, val undo: UndoState = UndoState.KEPT)

    /** What one reply did to the people records. */
    data class PeopleResult(
        /** One readable line per write, for the card. */
        val saved: List<String> = emptyList(),
        /** Every row written, for the one Undo. */
        val rows: List<RowChange> = emptyList(),
        /** The same writes with record addresses, replayed with a follow-up. */
        val memory: List<String> = emptyList(),
        val pending: List<PendingItem> = emptyList(),
        /** People read or changed, for links to them under the reply. */
        val people: List<Long> = emptyList(),
        /** The people tool calls, contact values removed, for a report. */
        val calls: List<String> = emptyList(),
        val undo: UndoState = UndoState.KEPT,
        /** Why Undo was refused, once it was. */
        val undoError: String? = null,
    ) {
        val canUndo: Boolean get() = rows.isNotEmpty() && undo == UndoState.KEPT

        companion object {
            fun of(log: AgentTurnLog) = PeopleResult(
                saved = log.saved.toList(),
                rows = log.changes.toList(),
                memory = log.memory.toList(),
                pending = log.pending.map { PendingItem(it) },
                people = log.people.toList(),
                calls = log.calls.toList(),
            )
        }
    }

    sealed interface Status {
        data class Working(val progress: String) : Status
        data object Done : Status
        data class Failed(val error: String) : Status
        data object Stopped : Status
    }

    data class Exchange(
        val id: Long,
        val message: String,
        val status: Status,
        val reply: String? = null,
        val changes: List<ChangeItem> = emptyList(),
        val people: PeopleResult = PeopleResult(),
        /** Where the message was saved in the inbox, when the user chose that after a failure. */
        val savedTo: String? = null,
        /** The model and thinking level it ran with, as the box showed them. */
        val ranWith: String? = null,
        val hidden: Boolean = false,
        /** How many photos went with the message; only their thumbnails are kept, in memory. */
        val photos: Int = 0,
        val thumbnails: List<Bitmap> = emptyList(),
        /** The label of the user's report on this reply, once there is one. */
        val reported: String? = null,
    ) {
        val canReport: Boolean get() = reported == null && (status == Status.Done || status is Status.Failed)
    }

    enum class SendResult { SENT, BUSY, EMPTY, NEEDS_CONSENT }

    private val _exchanges = MutableStateFlow<List<Exchange>>(emptyList())
    val exchanges: StateFlow<List<Exchange>> = _exchanges.asStateFlow()

    val configured: Boolean get() = assistant.configured

    /** The model and thinking level the next message runs with. */
    val choice: StateFlow<AssistantChoice> = choices?.choice ?: MutableStateFlow(AssistantChoice.DEFAULT).asStateFlow()

    fun choose(choice: AssistantChoice) {
        choices?.set(choice)
    }

    /** Whether the user has let the assistant read their notes and people, asked once (from 2.6). */
    val consented: StateFlow<Boolean> = consent?.allowed ?: MutableStateFlow(true).asStateFlow()

    fun allow() {
        consent?.set(true)
    }

    fun revoke() {
        consent?.set(false)
    }

    private var job: Job? = null
    private var nextId = 1L

    val running: Boolean get() = job?.isActive == true

    /**
     * Starts a turn for [message] and the [photos] that go with it. Nothing starts while a turn
     * runs, with nothing to send, or before the user has allowed the assistant to read.
     */
    fun send(message: String, photos: List<AttachedPhoto> = emptyList()): SendResult {
        val text = message.trim()
        if (text.isEmpty() && photos.isEmpty()) return SendResult.EMPTY
        if (running) return SendResult.BUSY
        if (!consented.value) return SendResult.NEEDS_CONSENT
        val id = nextId++
        val earlier = _exchanges.value
            .filter { it.status == Status.Done || it.changes.isNotEmpty() || it.people.saved.isNotEmpty() }
            .takeLast(MAX_EARLIER)
            .map { e ->
                AssistantPrompt.Earlier(
                    message = AssistantPrompt.userLine(e.message, e.photos),
                    reply = e.reply,
                    changes = e.changes.filter { it.undo != UndoState.UNDONE }.map { it.change.summary },
                    people = if (e.people.undo == UndoState.UNDONE) emptyList() else e.people.memory,
                )
            }
        val picked = choice.value
        _exchanges.update { list ->
            list + Exchange(
                id = id,
                message = text,
                status = Status.Working(Assistant.THINKING),
                ranWith = picked.label,
                photos = photos.size,
                thumbnails = photos.map(AttachedPhoto::thumbnail),
            )
        }
        val log = TurnLog()
        val jpegs = photos.map(AttachedPhoto::jpeg)
        job = scope.launch {
            try {
                holding {
                    val outcome = assistant.run(text, earlier, log, picked, jpegs) { progress ->
                        update(id) {
                            it.copy(status = Status.Working(progress), changes = merged(it.changes, log.changes), people = PeopleResult.of(log.people))
                        }
                    }
                    update(id) {
                        it.copy(
                            status = outcome.error?.let(Status::Failed) ?: Status.Done,
                            reply = outcome.reply,
                            changes = merged(it.changes, outcome.changes),
                            people = PeopleResult.of(log.people),
                        )
                    }
                }
            } catch (stopped: CancellationException) {
                update(id) { it.copy(status = Status.Stopped, changes = merged(it.changes, log.changes), people = PeopleResult.of(log.people)) }
                throw stopped
            } finally {
                if (log.people.changes.isNotEmpty()) people?.changed()
            }
        }
        return SendResult.SENT
    }

    fun stop() {
        job?.cancel()
    }

    /** Hides an exchange's card; it still counts as context for the next message. */
    fun dismiss(id: Long) = update(id) { it.copy(hidden = true) }

    /** Forgets the conversation, as when People's records were replaced and its Undo would point at rows that are gone. */
    fun clear() {
        job?.cancel()
        _exchanges.value = emptyList()
    }

    /** Takes back one change to the files, keeping later edits to other lines. */
    fun undo(id: Long, index: Int) {
        val item = find(id)?.changes?.getOrNull(index) ?: return
        if (item.undo != UndoState.KEPT) return
        setUndo(id, index, UndoState.UNDOING)
        scope.launch {
            var undone = false
            runCatching {
                repo.commitEdit { read ->
                    val files = Undo.revert(item.change, read) ?: return@commitEdit null
                    undone = true
                    FileEdit("${AssistantTools.COMMIT_PREFIX}undo: ${item.change.summary}", files)
                }
            }
            setUndo(id, index, if (undone) UndoState.UNDONE else UndoState.CANNOT)
        }
    }

    /**
     * Puts back everything one reply saved in the people records, all or nothing. It refuses when
     * something was edited since, rather than overwrite the newer version; the card then says so.
     */
    fun undoPeople(id: Long) {
        val actions = people ?: return
        val result = find(id)?.people?.takeIf { it.canUndo } ?: return
        setPeople(id) { it.copy(undo = UndoState.UNDOING) }
        scope.launch {
            actions.changing()
            val error = try {
                actions.undo(result.rows)
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                e.message ?: "Undo failed. Nothing was changed."
            }
            setPeople(id) { if (error == null) it.copy(undo = UndoState.UNDONE) else it.copy(undo = UndoState.CANNOT, undoError = error) }
            if (error == null) actions.changed()
        }
    }

    /** Carries out a delete or merge of people that the user just confirmed on its card. */
    fun confirm(id: Long, actionId: String) {
        val actions = people ?: return
        val item = find(id)?.people?.pending?.firstOrNull { it.action.id == actionId && it.state == ActionState.PENDING } ?: return
        setAction(id, actionId, ActionState.WORKING, null)
        scope.launch {
            actions.changing()
            try {
                val outcome = actions.carryOut(item.action)
                setAction(id, actionId, ActionState.DONE, outcome)
                actions.changed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                setAction(id, actionId, ActionState.FAILED, e.message ?: "That could not be done. Nothing was changed.")
            }
        }
    }

    /** The user kept what a delete or merge would have removed. */
    fun keep(id: Long, actionId: String) {
        val item = find(id)?.people?.pending?.firstOrNull { it.action.id == actionId } ?: return
        if (item.state == ActionState.PENDING) setAction(id, actionId, ActionState.KEPT, "Kept.")
    }

    /**
     * Keeps a report that a reply was wrong, with a copy of the message and of everything the reply
     * did, so it can be looked at later on the PC. It is saved with the people in the notes repo.
     */
    fun report(id: Long, label: AiFeedbackLabel, note: String) {
        val actions = people ?: return
        val e = find(id)?.takeIf { it.canReport } ?: return
        val failed = e.status as? Status.Failed
        val reply = ReplySnapshot(
            text = failed?.error ?: e.reply.orEmpty(),
            failed = failed != null,
            fileChanges = e.changes.map { c ->
                "${c.change.summary} (${c.change.paths.joinToString()})" + if (c.undo == UndoState.UNDONE) ", undone" else ""
            },
            saved = e.people.saved,
            undone = e.people.undo == UndoState.UNDONE,
            undoError = e.people.undoError,
            pending = e.people.pending,
            calls = e.people.calls,
        )
        update(id) { it.copy(reported = label.id) }
        scope.launch {
            actions.changing()
            try {
                actions.report(buildFeedback(reply, AssistantPrompt.userLine(e.message, e.photos), label, note, appVersion()))
                actions.changed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                update(id) { it.copy(reported = null) }
            }
        }
    }

    /** Saves a message the assistant could not handle as a note of its own in the inbox folder. */
    fun saveToInbox(id: Long) {
        val exchange = find(id) ?: return
        if (exchange.savedTo != null || exchange.message.isBlank()) return
        scope.launch {
            var path: String? = null
            runCatching {
                repo.commitEdit { read ->
                    val stamp = now().format(INBOX_NAME)
                    var candidate = "$INBOX/$stamp.md"
                    var n = 2
                    while (read(candidate) != null) candidate = "$INBOX/$stamp-${n++}.md"
                    path = candidate
                    FileEdit(
                        "${AssistantTools.COMMIT_PREFIX}saved to the inbox: ${exchange.message.take(60)}",
                        mapOf(candidate to exchange.message.trim() + "\n"),
                    )
                }
            }
            path?.let { saved -> update(id) { it.copy(savedTo = saved) } }
        }
    }

    private fun find(id: Long): Exchange? = _exchanges.value.firstOrNull { it.id == id }

    private fun setUndo(id: Long, index: Int, state: UndoState) = update(id) { e ->
        e.copy(changes = e.changes.mapIndexed { i, c -> if (i == index) c.copy(undo = state) else c })
    }

    private fun setPeople(id: Long, change: (PeopleResult) -> PeopleResult) = update(id) { it.copy(people = change(it.people)) }

    private fun setAction(id: Long, actionId: String, state: ActionState, outcome: String?) = setPeople(id) { result ->
        result.copy(pending = result.pending.map { if (it.action.id == actionId) it.copy(state = state, outcome = outcome) else it })
    }

    private fun update(id: Long, change: (Exchange) -> Exchange) {
        _exchanges.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    /** The turn's changes, keeping the undo state of those already shown. */
    private fun merged(shown: List<ChangeItem>, changes: List<AssistantChange>): List<ChangeItem> =
        changes.mapIndexed { i, change -> shown.getOrNull(i)?.takeIf { it.change == change } ?: ChangeItem(change) }

    companion object {
        /** How many earlier messages go with a new one, for follow-ups. */
        const val MAX_EARLIER = 4
        const val INBOX = "inbox"
        private val INBOX_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")
    }
}
