package com.azizjon.notes.people.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.azizjon.notes.BuildConfig
import com.azizjon.notes.people.feedback.AiFeedbackLabel
import com.azizjon.notes.people.life.PeopleStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    peopleStatus: PeopleStatus,
    feedbackState: FeedbackUiState,
    peopleCount: Int,
    movedFromNetworkApp: Int?,
    onOpenAppSettings: () -> Unit,
    onSetTestBuildOwnsFolder: (Boolean) -> Unit,
    onDeleteFeedback: (Long) -> Unit,
    onClearFeedback: () -> Unit,
) {
    var confirmClearFeedback by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("People settings") })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Assistant", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Tell the box at the bottom of Today about anyone, or ask it about your network: it is one assistant " +
                            "for your notes and your people. It reads the records a message needs, never contact values. " +
                            "What it saves can be undone from its reply; deleting and merging wait for your confirmation.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Its AI key and its permission to read are in Settings → Assistant. Editing people here and " +
                            "searching them works offline.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = onOpenAppSettings) { Text("Open Settings") }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("Kept in your notes repo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "Your people live only in the people folder of your notes repo, one file for each person, contact details included; this phone keeps no other copy. Each change here is written to their file at once, and the next sync sends it to GitHub. Agents on your PC may change the files too: each sync brings their changes in, merged with this phone's record by record. Git keeps every version.",
                style = MaterialTheme.typography.bodyMedium,
            )
            StatusCard(
                status = peopleStatus,
                peopleCount = peopleCount,
                movedFromNetworkApp = movedFromNetworkApp,
                onSetTestBuildOwnsFolder = onSetTestBuildOwnsFolder,
            )

            Spacer(Modifier.height(8.dp))
            Text("Drafts from your PC", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "Claude sessions on your PC can leave a message for the assistant in the people folder's drafts. It waits above the box on Today, and nothing reaches the assistant until you tap Send.",
                style = MaterialTheme.typography.bodyMedium,
            )

            Spacer(Modifier.height(8.dp))
            Text("Assistant feedback", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "Report a wrong answer with Report under the assistant's reply on Today, and it is stored here with a copy of the message and the response. Reports are kept with your people in the notes repo (people/reports.json). Delete one once its fault has been fixed.",
                style = MaterialTheme.typography.bodyMedium,
            )
            FeedbackCard(
                state = feedbackState,
                onClear = { confirmClearFeedback = true },
                onDelete = onDeleteFeedback,
            )
            Spacer(Modifier.height(32.dp))
        }
    }

    if (confirmClearFeedback) {
        AlertDialog(
            onDismissRequest = { confirmClearFeedback = false },
            title = { Text("Delete all reports?") },
            text = { Text("Every stored report is deleted, here and in your notes repo. Your people and records are not affected. The repo's history keeps the old reports.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearFeedback = false
                    onClearFeedback()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmClearFeedback = false }) { Text("Cancel") } },
        )
    }
}

private fun peopleCount(n: Int): String = if (n == 1) "1 person" else "$n people"

/** Where People's files stand: read, saved, and what came in from elsewhere. */
@Composable
private fun StatusCard(
    status: PeopleStatus,
    peopleCount: Int,
    movedFromNetworkApp: Int?,
    onSetTestBuildOwnsFolder: (Boolean) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (BuildConfig.DEBUG) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("This test build writes the people folder", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(checked = status.owns, onCheckedChange = onSetTestBuildOwnsFolder)
                }
                Text(
                    "Off on your phone: there the released Notes owns the folder. While off, this test build reads the files and keeps its own changes in memory only, until it closes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
            }
            if (movedFromNetworkApp != null) {
                Text("${peopleCount(movedFromNetworkApp)} came over from Network App.", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            }
            Text(
                when {
                    !status.loaded -> "Your notes repo is not on this phone yet"
                    !status.owns -> "Changes are kept in memory only"
                    else -> "${peopleCount(peopleCount)} in the people folder"
                },
                fontWeight = FontWeight.SemiBold,
                color = if (status.loaded && status.owns) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (status.lastSavedAt > 0) Text("Last saved: ${formatTimestamp(status.lastSavedAt)}", style = MaterialTheme.typography.bodySmall)
            status.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            status.lastTakeIn?.let { Text("From elsewhere: $it.", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/**
 * What has been reported, and the one thing left to do with it.
 *
 * The list is deliberately shown in full rather than summarised: a report is
 * only useful if the owner can still recognise it, and recognising it is also
 * how a mistaken one gets deleted before it is saved to the notes repo.
 */
@Composable
private fun FeedbackCard(
    state: FeedbackUiState,
    onClear: () -> Unit,
    onDelete: (Long) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (state.reports.isEmpty()) "No reports yet" else "${state.reports.size} report(s) collected",
                fontWeight = FontWeight.SemiBold,
            )
            Button(
                enabled = state.reports.isNotEmpty(),
                onClick = onClear,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Delete all") }
            state.reports.forEach { report ->
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            AiFeedbackLabel.titleFor(report.label),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "${report.stage} · ${formatTimestamp(report.createdAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (report.note.isNotBlank()) {
                            Text(report.note, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    TextButton(onClick = { onDelete(report.id) }) { Text("Delete") }
                }
            }
        }
    }
}

private val timestampFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
internal fun formatTimestamp(value: Long): String =
    Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).format(timestampFormatter)
