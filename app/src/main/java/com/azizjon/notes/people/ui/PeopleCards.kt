package com.azizjon.notes.people.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.azizjon.notes.assistant.AssistantSession.PeopleResult
import com.azizjon.notes.assistant.AssistantSession.UndoState
import com.azizjon.notes.people.ai.ActionState
import com.azizjon.notes.people.ai.PendingAction
import com.azizjon.notes.people.ai.PendingItem
import com.azizjon.notes.people.life.InboxDraft

/**
 * What one reply of the assistant did to People, under the reply in the Today box (from Notes
 * 2.6). The records it saved share one Undo, because a reply that filed a note on the wrong person
 * usually got several things wrong at once. Deletes and merges wait for a tap: they are the changes
 * Undo could not take back, so they never happen on their own. Links open the people it read or
 * changed on the People tab.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PeopleChanges(
    result: PeopleResult,
    personName: (Long) -> String?,
    onUndo: () -> Unit,
    onConfirm: (String) -> Unit,
    onKeep: (String) -> Unit,
    onOpenPerson: (Long) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (result.saved.isNotEmpty()) {
            val undone = result.undo == UndoState.UNDONE
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (undone) "People: undone" else "People",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (undone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                when (result.undo) {
                    UndoState.KEPT -> if (result.canUndo) TextButton(onClick = onUndo) { Text("Undo") }
                    UndoState.UNDOING -> CircularProgressIndicator(Modifier.padding(12.dp).size(16.dp), strokeWidth = 2.dp)
                    UndoState.UNDONE, UndoState.CANNOT -> Unit
                }
            }
            result.saved.forEach { line ->
                Text(
                    "• $line",
                    style = MaterialTheme.typography.bodyMedium,
                    textDecoration = if (undone) TextDecoration.LineThrough else null,
                )
            }
            result.undoError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        result.pending.forEach { item ->
            PendingActionCard(item = item, onConfirm = { onConfirm(item.action.id) }, onKeep = { onKeep(item.action.id) })
        }
        // Deleted or merged-away people are no longer saved, so no link leads nowhere.
        val people = result.people.mapNotNull { id -> personName(id)?.let { id to it } }.take(MAX_PERSON_LINKS)
        if (people.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                people.forEach { (id, name) ->
                    TextButton(onClick = { onOpenPerson(id) }) { Text("Open $name", maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun PendingActionCard(item: PendingItem, onConfirm: () -> Unit, onKeep: () -> Unit) {
    val merge = item.action is PendingAction.MergePeople
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (merge) "Waiting for you to confirm a merge" else "Waiting for you to confirm a delete",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(item.action.description, style = MaterialTheme.typography.bodyMedium)
            when (item.state) {
                ActionState.PENDING, ActionState.WORKING -> {
                    val working = item.state == ActionState.WORKING
                    Text(if (working) "Carrying that out…" else "This cannot be undone.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onConfirm, enabled = !working, modifier = Modifier.weight(1f)) {
                            Text(if (merge) "Merge" else "Delete")
                        }
                        OutlinedButton(onClick = onKeep, enabled = !working, modifier = Modifier.weight(1f)) {
                            Text(if (merge) "Keep both" else "Keep")
                        }
                    }
                }
                ActionState.DONE -> Text(item.outcome ?: "Done.", color = MaterialTheme.colorScheme.primary)
                ActionState.KEPT -> Text(if (merge) "Left as two people." else "Kept. Nothing was deleted.")
                ActionState.FAILED -> Text(item.outcome ?: "That could not be done.", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * A draft a session on the PC queued (`people/drafts/`), waiting above the box on Today. The whole
 * text is shown so it is read before it goes anywhere; nothing reaches the assistant until Send.
 */
@Composable
internal fun PcDraftCard(
    draft: InboxDraft,
    count: Int,
    canSend: Boolean,
    busy: Boolean,
    onSend: () -> Unit,
    onEdit: () -> Unit,
    onDiscard: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Draft from your PC" + (if (count > 1) " · 1 of $count" else "") + " · queued ${formatTimestamp(draft.queuedAt)}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            // Keyed so a long draft's scroll position does not carry over to the next one.
            key(draft.id) {
                Text(draft.text, Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium)
            }
            if (!canSend && !busy) {
                Text("Send or clear what you typed to send this one.", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onSend, enabled = canSend) { Text("Send") }
                OutlinedButton(onClick = onEdit, enabled = !busy) { Text("Edit") }
                TextButton(onClick = onDiscard) { Text("Discard") }
            }
        }
    }
}

private const val MAX_PERSON_LINKS = 4
