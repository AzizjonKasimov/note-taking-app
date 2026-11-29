package com.azizjon.notes.people.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.azizjon.notes.people.data.AffiliationEntity
import com.azizjon.notes.people.data.CapabilityEntity
import com.azizjon.notes.people.data.FactEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.MoveDestination
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonDraft
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.search.NetworkMatcher
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleScreen(
    snapshot: NetworkSnapshot,
    onOpenPerson: (Long) -> Unit,
    onSavePerson: (PersonDraft, (Long) -> Unit) -> Unit,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val people = snapshot.people.filterNot { it.archived }
    // Deterministic local matching, so browsing and finding both keep working
    // without a token, consent, or a network round trip.
    val matches = remember(snapshot, query) {
        if (query.isBlank()) emptyList() else NetworkMatcher.search(snapshot, query)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Your network")
                        Text(if (people.size == 1) "1 person" else "${people.size} people", style = MaterialTheme.typography.labelMedium)
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { adding = true }) { Text("+") }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search your network") },
                supportingText = { Text("Local matching only. Ask the assistant on Today for evidence-backed suggestions.") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (query.isNotBlank()) {
                    if (matches.isEmpty()) {
                        item("no-matches") {
                            Text("No local matches. Try different words, or ask the assistant on Today.")
                        }
                    }
                    items(matches, key = { "match-${it.person.id}" }) { result ->
                        Card(Modifier.fillMaxWidth().clickable { onOpenPerson(result.person.id) }) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    result.person.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                result.evidence.take(3).forEach { evidence ->
                                    Column {
                                        Text(
                                            "${evidence.kind} · ${formatDate(evidence.recordedAt)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(evidence.text, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                    }
                } else if (people.isEmpty()) {
                    item("empty") {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "Start with one person",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text("Tell the box on Today about someone, or use + to add them yourself.")
                            }
                        }
                    }
                } else {
                    items(people, key = { it.id }) { person ->
                        PersonCard(person, snapshot, onClick = { onOpenPerson(person.id) })
                    }
                }
            }
        }
    }
    if (adding) {
        PersonEditorDialog(
            person = null,
            onDismiss = { adding = false },
            onSave = { draft -> onSavePerson(draft) { adding = false } },
        )
    }
}

@Composable
private fun PersonCard(person: PersonEntity, snapshot: NetworkSnapshot, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(person.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (person.isSelf) {
                    Spacer(Modifier.width(8.dp))
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
                        Text("You", modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            val work = snapshot.affiliationSummary(person.id)
            if (work.isNotBlank()) Text(work, style = MaterialTheme.typography.bodyMedium)
            if (person.relationship.isNotBlank()) Text(person.relationship, style = MaterialTheme.typography.bodySmall)
            Text(
                "${snapshot.capabilitiesFor(person.id).size} capabilities · ${snapshot.needsFor(person.id).size} needs · ${snapshot.interactionsFor(person.id).size} interactions",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonDetailScreen(
    person: PersonEntity,
    snapshot: NetworkSnapshot,
    onBack: () -> Unit,
    onSave: (PersonDraft, (Long) -> Unit) -> Unit,
    onDeletePerson: (PersonEntity) -> Unit,
    onAddInteraction: (Long, String) -> Unit,
    onAddNeed: (Long, String) -> Unit,
    onAddCapability: (Long, String) -> Unit,
    onAddAffiliation: (Long, String, String, Boolean) -> Unit,
    onAddFact: (Long, String) -> Unit,
    onDeleteInteraction: (InteractionEntity) -> Unit,
    onMoveInteraction: (Long, MoveDestination) -> Unit,
    onDeleteNeed: (NeedEntity) -> Unit,
    onDeleteCapability: (CapabilityEntity) -> Unit,
    onDeleteAffiliation: (AffiliationEntity) -> Unit,
    onSetAffiliationCurrent: (AffiliationEntity, Boolean) -> Unit,
    onDeleteFact: (FactEntity) -> Unit,
) {
    var editing by rememberSaveable(person.id) { mutableStateOf(false) }
    var addKind by rememberSaveable(person.id) { mutableStateOf<RecordKind?>(null) }
    var confirmDelete by rememberSaveable(person.id) { mutableStateOf(false) }
    // The kind of affiliation being added, or null while the dialog is closed.
    var addingAffiliationKind by rememberSaveable(person.id) { mutableStateOf<String?>(null) }
    var movingInteraction by remember(person.id) { mutableStateOf<InteractionEntity?>(null) }
    // Study is listed apart from work: a school is not a position, and a heading
    // that calls it one mislabels it.
    val (education, positions) = snapshot.affiliationsFor(person.id).partition { it.isEducation }
    val facts = snapshot.factsFor(person.id)
    val interactions = snapshot.interactionsFor(person.id)
    val needs = snapshot.needsFor(person.id)
    val capabilities = snapshot.capabilitiesFor(person.id)
    // A record from a web lookup is less certain than one the user was told,
    // so it says where it came from.
    val webNotes = interactions.filter { it.origin == InteractionEntity.ORIGIN_WEB }.map { it.id }.toSet()
    fun webLabel(sourceNoteId: Long?): String = if (sourceNoteId != null && sourceNoteId in webNotes) "From the web" else ""

    Scaffold(
        topBar = {
            // The name heads the profile card instead: this bar's fixed height
            // cut a long name off after two lines.
            TopAppBar(
                title = {},
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = { editing = true }) { Text("Edit") }
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            ProfileSummary(person, snapshot.affiliationSummary(person.id))
            RecordSection("Positions", positions.size, { addingAffiliationKind = AffiliationEntity.KIND_WORK }) {
                positions.forEach { item ->
                    AffiliationCard(
                        item = item,
                        source = webLabel(item.sourceInteractionId),
                        onDelete = { onDeleteAffiliation(item) },
                        onSetCurrent = { current -> onSetAffiliationCurrent(item, current) },
                    )
                }
            }
            RecordSection("Education", education.size, { addingAffiliationKind = AffiliationEntity.KIND_EDUCATION }) {
                education.forEach { item ->
                    AffiliationCard(
                        item = item,
                        source = webLabel(item.sourceInteractionId),
                        onDelete = { onDeleteAffiliation(item) },
                        onSetCurrent = { current -> onSetAffiliationCurrent(item, current) },
                    )
                }
            }
            RecordSection("Background", facts.size, { addKind = RecordKind.FACT }) {
                facts.forEach { item ->
                    RecordCard(item.text, item.lastConfirmedAt, { onDeleteFact(item) }, webLabel(item.sourceInteractionId))
                }
            }
            RecordSection("Capabilities / resources", capabilities.size, { addKind = RecordKind.CAPABILITY }) {
                capabilities.forEach { item ->
                    RecordCard(
                        item.text,
                        item.lastConfirmedAt,
                        { onDeleteCapability(item) },
                        joinLabels(if (item.active) "" else "Inactive", webLabel(item.sourceInteractionId)),
                    )
                }
            }
            RecordSection("Needs / goals", needs.size, { addKind = RecordKind.NEED }) {
                needs.forEach { item ->
                    RecordCard(item.text, item.lastConfirmedAt, { onDeleteNeed(item) }, joinLabels(needStatus(item), webLabel(item.sourceInteractionId)))
                }
            }
            RecordSection("Interactions", interactions.size, { addKind = RecordKind.INTERACTION }) {
                interactions.forEach { item ->
                    RecordCard(
                        text = item.note,
                        timestamp = item.occurredAt,
                        onDelete = { onDeleteInteraction(item) },
                        status = when (item.origin) {
                            InteractionEntity.ORIGIN_AI_REVIEWED -> "AI-reviewed capture"
                            InteractionEntity.ORIGIN_ASSISTANT -> "Saved by the assistant"
                            InteractionEntity.ORIGIN_WEB -> "Found on the web by the assistant"
                            else -> ""
                        },
                        onMove = { movingInteraction = item },
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (editing) {
        PersonEditorDialog(
            person = person,
            onDismiss = { editing = false },
            onSave = { draft -> onSave(draft) { editing = false } },
        )
    }
    addKind?.let { kind ->
        AddRecordDialog(
            kind = kind,
            onDismiss = { addKind = null },
            onSave = { text ->
                when (kind) {
                    RecordKind.FACT -> onAddFact(person.id, text)
                    RecordKind.CAPABILITY -> onAddCapability(person.id, text)
                    RecordKind.NEED -> onAddNeed(person.id, text)
                    RecordKind.INTERACTION -> onAddInteraction(person.id, text)
                }
                addKind = null
            },
        )
    }
    addingAffiliationKind?.let { kind ->
        val addingEducation = kind == AffiliationEntity.KIND_EDUCATION
        AddAffiliationDialog(
            education = addingEducation,
            onDismiss = { addingAffiliationKind = null },
            onSave = { organization, role ->
                onAddAffiliation(person.id, organization, role, addingEducation)
                addingAffiliationKind = null
            },
        )
    }
    movingInteraction?.let { item ->
        MoveNoteDialog(
            note = item.note,
            fromName = person.name,
            snapshot = snapshot,
            onDismiss = { movingInteraction = null },
            onMove = { destination ->
                onMoveInteraction(item.id, destination)
                movingInteraction = null
            },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${person.name}?") },
            text = { Text("This permanently deletes the person and all linked notes from this device.") },
            confirmButton = { TextButton(onClick = { onDeletePerson(person) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AffiliationCard(
    item: AffiliationEntity,
    /** Where it came from when that is worth saying, such as "From the web". */
    source: String,
    onDelete: () -> Unit,
    onSetCurrent: (Boolean) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            val state = when {
                item.isEducation && item.current -> "Studying"
                item.isEducation -> "Studied"
                item.current -> "Current"
                else -> "Past"
            }
            Text(
                joinLabels("$state · confirmed ${formatDate(item.lastConfirmedAt)}", source.lowercase()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(item.current, onSetCurrent)
                Text(
                    if (item.current) "Still there" else if (item.isEducation) "Finished" else "Left",
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

/** Adds work or study, whichever section the dialog was opened from. */
@Composable
private fun AddAffiliationDialog(education: Boolean, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var organization by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (education) "Add education" else "Add a position") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (education) {
                        "Add one for each school or course."
                    } else {
                        "Someone can hold several at once. Add one for each."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = organization,
                    onValueChange = { organization = it },
                    label = { Text(if (education) "Institution" else "Organization") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = role,
                    onValueChange = { role = it },
                    label = { Text(if (education) "Subject or qualification" else "Role") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = organization.isNotBlank() || role.isNotBlank(),
                onClick = { onSave(organization, role) },
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ProfileSummary(person: PersonEntity, work: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(person.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (person.otherNames.isNotEmpty()) {
                Text("Also: " + person.otherNames.joinToString(", "), style = MaterialTheme.typography.bodyMedium)
            }
            if (work.isNotBlank()) Text(work, style = MaterialTheme.typography.titleMedium)
            listOf(person.location, person.contact, person.relationship, person.tags, person.notes)
                .filter { it.isNotBlank() }
                .forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun RecordSection(title: String, count: Int, onAdd: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("$title ($count)", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onAdd) { Text("Add") }
        }
        if (count == 0) Text("Nothing recorded yet", style = MaterialTheme.typography.bodySmall)
        content()
    }
}

@Composable
private fun RecordCard(
    text: String,
    timestamp: Long,
    onDelete: () -> Unit,
    status: String = "",
    /** Offered only where re-filing makes sense, which today is a note. */
    onMove: (() -> Unit)? = null,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(text)
            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(formatDate(timestamp), modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                if (onMove != null) TextButton(onClick = onMove) { Text("Move") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

private enum class RecordKind(val title: String, val hint: String) {
    FACT("Add background", "A fact worth remembering about them"),
    CAPABILITY("Add capability or resource", "What could this person help with?"),
    NEED("Add need or goal", "What are they trying to solve or achieve?"),
    INTERACTION("Add interaction", "What did you discuss?"),
}

@Composable
private fun AddRecordDialog(kind: RecordKind, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable(kind) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(kind.title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(kind.hint) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PersonEditorDialog(person: PersonEntity?, onDismiss: () -> Unit, onSave: (PersonDraft) -> Unit) {
    var name by rememberSaveable(person?.id) { mutableStateOf(person?.name.orEmpty()) }
    var aliases by rememberSaveable(person?.id) { mutableStateOf(person?.aliases.orEmpty()) }
    var location by rememberSaveable(person?.id) { mutableStateOf(person?.location.orEmpty()) }
    var contact by rememberSaveable(person?.id) { mutableStateOf(person?.contact.orEmpty()) }
    var relationship by rememberSaveable(person?.id) { mutableStateOf(person?.relationship.orEmpty()) }
    var tags by rememberSaveable(person?.id) { mutableStateOf(person?.tags.orEmpty()) }
    var notes by rememberSaveable(person?.id) { mutableStateOf(person?.notes.orEmpty()) }
    var isSelf by rememberSaveable(person?.id) { mutableStateOf(person?.isSelf ?: false) }
    var archived by rememberSaveable(person?.id) { mutableStateOf(person?.archived ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (person == null) "Add person" else "Edit person") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FormField(name, { name = it }, "Name", true)
                FormField(
                    aliases,
                    { aliases = it },
                    "Other names",
                    minLines = 2,
                    supportingText = "One per line, as your phone or a chat app shows them. The check-in knows them by these too, and renaming someone keeps the old name here.",
                )
                FormField(location, { location = it }, "Location")
                FormField(contact, { contact = it }, "Contact details")
                FormField(relationship, { relationship = it }, "How you know them")
                FormField(tags, { tags = it }, "Tags")
                FormField(notes, { notes = it }, "Background notes", minLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(isSelf, { isSelf = it })
                    Spacer(Modifier.width(8.dp))
                    Text("This is me")
                }
                if (person != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(archived, { archived = it })
                        Text("Archived")
                    }
                }
                Text(
                    "Add jobs and companies under Positions, so someone can hold several at once.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        PersonDraft(
                            id = person?.id ?: 0,
                            name = name,
                            location = location,
                            contact = contact,
                            relationship = relationship,
                            tags = tags,
                            notes = notes,
                            isSelf = isSelf,
                            archived = archived,
                            aliases = aliases,
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    required: Boolean = false,
    minLines: Int = 1,
    supportingText: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label + if (required) " *" else "") },
        supportingText = supportingText?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth(),
        minLines = minLines,
    )
}

/** "Closed", "You helped on 2026-09-21", both, or nothing for an open need the user has not helped with. */
private fun needStatus(need: NeedEntity): String = listOfNotNull(
    "Closed".takeIf { need.status != NeedEntity.STATUS_ACTIVE },
    helpedLabel(need),
).joinToString(" · ")

/** Status labels on one line, skipping the empty ones. */
private fun joinLabels(vararg labels: String): String = labels.filter(String::isNotEmpty).joinToString(" · ")

private val dayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
internal fun formatDate(timestamp: Long): String =
    Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate().format(dayFormatter)
