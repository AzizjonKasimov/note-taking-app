package com.azizjon.notes.people.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.azizjon.notes.BuildConfig
import com.azizjon.notes.NotesApplication
import com.azizjon.notes.people.feedback.AiFeedbackLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * People in the app's one Settings screen (Notes 2.9, in place of the People tab's own Settings):
 * where its files stand, the assistant's reports, and, in a test build, whether it writes the
 * people folder.
 */
@Composable
fun PeopleSettingsCard() {
    val app = LocalContext.current.applicationContext as NotesApplication
    val people = app.people
    val status by people.store.status.collectAsStateWithLifecycle()
    val reports by people.repository.observeFeedback().collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var owns by remember { mutableStateOf(people.store.owns) }
    var confirmClear by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }

    fun attempt(what: String, block: suspend () -> Unit) {
        scope.launch {
            failure = runCatching { block() }.exceptionOrNull()?.let { it.message ?: what }
        }
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("People", style = MaterialTheme.typography.titleMedium)
            Text(
                "Your people live only in the people folder of your life repo, one file for each person, contact " +
                    "details included; this phone keeps no other copy. Each change is written to their file at " +
                    "once, and the next sync sends it to GitHub. Agents on your PC may change the files too, and " +
                    "each sync brings their changes in. Git keeps every version.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                when {
                    !status.loaded -> "Your life repo is not on this phone yet."
                    !status.owns -> "This test build keeps its changes in memory only."
                    status.folderPeople == 1 -> "1 person in the people folder."
                    else -> "${status.folderPeople} people in the people folder."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (status.lastSavedAt > 0) {
                Text("Last saved ${formatTimestamp(status.lastSavedAt)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
            }
            status.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            status.lastTakeIn?.let { Text("From elsewhere: $it.", style = MaterialTheme.typography.bodySmall) }
            Text(
                "Claude sessions on your PC can also leave a draft for the assistant: it waits above the box on Today, " +
                    "and nothing reaches the assistant until you tap Send.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (BuildConfig.DEBUG) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("This test build writes the people folder", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = owns,
                        onCheckedChange = { value ->
                            owns = value
                            people.saveState.testBuildOwnsFolder = value
                            people.drafts.refresh()
                            // Changes kept in memory only are dropped: People is what the files say again.
                            attempt("Could not read the people folder") {
                                people.store.reload()
                                app.assistant.clear()
                            }
                        },
                    )
                }
                Text(
                    "Off on your phone: there the released Butler owns the folder. While off, this test build reads the " +
                        "files and keeps its own changes in memory only, until it closes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()
            Text("Assistant reports", style = MaterialTheme.typography.titleSmall)
            Text(
                "Report under the assistant's reply on Today keeps a copy of the message and the reply here, and in " +
                    "people/reports.json in your life repo. Delete one once its fault has been fixed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (reports.isEmpty()) {
                Text("No reports yet.", style = MaterialTheme.typography.bodyMedium)
            } else {
                // Shown in full rather than summarised: a report is only useful if it can still be recognised,
                // and recognising it is also how a mistaken one gets deleted.
                reports.forEach { report ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(AiFeedbackLabel.titleFor(report.label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${report.stage} · ${formatTimestamp(report.createdAt)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (report.note.isNotBlank()) Text(report.note, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { attempt("Could not delete the report") { people.repository.deleteFeedback(report.id) } }) { Text("Delete") }
                    }
                }
                TextButton(onClick = { confirmClear = true }) { Text("Delete all reports") }
            }
            failure?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Delete all reports?") },
            text = { Text("Every stored report is deleted, here and in your life repo. Your people and records are not affected. The repo's history keeps the old reports.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    attempt("Could not delete the reports") { people.repository.clearFeedback() }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

private val timestampFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal fun formatTimestamp(value: Long): String =
    Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).format(timestampFormatter)
