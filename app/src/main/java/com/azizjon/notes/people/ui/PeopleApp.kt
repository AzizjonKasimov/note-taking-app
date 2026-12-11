package com.azizjon.notes.people.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The People tab. Until 2.13 it was what Network App had been (a check-in, the people with their
 * edit screens, and the needs); from 2.14 it keeps the user in touch with the people he knows: who
 * is due to be contacted again ([KeepInTouchList]), and each person's page ([PersonPage]). What he
 * learns about someone still goes through the assistant on Today, whose replies link here.
 */
@Composable
fun PeopleApp(
    viewModel: NetworkViewModel,
    bottomBar: @Composable () -> Unit,
) {
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val overview by viewModel.overview.collectAsStateWithLifecycle()
    val today by viewModel.today.collectAsStateWithLifecycle()
    val requestedPerson by viewModel.requestedPerson.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var selectedPersonId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Kept here, so Back from a person lands where the list was.
    val listState = rememberLazyListState()

    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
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

    // A link under the assistant's reply on Today, or a card there, opens that person.
    LaunchedEffect(requestedPerson) {
        val target = requestedPerson ?: return@LaunchedEffect
        selectedPersonId = target
        viewModel.clearRequestedPerson()
    }

    // Back from a person returns to the list instead of closing the app.
    BackHandler(enabled = selectedPersonId != null) { selectedPersonId = null }

    val selected = selectedPersonId?.let(snapshot::person)
    if (selected != null) {
        PersonPage(
            person = selected,
            snapshot = snapshot,
            status = (overview.due + overview.next + overview.never).firstOrNull { it.person.id == selected.id },
            today = today,
            snackbar = snackbar,
            onBack = { selectedPersonId = null },
            onIdeas = viewModel::ideas,
            onDone = viewModel::reachedOut,
            onLater = viewModel::later,
            onSetEvery = viewModel::setEvery,
        )
    } else {
        KeepInTouchList(
            overview = overview,
            today = today,
            listState = listState,
            snackbar = snackbar,
            onOpenPerson = { selectedPersonId = it },
            bottomBar = bottomBar,
        )
    }
}
