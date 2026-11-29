package com.azizjon.notes.people.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** People's sections. Its Assistant section became the one assistant in the Today box in Notes 2.6. */
enum class AppSection(val label: String) {
    CHECKIN("Check-in"),
    PEOPLE("People"),
    NEEDS("Needs"),
    SETTINGS("Settings"),
}

/**
 * The People tab: what Network App was until Notes 2.5, with its sections in a row at the top and the
 * app's own tabs ([bottomBar]) at the bottom. Talking to the assistant about people happens in the
 * Today box (from 2.6), whose replies link here to the people they read or changed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleApp(
    viewModel: NetworkViewModel,
    bottomBar: @Composable () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val saveState by viewModel.saveState.collectAsStateWithLifecycle()
    val feedbackState by viewModel.feedbackState.collectAsStateWithLifecycle()
    val checkinList by viewModel.checkinList.collectAsStateWithLifecycle()
    val checkinSettings by viewModel.checkinSettings.collectAsStateWithLifecycle()
    val requestedSection by viewModel.requestedSection.collectAsStateWithLifecycle()
    val requestedPerson by viewModel.requestedPerson.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val movedFromNetworkApp by viewModel.movedFromNetworkApp.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var section by rememberSaveable { mutableStateOf(AppSection.PEOPLE) }
    var selectedPersonId by rememberSaveable { mutableStateOf<Long?>(null) }
    val sectionState = rememberSaveableStateHolder()

    LaunchedEffect(message) {
        val value = message ?: return@LaunchedEffect
        snackbar.showSnackbar(value)
        viewModel.clearMessage()
    }

    // A notification can ask for a section.
    LaunchedEffect(requestedSection) {
        val target = requestedSection ?: return@LaunchedEffect
        selectedPersonId = null
        section = target
        viewModel.clearRequestedSection()
    }

    // A link under the assistant's reply on Today opens that person.
    LaunchedEffect(requestedPerson) {
        val target = requestedPerson ?: return@LaunchedEffect
        selectedPersonId = target
        viewModel.clearRequestedPerson()
    }

    // Back from a person returns to the list they were opened from instead of
    // closing the app.
    BackHandler(enabled = selectedPersonId != null) { selectedPersonId = null }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (selectedPersonId == null) {
                Surface(Modifier.windowInsetsPadding(WindowInsets.statusBars)) {
                    PrimaryScrollableTabRow(selectedTabIndex = section.ordinal, edgePadding = 8.dp) {
                        AppSection.entries.forEach { item ->
                            val count = if (item == AppSection.CHECKIN) checkinList.count else 0
                            Tab(
                                selected = section == item,
                                onClick = { section = item },
                                text = {
                                    BadgedBox(badge = { if (count > 0) Badge { Text(if (count > 99) "99+" else count.toString()) } }) {
                                        Text(item.label, maxLines = 1)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
        bottomBar = { if (selectedPersonId == null) bottomBar() },
    ) { padding ->
        // Each section's own top bar would add the status bar's height again; the tab row has it.
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            val selected = selectedPersonId?.let(snapshot::person)
            if (selected != null) {
                PersonDetailScreen(
                    person = selected,
                    snapshot = snapshot,
                    onBack = { selectedPersonId = null },
                    onSave = viewModel::savePerson,
                    onDeletePerson = { person ->
                        viewModel.deletePerson(person) { selectedPersonId = null }
                    },
                    onAddInteraction = viewModel::addInteraction,
                    onAddNeed = viewModel::addNeed,
                    onAddCapability = viewModel::addCapability,
                    onAddAffiliation = viewModel::addAffiliation,
                    onAddFact = viewModel::addFact,
                    onDeleteInteraction = viewModel::deleteInteraction,
                    onMoveInteraction = { interactionId, destination ->
                        // Follow the note to its new home: seeing it land is the
                        // only confirmation that the right person was chosen.
                        viewModel.moveInteraction(interactionId, destination) { selectedPersonId = it }
                    },
                    onDeleteNeed = viewModel::deleteNeed,
                    onDeleteCapability = viewModel::deleteCapability,
                    onDeleteAffiliation = viewModel::deleteAffiliation,
                    onSetAffiliationCurrent = viewModel::setAffiliationCurrent,
                    onDeleteFact = viewModel::deleteFact,
                )
            } else {
                // Each section keeps its list, filter, and scroll position while a
                // person is open, so Back lands where the user left off.
                sectionState.SaveableStateProvider(section.name) {
                    when (section) {
                        AppSection.CHECKIN -> CheckinScreen(
                            list = checkinList,
                            snapshot = snapshot,
                            settings = checkinSettings,
                            onOpenPerson = { selectedPersonId = it },
                            onAddPerson = viewModel::checkinAddPerson,
                            onLinkPerson = viewModel::checkinLinkPerson,
                            onAddNote = viewModel::checkinAddNote,
                            onPeopleStatus = viewModel::setCheckinStatus,
                            onSkipAllNew = viewModel::skipAllNewPeople,
                            onNeedStillOpen = viewModel::confirmNeedStillOpen,
                            onNeedDone = viewModel::closeNeedFromCheckin,
                            onPositionStill = viewModel::confirmPosition,
                            onPositionLeft = viewModel::endPosition,
                            onRecordStatus = viewModel::setRecordCheckinStatus,
                            onSetEvening = viewModel::setEveningReminder,
                            onSetContacts = viewModel::setContactsSource,
                            onSetChats = viewModel::setChatsSource,
                            onRefresh = viewModel::refreshCheckinSources,
                        )
                        AppSection.PEOPLE -> PeopleScreen(
                            snapshot = snapshot,
                            onOpenPerson = { selectedPersonId = it },
                            onSavePerson = viewModel::savePerson,
                        )
                        AppSection.NEEDS -> NeedsScreen(
                            snapshot = snapshot,
                            onOpenPerson = { selectedPersonId = it },
                            onSetHelped = viewModel::setNeedHelped,
                            onSetActive = viewModel::setNeedActive,
                        )
                        AppSection.SETTINGS -> SettingsScreen(
                            saveState = saveState,
                            feedbackState = feedbackState,
                            peopleCount = snapshot.people.size,
                            movedFromNetworkApp = movedFromNetworkApp,
                            onOpenAppSettings = onOpenAppSettings,
                            onSaveNow = viewModel::saveNow,
                            onSaveRemovingPeople = viewModel::saveRemovingPeople,
                            onLoadFromLife = viewModel::loadFromLife,
                            onSetTestBuildOwnsFolder = viewModel::setTestBuildOwnsFolder,
                            onDeleteFeedback = viewModel::deleteFeedback,
                            onClearFeedback = viewModel::clearAllFeedback,
                        )
                    }
                }
            }
        }
    }
}
