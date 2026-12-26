package com.azizjon.notes.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.azizjon.notes.R
import com.azizjon.notes.life.SyncStatus
import com.azizjon.notes.people.followup.KeepInTouch
import com.azizjon.notes.reminders.Event
import com.azizjon.notes.reminders.Item
import com.azizjon.notes.reminders.ItemKind
import com.azizjon.notes.reminders.Priority
import com.azizjon.notes.reminders.ReminderNotifications
import com.azizjon.notes.reminders.ReminderPlan
import com.azizjon.notes.reminders.Upcoming
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The tabs at the bottom of Today, the notes list, and People. */
enum class MainTab { TODAY, NOTES, PEOPLE }

@Composable
fun MainTabs(selected: MainTab, onSelect: (MainTab) -> Unit) {
    NavigationBar {
        NavigationBarItem(
            selected = selected == MainTab.TODAY,
            onClick = { onSelect(MainTab.TODAY) },
            icon = { Icon(Icons.Filled.DateRange, contentDescription = null) },
            label = { Text("Today") },
        )
        NavigationBarItem(
            selected = selected == MainTab.NOTES,
            onClick = { onSelect(MainTab.NOTES) },
            icon = { Icon(painterResource(R.drawable.ic_all_notes), contentDescription = null) },
            label = { Text("Notes") },
        )
        NavigationBarItem(
            selected = selected == MainTab.PEOPLE,
            onClick = { onSelect(MainTab.PEOPLE) },
            icon = { Icon(Icons.Filled.Person, contentDescription = null) },
            label = { Text("People") },
        )
    }
}

/**
 * Today: what the morning reminder lists (today's events and tasks, late tasks, questions, and the
 * next 7 days' events), live from the life repo's `reminders/upcoming.md`. Ticking, skipping,
 * moving, and answering change that file, one commit each. An event's `open:` lines become buttons
 * that open those files ([onOpenFile]). From 2.14 it also shows who to keep in touch with
 * ([keepInTouchSection]), from People's records.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    sync: SyncStatus,
    onSync: () -> Unit,
    onOpenList: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFile: (String) -> Unit,
    onOpenPerson: (Long) -> Unit,
    onOpenPeople: () -> Unit,
    bottomBar: @Composable () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val dueToKeepInTouch by viewModel.dueToKeepInTouch.collectAsStateWithLifecycle()
    val keepInTouch = KeepInTouchCallbacks(
        onOpen = onOpenPerson,
        onIdeas = viewModel::ideas,
        onDone = viewModel::reachedOut,
        onLater = viewModel::later,
        onSeeAll = onOpenPeople,
    )
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var canPost by remember { mutableStateOf(ReminderNotifications.canPost(context)) }
    var answering by remember { mutableStateOf<Pair<Upcoming, Item>?>(null) }
    var moving by remember { mutableStateOf<Pair<Upcoming, Item>?>(null) }
    var openEventLine by rememberSaveable { mutableStateOf<Int?>(null) }
    var waitOpen by rememberSaveable { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        canPost = ReminderNotifications.canPost(context)
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            val result = snackbar.showSnackbar(
                message.text,
                actionLabel = if (message.undo != null) "Undo" else null,
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) message.undo?.invoke()
        }
    }

    val ready = state as? TodayState.Ready
    val actions = ItemActions(
        onDone = { up, item -> viewModel.done(up, item) },
        onSkip = { up, item -> viewModel.skip(up, item) },
        onMoveTomorrow = { up, item, today -> viewModel.move(up, item, today.plusDays(1)) },
        onMove = { up, item -> moving = up to item },
        onAnswer = { up, item -> answering = up to item },
        onPriority = { up, item, priority -> viewModel.setPriority(up, item, priority) },
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Today")
                        Text(
                            (ready?.day ?: LocalDate.now()).format(LONG_DAY),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(enabled = !sync.running, onClick = onSync) {
                        if (sync.running) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "Sync now")
                        }
                    }
                    IconButton(onClick = onOpenList) {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Open the whole list")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when (val s = state) {
            TodayState.Loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            TodayState.NoList -> Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "This repo has no reminder list. Today shows the list in reminders/upcoming.md.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is TodayState.Ready -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 4.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
            ) {
                sync.error?.let { item { SyncErrorBanner(it, onOpenSettings) } }
                if (!canPost && viewModel.remindersOn) item { NotificationsCard(context) { canPost = ReminderNotifications.canPost(context) } }
                if (s.clash) item { ClashCard(onOpenList) }
                viewModel.warnings.takeIf { it.isNotEmpty() }?.let { warnings -> item { WarningsCard(warnings) } }
                todayContent(
                    s,
                    actions,
                    onOpenEvent = { openEventLine = it.line },
                    onOpenFile = onOpenFile,
                    onToggleLate = viewModel::toggleAllLate,
                    waitOpen = waitOpen,
                    onToggleWait = { waitOpen = !waitOpen },
                    dueToKeepInTouch = dueToKeepInTouch,
                    keepInTouch = keepInTouch,
                )
            }
        }
    }

    // The sheet of one event, with its files and every open item it still has.
    val event = ready?.up?.events?.firstOrNull { it.line == openEventLine }
    if (ready != null && event != null) {
        ModalBottomSheet(onDismissRequest = { openEventLine = null }) {
            EventSheet(
                ready.up,
                event,
                ready.files[event.line].orEmpty(),
                ready.day,
                actions,
                onOpenFile = { path ->
                    openEventLine = null
                    onOpenFile(path)
                },
            )
        }
    }

    answering?.let { (up, item) ->
        AnswerDialog(
            question = ReminderPlan.plainText(item),
            onSave = { answer ->
                viewModel.answer(up, item, answer)
                answering = null
            },
            onDismiss = { answering = null },
        )
    }

    moving?.let { (up, item) ->
        MoveDialog(
            from = item.date ?: LocalDate.now(),
            onMove = { day ->
                viewModel.move(up, item, day)
                moving = null
            },
            onDismiss = { moving = null },
        )
    }
}

/** What each item's checkbox and menu do. */
private class ItemActions(
    val onDone: (Upcoming, Item) -> Unit,
    val onSkip: (Upcoming, Item) -> Unit,
    val onMoveTomorrow: (Upcoming, Item, LocalDate) -> Unit,
    val onMove: (Upcoming, Item) -> Unit,
    val onAnswer: (Upcoming, Item) -> Unit,
    val onPriority: (Upcoming, Item, Priority) -> Unit,
)

/**
 * The screen's lists, in the morning reminder's order: what to do first in a box of its own at the
 * top, then the rest of today, and what can wait folded into one line at the bottom.
 */
private fun LazyListScope.todayContent(
    s: TodayState.Ready,
    actions: ItemActions,
    onOpenEvent: (Event) -> Unit,
    onOpenFile: (String) -> Unit,
    onToggleLate: () -> Unit,
    waitOpen: Boolean,
    onToggleWait: () -> Unit,
    dueToKeepInTouch: List<KeepInTouch.Status>,
    keepInTouch: KeepInTouchCallbacks,
) {
    val d = s.digest
    if (d.first.isNotEmpty()) {
        item(key = "first") { DoFirstBox(s.up, d.first, s.day, actions) }
    }
    if (d.eventsToday.isNotEmpty() || d.today.isNotEmpty() || d.first.isEmpty()) {
        section("Today")
        if (d.eventsToday.isEmpty() && d.today.isEmpty()) {
            item { Hint("Nothing due today.") }
        }
        items(d.eventsToday, key = { "event-${it.line}" }) { ev ->
            EventRow(ev, ReminderPlan.eventLine(ev), s.files[ev.line].orEmpty(), onOpenFile, onClick = { onOpenEvent(ev) })
        }
        items(d.today, key = { "today-${it.line}" }) { item -> ItemRow(s.up, item, s.day, actions, due = false) }
    }

    val late = s.allLate ?: d.overdue
    if (late.isNotEmpty() || d.hidden > 0) {
        section("Still open")
        items(late, key = { "late-${it.line}" }) { item -> ItemRow(s.up, item, s.day, actions, due = true) }
        if (d.hidden > 0) {
            item {
                TextButton(onClick = onToggleLate, modifier = Modifier.padding(start = 8.dp)) {
                    Text(if (s.allLate == null) "Show ${d.hidden} older" else "Show only this week's")
                }
            }
        }
    }

    if (d.questions.isNotEmpty()) {
        section("Questions")
        items(d.questions, key = { "ask-${it.line}" }) { item -> ItemRow(s.up, item, s.day, actions, due = false) }
    }

    keepInTouchSection(dueToKeepInTouch, s.day, keepInTouch)

    if (d.coming.isNotEmpty()) {
        section("Coming up")
        items(d.coming, key = { "coming-${it.line}" }) { ev ->
            val title = "${ReminderPlan.fmtDay(ev.date)}${ev.time?.let { " $it" } ?: ""} · ${ev.title}"
            EventRow(ev, title, s.files[ev.line].orEmpty(), onOpenFile, onClick = { onOpenEvent(ev) })
        }
    }

    if (d.wait.isNotEmpty()) {
        item(key = "wait") { CanWaitHeader(d.wait.size, waitOpen, onToggleWait) }
        if (waitOpen) {
            items(d.wait, key = { "wait-${it.line}" }) { item ->
                ItemRow(s.up, item, s.day, actions, due = item.date?.isBefore(s.day) == true)
            }
        }
    }
}

/** The tasks to do first, in a tinted box at the top of the screen. */
@Composable
private fun DoFirstBox(up: Upcoming, items: List<Item>, today: LocalDate, actions: ItemActions) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Text(
            "Do first",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
        )
        items.forEach { item ->
            key(item.line) { ItemRow(up, item, today, actions, due = item.date?.isBefore(today) == true) }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** The one line that holds what can wait; a tap shows or hides them. */
@Composable
private fun CanWaitHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Can wait ($count)",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Icon(
            if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = if (open) "Hide what can wait" else "Show what can wait",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun LazyListScope.section(title: String) {
    item(key = "section-$title") {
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
private fun EventRow(ev: Event, title: String, files: List<EventFile>, onOpenFile: (String) -> Unit, onClick: () -> Unit) {
    val open = ev.items.count { it.open }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Text("📅 $title", style = MaterialTheme.typography.bodyLarge)
        val where = ev.meta["where"].orEmpty().trim()
        val note = listOfNotNull(
            where.takeIf { it.isNotEmpty() && it !in title },
            if (open > 0) "$open open" else null,
        ).joinToString(" · ")
        if (note.isNotEmpty()) {
            Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        EventFileButtons(files, onOpenFile)
    }
}

/** A button for each file the event names on an `open:` line: a note, or a page such as a guide. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventFileButtons(files: List<EventFile>, onOpenFile: (String) -> Unit) {
    if (files.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        files.forEach { file -> EventFileButton(file, onOpenFile) }
    }
}

@Composable
private fun EventFileButton(file: EventFile, onOpenFile: (String) -> Unit) {
    AssistChip(
        onClick = { onOpenFile(file.path) },
        enabled = !file.missing,
        label = {
            Text(
                (if (file.page) "📱 " else "📄 ") + file.title + if (file.missing) " (not found)" else "",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = Modifier.semantics { contentDescription = if (file.missing) "Not found: ${file.path}" else "Open ${file.title}" },
    )
}

@Composable
private fun ItemRow(up: Upcoming, item: Item, today: LocalDate, actions: ItemActions, due: Boolean, showEvent: Boolean = true) {
    var menu by remember { mutableStateOf(false) }
    val isAsk = item.kind == ItemKind.ASK
    // A red box for what to do first; a faint box and grey text for what can wait.
    val shown = if (isAsk) Priority.NORMAL else ReminderPlan.priority(item, today)
    val boxColors = when (shown) {
        Priority.FIRST -> CheckboxDefaults.colors(uncheckedColor = MaterialTheme.colorScheme.error)
        Priority.WAIT -> CheckboxDefaults.colors(uncheckedColor = MaterialTheme.colorScheme.outline)
        Priority.NORMAL -> CheckboxDefaults.colors()
    }
    val textColor = if (shown == Priority.WAIT) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified
    val note = listOfNotNull(
        item.event?.title?.takeIf { showEvent },
        item.date?.takeIf { due || it != today }?.let { "due ${ReminderPlan.fmtWhen(it, today)}" },
    ).joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = isAsk && item.open) { actions.onAnswer(up, item) }
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = item.mark == 'x',
            enabled = item.open,
            onCheckedChange = { if (item.open) actions.onDone(up, item) },
            colors = boxColors,
        )
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                ReminderPlan.plainText(item),
                style = MaterialTheme.typography.bodyLarge,
                color = textColor,
                textDecoration = if (item.mark == '-') TextDecoration.LineThrough else null,
            )
            if (note.isNotEmpty()) {
                Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (item.open) {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More for this item")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (isAsk) {
                        DropdownMenuItem(text = { Text("Answer…") }, onClick = { menu = false; actions.onAnswer(up, item) })
                    }
                    DropdownMenuItem(text = { Text("Skip") }, onClick = { menu = false; actions.onSkip(up, item) })
                    DropdownMenuItem(text = { Text("Move to tomorrow") }, onClick = { menu = false; actions.onMoveTomorrow(up, item, today) })
                    DropdownMenuItem(text = { Text("Move to another day…") }, onClick = { menu = false; actions.onMove(up, item) })
                    if (!isAsk) {
                        HorizontalDivider()
                        // A tap on the ticked choice takes the mark away. A step of an event today or
                        // tomorrow is "do first" without a mark, so that choice only says why.
                        val auto = shown == Priority.FIRST && item.priority != Priority.FIRST
                        PriorityChoice(
                            "Do first",
                            ticked = shown == Priority.FIRST,
                            note = if (auto) "Its event is today or tomorrow" else null,
                            enabled = !auto,
                        ) {
                            menu = false
                            actions.onPriority(up, item, if (item.priority == Priority.FIRST) Priority.NORMAL else Priority.FIRST)
                        }
                        PriorityChoice("Can wait", ticked = shown == Priority.WAIT) {
                            menu = false
                            actions.onPriority(up, item, if (item.priority == Priority.WAIT) Priority.NORMAL else Priority.WAIT)
                        }
                    }
                }
            }
        }
    }
}

/** "Do first" or "Can wait" in an item's menu, with a tick when it is the item's. */
@Composable
private fun PriorityChoice(label: String, ticked: Boolean, note: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column {
                Text(label)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        leadingIcon = {
            Icon(
                Icons.Filled.Check,
                contentDescription = if (ticked) "Chosen" else null,
                modifier = Modifier.alpha(if (ticked) 1f else 0f),
            )
        },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun EventSheet(
    up: Upcoming,
    ev: Event,
    files: List<EventFile>,
    today: LocalDate,
    actions: ItemActions,
    onOpenFile: (String) -> Unit,
) {
    val open = ev.items.filter { it.open }.sortedBy { it.date }
    LazyColumn(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(ev.title, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${ReminderPlan.fmtDay(ev.date)}${ev.time?.let { " $it" } ?: ""}" +
                        (ev.meta["where"]?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                EventFileButtons(files, onOpenFile)
            }
        }
        if (open.isEmpty()) item { Hint("Nothing left to do for it.") }
        items(open, key = { "sheet-${it.line}" }) { item ->
            ItemRow(up, item, today, actions, due = item.date?.isBefore(today) == true, showEvent = false)
        }
    }
}

@Composable
private fun AnswerDialog(question: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var answer by rememberSaveable { mutableStateOf("") }
    var talking by remember { mutableStateOf(false) }
    val startTalking = rememberMicStarter { talking = true }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(question) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = answer,
                    onValueChange = { answer = it },
                    label = { Text("Your answer") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = startTalking) {
                        Icon(painterResource(R.drawable.ic_mic), contentDescription = "Say the answer")
                    }
                    Text(
                        "It goes to the list's inbox, and the next Claude session puts it where it belongs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = answer.isNotBlank(), onClick = { onSave(answer) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (talking) {
        VoiceDialog(
            onText = { text -> answer = listOf(answer.trim(), text.trim()).filter { it.isNotEmpty() }.joinToString(" ") },
            onClose = { talking = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveDialog(from: LocalDate, onMove: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val start = maxOf(from, LocalDate.now()).plusDays(1)
    val picker = rememberDatePickerState(initialSelectedDateMillis = start.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = picker.selectedDateMillis != null,
                onClick = {
                    picker.selectedDateMillis?.let { onMove(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                },
            ) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DatePicker(state = picker)
    }
}

@Composable
private fun NotificationsCard(context: Context, onChanged: () -> Unit) {
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked = true
        onChanged()
    }
    InfoCard(
        title = "Turn on notifications",
        text = "Butler reminds you at 8:00 of what is due, and at 20:00 the evening before an event. It needs " +
            "your permission to show notifications.",
    ) {
        OutlinedButton(onClick = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !asked) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }) { Text("Allow notifications") }
    }
}

@Composable
private fun ClashCard(onOpenList: () -> Unit) {
    InfoCard(
        title = "The list was changed on the phone and on the PC",
        text = "Some lines hold both versions. Open the list and choose which to keep; until then, " +
            "nothing on this screen can change it.",
    ) {
        OutlinedButton(onClick = onOpenList) { Text("Open the list") }
    }
}

@Composable
private fun WarningsCard(warnings: List<String>) {
    InfoCard(title = "The list needs a look", text = warnings.joinToString("\n"))
}

@Composable
private fun InfoCard(title: String, text: String, action: (@Composable () -> Unit)? = null) {
    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) {
                Spacer(Modifier.height(2.dp))
                action()
            }
        }
    }
}

private val LONG_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
