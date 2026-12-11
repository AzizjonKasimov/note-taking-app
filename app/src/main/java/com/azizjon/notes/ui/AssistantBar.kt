package com.azizjon.notes.ui

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.azizjon.notes.R
import com.azizjon.notes.assistant.AssistantChoice
import com.azizjon.notes.assistant.AssistantComposer
import com.azizjon.notes.assistant.AssistantEffort
import com.azizjon.notes.assistant.AssistantModel
import com.azizjon.notes.assistant.AssistantSession
import com.azizjon.notes.assistant.AssistantSession.SendResult
import com.azizjon.notes.assistant.AssistantSession.Status
import com.azizjon.notes.assistant.AssistantSession.UndoState
import com.azizjon.notes.assistant.GatewayClient
import com.azizjon.notes.people.ai.PhotoLimits
import com.azizjon.notes.people.feedback.AiFeedbackLabel
import com.azizjon.notes.people.followup.KeepInTouch
import com.azizjon.notes.people.life.PcDrafts
import com.azizjon.notes.people.ui.AttachedPhotosRow
import com.azizjon.notes.people.ui.FeedbackDialog
import com.azizjon.notes.people.ui.PcDraftCard
import com.azizjon.notes.people.ui.PeopleChanges
import com.azizjon.notes.people.ui.PhotoButton
import com.azizjon.notes.people.ui.SentPhotosRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The "tell me anything" box at the bottom of Today, above the tabs: what the user types, says, or
 * photographs goes to the one assistant (from Notes 2.6), which files it in the notes repo or on the
 * people it is about. The latest exchange shows above the box (the earlier ones on request), with
 * each change and its Undo, People's changes with theirs, and deletes and merges waiting for a tap.
 * Drafts from the PC wait above the box. While the keyboard is open, Android slides the screen up to
 * keep the box in sight (the window's adjustPan); padding the box for the keyboard as well would
 * lift it twice.
 */
@Composable
fun AssistantBar(
    session: AssistantSession,
    composer: AssistantComposer,
    drafts: PcDrafts,
    personName: (Long) -> String?,
    onOpenPerson: (Long) -> Unit,
    onOpenFile: (String) -> Unit,
    onOpenSettings: () -> Unit,
    tabs: @Composable () -> Unit,
) {
    val exchanges by session.exchanges.collectAsStateWithLifecycle()
    val choice by session.choice.collectAsStateWithLifecycle()
    val text by composer.text.collectAsStateWithLifecycle()
    val photos by composer.photos.collectAsStateWithLifecycle()
    val preparing by composer.preparing.collectAsStateWithLifecycle()
    val notice by composer.notice.collectAsStateWithLifecycle()
    val focusRequested by composer.focusRequested.collectAsStateWithLifecycle()
    val sendRequested by composer.sendRequested.collectAsStateWithLifecycle()
    val waiting by drafts.drafts.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    var talking by remember { mutableStateOf(false) }
    val startTalking = rememberMicStarter { talking = true }
    var showEarlier by rememberSaveable { mutableStateOf(false) }
    var needKey by remember { mutableStateOf(false) }
    var askConsent by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf<AssistantSession.Exchange?>(null) }
    val shown = exchanges.filterNot { it.hidden }
    val working = shown.lastOrNull()?.status is Status.Working
    val focus = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    // Held as a TextFieldValue so text put in from elsewhere (a share, a PC draft)
    // leaves the cursor at its end, ready to type on.
    var field by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    LaunchedEffect(text) {
        if (field.text != text) field = TextFieldValue(text, TextRange(text.length))
    }
    LaunchedEffect(focusRequested) {
        if (focusRequested) {
            runCatching { focusRequester.requestFocus() }
            composer.focused()
        }
    }

    fun send() {
        if (!session.configured) {
            needKey = true
            return
        }
        needKey = false
        if (preparing > 0) {
            composer.showNotice("Still getting the photos ready. Try again in a moment.")
            return
        }
        when (session.send(composer.text.value, composer.photos.value)) {
            SendResult.SENT -> {
                // The keyboard steps aside first, so the reply and Today show. Losing focus hands
                // the box's text back once more when a word is still being typed (Samsung's
                // keyboard, Korean), which put the sent message back in the box and in its saved
                // draft; so the box is emptied only after that.
                focus.clearFocus()
                composer.clearSent()
                field = TextFieldValue()
            }
            SendResult.NEEDS_CONSENT -> askConsent = true
            SendResult.BUSY, SendResult.EMPTY -> Unit
        }
    }

    /**
     * Sends a message a button asked for, such as a keep-in-touch reminder's Ideas, leaving the box
     * as it is. The message stays with the composer until it is sent, or dropped, so it outlives
     * this screen being rebuilt while the permission question is open.
     */
    fun sendFromButton(message: String) {
        if (!session.configured) {
            needKey = true
            composer.sendHandled()
            return
        }
        needKey = false
        when (session.send(message)) {
            SendResult.SENT -> {
                composer.sendHandled()
                showEarlier = false
                focus.clearFocus()
            }
            SendResult.NEEDS_CONSENT -> askConsent = true
            SendResult.BUSY -> {
                composer.sendHandled()
                composer.showNotice("The assistant is still on your last message. Try again when it is done.")
            }
            SendResult.EMPTY -> composer.sendHandled()
        }
    }

    // Runs again once the permission question closes, so an allowed message goes out then.
    LaunchedEffect(sendRequested, askConsent) {
        if (askConsent) return@LaunchedEffect
        composer.sendRequested.value?.let(::sendFromButton)
    }

    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth()) {
            if (needKey) {
                LineCard("To use the assistant, add your AI gateway key in Settings.", action = "Settings" to onOpenSettings) { needKey = false }
            }
            notice?.let { LineCard(it, action = null, onClose = composer::clearNotice) }
            if (shown.isNotEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = if (showEarlier) 440.dp else 280.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (shown.size > 1) {
                        TextButton(
                            onClick = { showEarlier = !showEarlier },
                            modifier = Modifier.padding(start = 4.dp),
                        ) { Text(if (showEarlier) "Hide earlier" else "Earlier (${shown.size - 1})") }
                    }
                    val visible = if (showEarlier) shown else shown.takeLast(1)
                    visible.forEachIndexed { i, exchange ->
                        if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        ExchangeCard(
                            exchange = exchange,
                            personName = personName,
                            onStop = session::stop,
                            onClose = { session.dismiss(exchange.id) },
                            onUndo = { index -> session.undo(exchange.id, index) },
                            onUndoPeople = { session.undoPeople(exchange.id) },
                            onConfirm = { actionId -> session.confirm(exchange.id, actionId) },
                            onKeep = { actionId -> session.keep(exchange.id, actionId) },
                            onOpenPerson = onOpenPerson,
                            onRetry = {
                                if (!session.running) {
                                    session.dismiss(exchange.id)
                                    session.send(exchange.message)
                                }
                            },
                            onSaveToInbox = { session.saveToInbox(exchange.id) },
                            onReport = { reporting = exchange },
                            onOpenFile = onOpenFile,
                            onOpenSettings = onOpenSettings,
                        )
                    }
                }
            }
            waiting.firstOrNull()?.let { draft ->
                PcDraftCard(
                    draft = draft,
                    count = waiting.size,
                    canSend = !working && text.isBlank() && photos.isEmpty() && preparing == 0,
                    busy = working,
                    onSend = {
                        // Through the box, so a missing key or permission leaves it there rather than losing it.
                        drafts.take(draft.id)?.let { taken ->
                            composer.setText(taken.text)
                            send()
                        }
                    },
                    onEdit = {
                        val typed = text.trimEnd()
                        val combined = if (typed.isEmpty()) draft.text else "$typed\n${draft.text}"
                        if (combined.length > AssistantComposer.MAX_CHARACTERS) {
                            composer.showNotice("That draft does not fit after what you typed. Send or clear your message first.")
                        } else {
                            drafts.take(draft.id)
                            composer.setText(combined)
                            runCatching { focusRequester.requestFocus() }
                        }
                    },
                    onDiscard = { drafts.take(draft.id) },
                )
            }
            // The model and thinking level, as in the Claude app; picked here and kept between uses.
            TextButton(
                onClick = { picking = true },
                modifier = Modifier.padding(start = 8.dp, top = 2.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(choice.label, style = MaterialTheme.typography.labelLarge)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "Change the model or thinking level")
            }
            if (photos.isNotEmpty() || preparing > 0) {
                Row(Modifier.padding(start = 16.dp, bottom = 4.dp)) {
                    AttachedPhotosRow(photos, preparing, enabled = !working, onRemove = composer::removePhoto)
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PhotoButton(
                    enabled = !working && photos.size + preparing < PhotoLimits.MAX_PHOTOS,
                    onPicked = { composer.attach(it) },
                    onCaptured = { composer.attach(listOf(it), fromCamera = true) },
                    newCaptureUri = composer::newCaptureUri,
                )
                OutlinedTextField(
                    value = field,
                    onValueChange = {
                        if (it.text.length <= AssistantComposer.MAX_CHARACTERS) {
                            field = it
                            composer.setText(it.text)
                        }
                    },
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    placeholder = { Text("Tell me anything") },
                    shape = RoundedCornerShape(24.dp),
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                IconButton(onClick = startTalking) {
                    Icon(painterResource(R.drawable.ic_mic), contentDescription = "Say it")
                }
                IconButton(
                    enabled = (text.isNotBlank() || photos.isNotEmpty()) && preparing == 0 && !working,
                    onClick = ::send,
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
            tabs()
        }
    }

    if (picking) {
        ChoiceSheet(choice = choice, onChoose = session::choose, onDismiss = { picking = false })
    }

    if (talking) {
        // What is said lands in the box, to be checked before it goes (the user's choice, 2026-11-26).
        VoiceDialog(
            onText = { said -> composer.setText(listOf(composer.text.value.trim(), said.trim()).filter { it.isNotEmpty() }.joinToString(" ")) },
            onClose = { talking = false },
        )
    }

    if (askConsent) {
        ConsentDialog(
            onAllow = {
                askConsent = false
                session.allow()
                // A button's message waiting with the composer goes out from the effect above.
                if (composer.sendRequested.value == null) send()
            },
            onDismiss = {
                askConsent = false
                composer.sendHandled()
                composer.showNotice("The assistant needs that permission. Today, your notes, and People work without it.")
            },
        )
    }

    reporting?.let { exchange ->
        FeedbackDialog(
            responsePreview = (exchange.status as? Status.Failed)?.error ?: exchange.reply.orEmpty(),
            onDismiss = { reporting = null },
            onSubmit = { label: AiFeedbackLabel, note: String ->
                reporting = null
                session.report(exchange.id, label, note)
            },
        )
    }
}

@Composable
private fun ExchangeCard(
    exchange: AssistantSession.Exchange,
    personName: (Long) -> String?,
    onStop: () -> Unit,
    onClose: () -> Unit,
    onUndo: (Int) -> Unit,
    onUndoPeople: () -> Unit,
    onConfirm: (String) -> Unit,
    onKeep: (String) -> Unit,
    onOpenPerson: (Long) -> Unit,
    onRetry: () -> Unit,
    onSaveToInbox: () -> Unit,
    onReport: () -> Unit,
    onOpenFile: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val status = exchange.status
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)) {
        if (exchange.thumbnails.isNotEmpty()) SentPhotosRow(exchange.thumbnails)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                exchange.message.ifBlank { if (exchange.photos == 1) "A photo" else "${exchange.photos} photos" },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (status is Status.Working) {
                TextButton(onClick = onStop) { Text("Stop") }
            } else {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Hide") }
            }
        }
        exchange.ranWith?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
        when (status) {
            is Status.Working -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    status.progress + "…",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Status.Done -> exchange.reply?.let {
                // Held down, it picks a word, and the handles take in any part to copy.
                SelectionContainer {
                    Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 12.dp))
                }
            }
            Status.Stopped -> Text("Stopped.", style = MaterialTheme.typography.bodyMedium)
            is Status.Failed -> {
                Text(
                    status.error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (status.error == GatewayClient.NO_KEY) {
                        TextButton(onClick = onOpenSettings) { Text("Open Settings") }
                    } else if (exchange.message.isNotBlank()) {
                        TextButton(onClick = onRetry) { Text("Try again") }
                    }
                    if (exchange.savedTo == null && exchange.message.isNotBlank()) TextButton(onClick = onSaveToInbox) { Text("Save to inbox") }
                }
            }
        }
        exchange.savedTo?.let { path ->
            Text(
                "Saved as $path, for later.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.clickable { onOpenFile(path) }.padding(vertical = 4.dp),
            )
        }
        exchange.changes.forEachIndexed { index, item ->
            ChangeRow(item, onUndo = { onUndo(index) }, onOpenFile = onOpenFile)
        }
        val people = exchange.people
        if (people.saved.isNotEmpty() || people.pending.isNotEmpty() || people.people.isNotEmpty()) {
            PeopleChanges(
                result = people,
                personName = personName,
                onUndo = onUndoPeople,
                onConfirm = onConfirm,
                onKeep = onKeep,
                onOpenPerson = onOpenPerson,
            )
        }
        val copyable = exchange.reply?.takeIf { status == Status.Done && it.isNotBlank() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            // Follow-up ideas end with a message to send (2.14): the button copies just that message.
            copyable?.let { reply ->
                val message = KeepInTouch.ideasMessage(reply)
                if (message != null) CopyButton(message, "Copy message") else CopyButton(reply)
            }
            when {
                exchange.reported != null -> Text(
                    "Reported: " + AiFeedbackLabel.titleFor(exchange.reported),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                exchange.canReport -> TextButton(onClick = onReport, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text("Report a problem", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Copies [text] (the whole reply, or the message at its end), and says so on the button for a moment. */
@Composable
private fun CopyButton(text: String, label: String = "Copy") {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    TextButton(
        onClick = {
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Assistant's reply", text))) }
            copied = true
        },
        contentPadding = PaddingValues(horizontal = 0.dp),
    ) {
        Icon(painterResource(R.drawable.ic_copy), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (copied) "Copied" else label)
    }
}

@Composable
private fun ChangeRow(item: AssistantSession.ChangeItem, onUndo: () -> Unit, onOpenFile: (String) -> Unit) {
    val path = item.change.paths.firstOrNull().orEmpty()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Column(Modifier.weight(1f).clickable(enabled = path.isNotEmpty()) { onOpenFile(path) }.padding(vertical = 4.dp)) {
            Text(
                item.change.summary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                textDecoration = if (item.undo == UndoState.UNDONE) TextDecoration.LineThrough else null,
            )
            Text(
                path,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (item.undo) {
            UndoState.KEPT -> TextButton(onClick = onUndo) { Text("Undo") }
            UndoState.UNDOING -> CircularProgressIndicator(Modifier.padding(12.dp).size(16.dp), strokeWidth = 2.dp)
            UndoState.UNDONE -> Text("Undone", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(12.dp))
            UndoState.CANNOT -> Text(
                "Changed since:\nopen it to undo",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

/** The models on offer (never Fable) and the thinking levels, kept for the next messages. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ChoiceSheet(choice: AssistantChoice, onChoose: (AssistantChoice) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Model", style = MaterialTheme.typography.titleMedium)
            AssistantModel.entries.forEach { model ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = model == choice.model, role = Role.RadioButton) { onChoose(choice.copy(model = model)) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = model == choice.model, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(model.label, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "${model.note} · ${model.price} per million tokens",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text("Thinking", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistantEffort.entries.forEach { effort ->
                    FilterChip(
                        selected = effort == choice.effort,
                        onClick = { onChoose(choice.copy(effort = effort)) },
                        label = { Text(effort.label) },
                    )
                }
            }
            Text(
                "Deeper thinking and bigger models take longer and use more of your Claude plan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Asked once before the first message (from 2.6), since the one assistant reads the notes and the
 * people's records that a message needs. Its wording is the limit PRIVACY.md describes.
 */
@Composable
private fun ConsentDialog(onAllow: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Let the assistant read your notes and people?") },
        text = {
            Text(
                "To file what you tell it and to answer you, the assistant reads whichever of your notes and people's " +
                    "records a message needs, and sends them through your private AI gateway to Anthropic: the notes' " +
                    "text, and people's names, positions, education, locations, relationship context, tags, profile notes, " +
                    "notes, needs, capabilities, background facts, and dates. Photos you attach go with their message and " +
                    "are not kept. Contact details are never sent. It never searches the web. What it saves can be " +
                    "undone from its reply, and deleting or merging people always waits for you. You can take this back " +
                    "in Settings → Assistant.",
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = onAllow) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

/** One line about the box, with an optional button and a way to close it. */
@Composable
private fun LineCard(text: String, action: Pair<String, () -> Unit>?, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        action?.let { (label, onClick) -> TextButton(onClick = onClick) { Text(label) } }
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Hide") }
    }
}
