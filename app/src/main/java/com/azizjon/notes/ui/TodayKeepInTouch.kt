package com.azizjon.notes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.followup.KeepInTouch
import java.time.LocalDate

/** What a keep-in-touch card's buttons do on Today. */
class KeepInTouchCallbacks(
    val onOpen: (Long) -> Unit,
    val onIdeas: (PersonEntity) -> Unit,
    val onDone: (PersonEntity) -> Unit,
    val onLater: (PersonEntity) -> Unit,
    val onSeeAll: () -> Unit,
)

/**
 * Today's "Keep in touch" (2.14): the first few people due to be contacted again, longest overdue
 * first, each with what they last talked about. The rest wait on the People tab.
 */
internal fun LazyListScope.keepInTouchSection(due: List<KeepInTouch.Status>, today: LocalDate, callbacks: KeepInTouchCallbacks) {
    if (due.isEmpty()) return
    // Drawn like Today's other section titles.
    item(key = "section-keep-in-touch") {
        Text(
            "Keep in touch",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp),
        )
    }
    items(due.take(KeepInTouch.ON_TODAY), key = { "keep-${it.person.id}" }) { status ->
        KeepInTouchCard(status, today, callbacks)
    }
    if (due.size > KeepInTouch.ON_TODAY) {
        item(key = "keep-all") {
            TextButton(onClick = callbacks.onSeeAll, modifier = Modifier.padding(start = 8.dp)) {
                Text("See all ${due.size} on People")
            }
        }
    }
}

@Composable
private fun KeepInTouchCard(status: KeepInTouch.Status, today: LocalDate, callbacks: KeepInTouchCallbacks) {
    val person = status.person
    Card(
        onClick = { callbacks.onOpen(person.id) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    person.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    KeepInTouch.lastTalkLabel(status, today),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (status.about.isNotBlank()) {
                Text(
                    status.about,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KeepInTouch.lastTalkText(status)?.let { text ->
                Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                FilledTonalButton(onClick = { callbacks.onIdeas(person) }) { Text("Ideas") }
                OutlinedButton(onClick = { callbacks.onDone(person) }) { Text("Done") }
                TextButton(onClick = { callbacks.onLater(person) }) { Text("Later") }
            }
        }
    }
}
