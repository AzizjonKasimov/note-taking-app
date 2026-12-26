package com.azizjon.notes.ui

import android.net.Uri
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.azizjon.notes.NotesApplication
import com.azizjon.notes.life.Connection
import com.azizjon.notes.life.LinkTarget
import com.azizjon.notes.life.Pages
import com.azizjon.notes.life.RepoItem
import com.azizjon.notes.people.ui.NetworkViewModel
import com.azizjon.notes.people.ui.PeopleApp
import com.azizjon.notes.reminders.Reminders
import com.azizjon.notes.ui.theme.AppThemeMode
import com.azizjon.notes.update.UpdatePrompt
import kotlinx.coroutines.launch

object Routes {
    const val TODAY = "today"
    const val LIST = "list"
    const val EDIT = "edit"
    const val GUIDE = "guide"
    const val FOLDER = "folder"
    const val SETTINGS = "settings"
    const val TRASH = "trash"
    const val PEOPLE = "people"
    const val ARG_PATH = "path"
    const val ARG_NEW = "new"
    const val ARG_VOICE = "voice"
    const val ARG_HEADING = "heading"
    fun edit(path: String, isNew: Boolean = false, voice: Boolean = false, heading: String? = null) =
        "$EDIT?$ARG_PATH=${Uri.encode(path)}&$ARG_NEW=$isNew&$ARG_VOICE=$voice" +
            heading?.let { "&$ARG_HEADING=${Uri.encode(it)}" }.orEmpty()

    fun guide(path: String) = "$GUIDE?$ARG_PATH=${Uri.encode(path)}"

    fun folder(path: String) = "$FOLDER?$ARG_PATH=${Uri.encode(path)}"

    /** Where a file of the repo opens: a page in the guide viewer, a note in its read view. */
    fun open(path: String) = if (Pages.isPage(path)) guide(path) else edit(path)
}

/**
 * App entry composable: the connect screen until the repo is on the phone, then Today, the notes, and
 * People. [people] belongs to the activity, so the People tab keeps its place between tabs.
 */
@Composable
fun NotesApp(
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    people: NetworkViewModel,
) {
    val viewModel: NotesViewModel = viewModel(factory = NotesViewModel.Factory)
    val startupState by viewModel.startupState.collectAsStateWithLifecycle()
    val connection by viewModel.connection.collectAsStateWithLifecycle()

    when {
        connection !is Connection.Ready -> ConnectScreen(viewModel, connection)
        startupState is AppStartupState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        else -> {
            val start = (startupState as? AppStartupState.ResumeEditor)?.let { Routes.edit(it.path, it.isNew) }
            NotesNavGraph(viewModel, people, start ?: Routes.TODAY, themeMode, onThemeModeChange)
        }
    }

    // Checks for a newer release on launch and offers a one-tap in-app update.
    UpdatePrompt()
}

@Composable
private fun todayViewModel(): TodayViewModel = viewModel(factory = TodayViewModel.Factory)

@Composable
private fun NotesNavGraph(
    viewModel: NotesViewModel,
    people: NetworkViewModel,
    startDestination: String,
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    var creatingNote by remember { mutableStateOf(false) }
    // The file whose sheet (open, save, share) shows over the screen that named it.
    var fileShown by rememberSaveable { mutableStateOf<String?>(null) }

    fun addNote(voice: Boolean) {
        if (creatingNote) return
        creatingNote = true
        scope.launch {
            try {
                runCatching { viewModel.startNewNote() }
                    .onSuccess { path -> navController.navigate(Routes.edit(path, isNew = true, voice = voice)) }
            } finally {
                creatingNote = false
            }
        }
    }

    fun showToday() = navController.navigate(Routes.TODAY) {
        popUpTo(Routes.TODAY)
        launchSingleTop = true
    }

    fun selectTab(tab: MainTab) = when (tab) {
        MainTab.TODAY -> showToday()
        MainTab.NOTES -> navController.navigate(Routes.LIST) { launchSingleTop = true }
        MainTab.PEOPLE -> navController.navigate(Routes.PEOPLE) { launchSingleTop = true }
    }

    fun openPerson(id: Long) {
        people.openPerson(id)
        selectTab(MainTab.PEOPLE)
    }

    /** Opens what a link in the note at [from] leads to; the text to show instead when it leads nowhere. */
    val browser = LocalUriHandler.current
    suspend fun openLink(target: LinkTarget, from: NavBackStackEntry): String? {
        if (target is LinkTarget.Web) {
            return if (runCatching { browser.openUri(target.url) }.isSuccess) null else "No app on this phone opens ${target.url}"
        }
        if (target !is LinkTarget.InRepo) return "This link leads out of your notes."
        val item = viewModel.itemAt(target.path)
        // A second tap, made while the first one's screen opens, would open it twice.
        if (navController.currentBackStackEntry != from) return null
        when (item) {
            RepoItem.NOTE -> navController.navigate(Routes.edit(target.path, heading = target.heading))
            RepoItem.PAGE -> navController.navigate(Routes.guide(target.path))
            RepoItem.FOLDER -> navController.navigate(Routes.folder(target.path))
            RepoItem.FILE -> fileShown = target.path
            RepoItem.NOTHING -> return "Not on this phone: ${target.path}"
        }
        return null
    }

    // A share from another app fills the box on Today, and a keep-in-touch reminder's Ideas sends
    // from it, so Today shows, unless a note is open in the editor.
    val app = LocalContext.current.applicationContext as NotesApplication
    val composer = app.composer
    val boxRequested by composer.openRequested.collectAsStateWithLifecycle()
    LaunchedEffect(boxRequested) {
        if (!boxRequested) return@LaunchedEffect
        val route = navController.currentDestination?.route
        // Already on Today, going there again would rebuild the screen and lose what it holds open,
        // such as the assistant's permission question for an Ideas message.
        if (route != Routes.TODAY && route?.startsWith(Routes.EDIT) != true) showToday()
        composer.openHandled()
    }

    // A reminder tapped while the app is open shows Today, unless a note is open in the editor.
    val reminders = app.reminders
    LaunchedEffect(Unit) {
        reminders.openToday.collect {
            if (navController.currentDestination?.route?.startsWith(Routes.EDIT) != true) showToday()
        }
    }

    NavHost(navController = navController, startDestination = startDestination) {
        composable(Routes.TODAY) {
            val sync by viewModel.syncStatus.collectAsStateWithLifecycle()
            val network by people.snapshot.collectAsStateWithLifecycle()
            TodayScreen(
                viewModel = todayViewModel(),
                sync = sync,
                onSync = viewModel::syncNow,
                onOpenList = { navController.navigate(Routes.edit(Reminders.UPCOMING)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenFile = { path -> navController.navigate(Routes.open(path)) },
                onOpenPerson = ::openPerson,
                onOpenPeople = { selectTab(MainTab.PEOPLE) },
                bottomBar = {
                    AssistantBar(
                        session = app.assistant,
                        composer = composer,
                        drafts = app.people.drafts,
                        personName = { id -> network.person(id)?.name },
                        onOpenPerson = ::openPerson,
                        onOpenFile = { path -> navController.navigate(Routes.open(path)) },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                        tabs = { MainTabs(MainTab.TODAY, ::selectTab) },
                    )
                },
            )
        }
        composable(Routes.LIST) {
            NotesListScreen(
                viewModel = viewModel,
                onAddNote = { addNote(voice = false) },
                onAddVoiceNote = { addNote(voice = true) },
                onOpenNote = { path -> navController.navigate(Routes.open(path)) },
                onOpenFile = { path -> fileShown = path },
                onOpenTrash = { navController.navigate(Routes.TRASH) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                bottomBar = { MainTabs(MainTab.NOTES, ::selectTab) },
            )
        }
        composable(
            route = "${Routes.EDIT}?${Routes.ARG_PATH}={${Routes.ARG_PATH}}" +
                "&${Routes.ARG_NEW}={${Routes.ARG_NEW}}&${Routes.ARG_VOICE}={${Routes.ARG_VOICE}}" +
                "&${Routes.ARG_HEADING}={${Routes.ARG_HEADING}}",
            arguments = listOf(
                navArgument(Routes.ARG_PATH) {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument(Routes.ARG_NEW) {
                    type = NavType.BoolType
                    defaultValue = false
                },
                navArgument(Routes.ARG_VOICE) {
                    type = NavType.BoolType
                    defaultValue = false
                },
                navArgument(Routes.ARG_HEADING) {
                    type = NavType.StringType
                    nullable = true
                },
            ),
        ) { backStackEntry ->
            val args = backStackEntry.arguments
            NoteEditScreen(
                viewModel = viewModel,
                path = args?.getString(Routes.ARG_PATH).orEmpty(),
                isNew = args?.getBoolean(Routes.ARG_NEW) ?: false,
                startVoice = args?.getBoolean(Routes.ARG_VOICE) ?: false,
                heading = args?.getString(Routes.ARG_HEADING),
                onOpenLink = { target -> openLink(target, backStackEntry) },
                onDone = {
                    if (!navController.popBackStack()) {
                        navController.navigate(Routes.TODAY) {
                            popUpTo(navController.graph.startDestinationId) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
            )
        }
        composable(
            route = "${Routes.GUIDE}?${Routes.ARG_PATH}={${Routes.ARG_PATH}}",
            arguments = listOf(
                navArgument(Routes.ARG_PATH) {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            GuideScreen(
                viewModel = viewModel,
                path = backStackEntry.arguments?.getString(Routes.ARG_PATH).orEmpty(),
                darkTheme = themeMode.isDark(isSystemInDarkTheme()),
                onBack = { if (!navController.popBackStack()) showToday() },
            )
        }
        composable(
            route = "${Routes.FOLDER}?${Routes.ARG_PATH}={${Routes.ARG_PATH}}",
            arguments = listOf(
                navArgument(Routes.ARG_PATH) {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            FolderScreen(
                viewModel = viewModel,
                path = backStackEntry.arguments?.getString(Routes.ARG_PATH).orEmpty(),
                onOpenNote = { path -> navController.navigate(Routes.open(path)) },
                onOpenFile = { path -> fileShown = path },
                onOpenFolder = { path -> navController.navigate(Routes.folder(path)) },
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                viewModel = viewModel,
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.TRASH) {
            TrashScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.PEOPLE) {
            PeopleApp(
                viewModel = people,
                bottomBar = { MainTabs(MainTab.PEOPLE, ::selectTab) },
            )
        }
    }

    fileShown?.let { path -> FileSheet(path, app.fileExport, onDismiss = { fileShown = null }) }
}
