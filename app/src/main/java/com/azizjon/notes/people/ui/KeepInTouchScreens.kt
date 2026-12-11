package com.azizjon.notes.people.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azizjon.notes.people.data.AffiliationEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.followup.KeepInTouch
import java.time.LocalDate
import java.time.ZoneId

/**
 * Everyone in People by when they are due to be contacted again (2.14): who is due now, longest
 * overdue first, who comes next, and, folded at the bottom, who the user never wants reminding
 * about. A search finds anyone by name, other name, work, place, or how he knows them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KeepInTouchList(
    overview: KeepInTouch.Overview,
    today: LocalDate,
    listState: LazyListState,
    snackbar: SnackbarHostState,
    onOpenPerson: (Long) -> Unit,
    bottomBar: @Composable () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var showNever by rememberSaveable { mutableStateOf(false) }
    val everyone = remember(overview) { overview.due + overview.next + overview.never }
    val matches = remember(everyone, query) { if (query.isBlank()) emptyList() else everyone.filter { it.matches(query) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Keep in touch")
                        Text(
                            if (overview.size == 1) "1 person · ${overview.due.size} due now" else "${overview.size} people · ${overview.due.size} due now",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp),
        ) {
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search people") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            when {
                query.isNotBlank() -> {
                    if (matches.isEmpty()) item(key = "no-matches") { Hint("Nobody saved matches that. Ask the assistant on Today to look in what you know about people.") }
                    items(matches, key = { "match-${it.person.id}" }) { PersonRow(it, today, onOpenPerson) }
                }
                overview.size == 0 -> item(key = "empty") {
                    Hint("Nobody is saved yet. Tell the box on Today about someone you met, and they come up here to keep in touch with.")
                }
                else -> {
                    if (overview.due.isNotEmpty()) {
                        header("Due now (${overview.due.size})")
                        items(overview.due, key = { "due-${it.person.id}" }) { PersonRow(it, today, onOpenPerson) }
                    } else {
                        item(key = "none-due") { Hint("Nobody is due today.") }
                    }
                    if (overview.next.isNotEmpty()) {
                        header("Coming up")
                        items(overview.next, key = { "next-${it.person.id}" }) { PersonRow(it, today, onOpenPerson) }
                    }
                    if (overview.never.isNotEmpty()) {
                        item(key = "never-header") {
                            Row(
                                Modifier.fillMaxWidth().clickable { showNever = !showNever }.padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Not reminded (${overview.never.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    if (showNever) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                    contentDescription = if (showNever) "Hide" else "Show",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (showNever) items(overview.never, key = { "never-${it.person.id}" }) { PersonRow(it, today, onOpenPerson) }
                    }
                }
            }
        }
    }
}

private fun KeepInTouch.Status.matches(query: String): Boolean {
    val q = query.trim()
    return person.name.contains(q, ignoreCase = true) ||
        person.otherNames.any { it.contains(q, ignoreCase = true) } ||
        about.contains(q, ignoreCase = true)
}

private fun LazyListScope.header(title: String) {
    item(key = "header-$title") {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

@Composable
private fun PersonRow(status: KeepInTouch.Status, today: LocalDate, onOpen: (Long) -> Unit) {
    val late = status.isDue(today)
    ListItem(
        headlineContent = { Text(status.person.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = status.about.takeIf { it.isNotBlank() }?.let { about ->
            { Text(about, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
        trailingContent = {
            Text(
                KeepInTouch.whenDue(status, today),
                style = MaterialTheme.typography.labelMedium,
                color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        modifier = Modifier.clickable { onOpen(status.person.id) },
    )
}

/**
 * One person (2.14): who they are, when they last talked and when they are due, how often to keep
 * in touch, and what is saved about them to follow up on. Only keeping in touch changes here;
 * anything else goes through the assistant on Today, which the page says.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PersonPage(
    person: PersonEntity,
    snapshot: NetworkSnapshot,
    /** Null for the user's own profile or an archived person, whom no reminder is about. */
    status: KeepInTouch.Status?,
    today: LocalDate,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onIdeas: (PersonEntity) -> Unit,
    onDone: (PersonEntity) -> Unit,
    onLater: (PersonEntity) -> Unit,
    onSetEvery: (PersonEntity, Int) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val needs = snapshot.needsFor(person.id).filter { it.status == NeedEntity.STATUS_ACTIVE }.sortedByDescending { it.lastConfirmedAt }
    val offers = snapshot.capabilitiesFor(person.id).filter { it.active }.sortedByDescending { it.lastConfirmedAt }
    val work = snapshot.affiliationsFor(person.id).sortedWith(compareByDescending<AffiliationEntity> { it.current }.thenByDescending { it.lastConfirmedAt })
    val facts = snapshot.factsFor(person.id).sortedByDescending { it.lastConfirmedAt }
    val notes = snapshot.interactionsFor(person.id).sortedWith(compareByDescending<InteractionEntity> { it.occurredAt }.thenByDescending { it.id })
    // Who they are, also for the user's own profile and an archived person, whom no reminder is about.
    val about = remember(snapshot, person.id) { snapshot.identityLines()[person.id].orEmpty() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // The name heads the page rather than the bar, whose fixed height cut long names off.
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(person.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                if (person.otherNames.isNotEmpty()) Text("Also: " + person.otherNames.joinToString(", "), style = MaterialTheme.typography.bodyMedium)
                if (about.isNotBlank()) Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (person.contact.isNotBlank()) {
                    SelectionContainer { Text(person.contact, style = MaterialTheme.typography.bodyMedium) }
                }
            }

            KeepInTouchCard(person, status, today, onIdeas, onDone, onLater, onSetEvery)

            Records("Needs", needs.map { it.text to it.lastConfirmedAt }, zone, today)
            Records("Can help with", offers.map { it.text to it.lastConfirmedAt }, zone, today)
            Records(
                "Work and study",
                work.map { (it.label + if (it.current) "" else if (it.isEducation) " (studied)" else " (before)") to it.lastConfirmedAt },
                zone,
                today,
            )
            Records("Background", facts.map { it.text to it.lastConfirmedAt }, zone, today)
            Records("Talks and notes", notes.map { it.note to it.occurredAt }, zone, today)

            Text(
                "To change or add anything about ${person.name}, tell the assistant on Today.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeepInTouchCard(
    person: PersonEntity,
    status: KeepInTouch.Status?,
    today: LocalDate,
    onIdeas: (PersonEntity) -> Unit,
    onDone: (PersonEntity) -> Unit,
    onLater: (PersonEntity) -> Unit,
    onSetEvery: (PersonEntity, Int) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (status == null) {
                Text(
                    if (person.isSelf) "This is you: no reminders." else "Archived: no reminders.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }
            Text(
                (if (status.lastNote == null) "Added: " else "Last talk: ") + "${KeepInTouch.date(status.lastTalk)} (${KeepInTouch.ago(status.lastTalk, today)})",
                style = MaterialTheme.typography.bodyMedium,
            )
            val due = status.dueOn
            Text(
                when {
                    due == null -> "No reminders about ${person.name}."
                    status.isDue(today) -> "Keep in touch: ${KeepInTouch.whenDue(status, today)}"
                    else -> "Next reminder: ${KeepInTouch.date(due)} (${KeepInTouch.whenDue(status, today)})"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (status.isDue(today)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text("How often", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // A rhythm an agent wrote by hand, such as 45 days, shows as a chip of its own.
                val choices = if (status.everyDays in KeepInTouch.CHOICES) KeepInTouch.CHOICES else KeepInTouch.CHOICES + status.everyDays
                choices.forEach { days ->
                    FilterChip(
                        selected = days == status.everyDays,
                        onClick = { if (days != status.everyDays) onSetEvery(person, days) },
                        label = { Text(KeepInTouch.choiceLabel(days)) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = { onIdeas(person) }) { Text("Ideas") }
                OutlinedButton(onClick = { onDone(person) }) { Text("Done") }
                if (status.isDue(today)) TextButton(onClick = { onLater(person) }) { Text("Later") }
            }
            Text(
                "Done saves that you reached out today. Ideas asks the assistant what to talk about.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A titled list of [items] (text and when), newest first; nothing at all when there are none. */
@Composable
private fun Records(title: String, items: List<Pair<String, Long>>, zone: ZoneId, today: LocalDate) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        items.forEach { (text, at) -> Record(text, KeepInTouch.day(at, zone), today) }
    }
}

@Composable
private fun Record(text: String, day: LocalDate, today: LocalDate) {
    Column(Modifier.fillMaxWidth()) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        Text(
            "${KeepInTouch.date(day)} · ${KeepInTouch.ago(day, today)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
