package com.azizjon.notes

import android.app.Application
import com.azizjon.notes.assistant.Assistant
import com.azizjon.notes.assistant.AssistantChange
import com.azizjon.notes.assistant.AssistantChoiceStore
import com.azizjon.notes.assistant.AssistantComposer
import com.azizjon.notes.assistant.AssistantConsentStore
import com.azizjon.notes.assistant.AssistantRepo
import com.azizjon.notes.assistant.AssistantSession
import com.azizjon.notes.assistant.AssistantTools
import com.azizjon.notes.assistant.FileChange
import com.azizjon.notes.assistant.GatewayClient
import com.azizjon.notes.assistant.PeopleActions
import com.azizjon.notes.people.ai.AiRequestService
import com.azizjon.notes.people.ai.PeopleTools
import com.azizjon.notes.people.ai.PendingAction
import com.azizjon.notes.people.ai.PhotoPreparer
import com.azizjon.notes.people.ai.carryOut
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.RowChange
import com.azizjon.notes.people.feedback.installedAppVersion
import com.azizjon.notes.people.followup.KeepInTouch
import com.azizjon.notes.people.followup.KeepInTouchActions
import com.azizjon.notes.people.life.PeopleMerge
import com.azizjon.notes.data.ActiveEditorSessionStore
import com.azizjon.notes.data.NotebookImageStore
import com.azizjon.notes.life.Connection
import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.life.FileExport
import com.azizjon.notes.life.FolderAppearanceStore
import com.azizjon.notes.life.LifeRepository
import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.life.SyncWorker
import com.azizjon.notes.life.TokenStore
import com.azizjon.notes.people.PeopleModule
import com.azizjon.notes.people.PeopleStorage
import com.azizjon.notes.reminders.ReminderAlarms
import com.azizjon.notes.reminders.ReminderNotifications
import com.azizjon.notes.reminders.Reminders
import com.azizjon.notes.voice.ModelStore
import com.azizjon.notes.voice.VoiceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.ZoneId

/** Owns the single repository/voice instances for the process (simple manual DI). */
class NotesApplication : Application() {
    /** Work that outlives a screen, such as a dictation, a sync, or the speech model's download. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val voice: VoiceController by lazy { VoiceController(this, ModelStore(this, appScope), appScope) }
    val activeEditorSessionStore: ActiveEditorSessionStore by lazy { ActiveEditorSessionStore(this) }
    val notebookImageStore: NotebookImageStore by lazy { NotebookImageStore(this) }
    val folderAppearance: FolderAppearanceStore by lazy { FolderAppearanceStore(this) }
    /** The notes repo; People's files in it merge record by record in a sync (2.7). */
    val life: LifeRepository by lazy { LifeRepository(this, appScope, PeopleMerge.fileMerger) }
    /** Opens, saves, and shares the repo's other files, such as a PDF. */
    val fileExport: FileExport by lazy { FileExport(this, life) }

    /** The reminder list's reminders; the 08:00 one also names who to keep in touch with (2.14). */
    val reminders: Reminders by lazy {
        Reminders(this, life) { today ->
            val due = KeepInTouch.due(people.repository.snapshot(), today, ZoneId.systemDefault())
            ReminderNotifications.KeepInTouchDue(
                lines = due.take(KeepInTouch.ON_TODAY).map { "${it.person.name} (${KeepInTouch.lastTalkLabel(it, today).lowercase()})" },
                count = due.size,
            )
        }
    }

    /** The AI gateway's key, which the user enters in Settings. */
    val gatewayKey: TokenStore by lazy { TokenStore(this, TokenStore.GATEWAY_PREFS_NAME, TokenStore.GATEWAY_KEY_ALIAS) }

    /** People (Network App until 2.5): its records, their files in the notes repo, and PC drafts. */
    val people: PeopleModule by lazy { PeopleModule(this, life) }

    /** What is being written in the Today box, which shares and PC drafts fill too, and Ideas sends from. */
    val composer: AssistantComposer by lazy { AssistantComposer(appScope, people.captureDraftStore, PhotoPreparer(this)) }

    /** Done, Later, Ideas, and how often, for Today's and the People tab's keep-in-touch reminders (2.14). */
    val keepInTouch: KeepInTouchActions by lazy { KeepInTouchActions(people.repository, composer) }

    /**
     * The "tell me anything" box on Today: the assistant's conversation since the app started. From
     * 2.6 it is the one assistant, for the notes and for People (the user's decision of 2026-11-27).
     */
    val assistant: AssistantSession by lazy {
        val repo = object : AssistantRepo {
            override suspend fun <T> read(block: (NoteFiles) -> T): T = life.readTree(block)
            override suspend fun commitEdit(edit: (read: (String) -> String?) -> FileEdit?): Set<String> = life.commitEdit(edit)
        }
        val store = people.assistantStore
        val runner = Assistant(
            gateway = GatewayClient(
                token = { gatewayKey.read() },
                baseUrl = BuildConfig.GATEWAY_URL.ifEmpty { GatewayClient.BASE_URL },
            ),
            tools = AssistantTools(repo),
            repo = repo,
            // Each write the tools make is in People's files in the notes repo when it returns (2.8).
            people = PeopleTools(store),
            afterTurn = { changes ->
                // A new event gets its checklist's steps at once, as the bot added them after each reply.
                if (changes.none { Reminders.UPCOMING in it.paths }) {
                    emptyList()
                } else {
                    listOfNotNull(
                        reminders.expandNow()?.let { added ->
                            AssistantChange(
                                summary = added.message.removePrefix("Reminders: ").replaceFirstChar { it.uppercase() },
                                files = listOf(FileChange(Reminders.UPCOMING, added.before, added.after)),
                            )
                        },
                    )
                }
            },
        )
        AssistantSession(
            scope = appScope,
            assistant = runner,
            repo = repo,
            choices = AssistantChoiceStore(this),
            people = object : PeopleActions {
                // Each change to People is written to its files as it is made (2.8).
                override fun changing() = Unit
                override fun changed() = Unit
                override suspend fun undo(rows: List<RowChange>) {
                    store.undo(rows, System.currentTimeMillis())
                }
                override suspend fun carryOut(action: PendingAction): String = action.carryOut(store)
                override suspend fun report(feedback: AiFeedbackEntity) {
                    people.repository.recordFeedback(feedback)
                }
            },
            consent = AssistantConsentStore(this),
            // A turn takes tens of seconds; leaving the app meanwhile must not freeze or kill it.
            holding = { block -> AiRequestService.holdingProcess(this) { block() } },
            appVersion = { installedAppVersion(this) },
        )
    }

    override fun onCreate() {
        super.onCreate()
        // JGit looks for its own settings under user.home, which Android leaves empty.
        System.setProperty("user.home", filesDir.absolutePath)
        // The app's old GitHub backup of its own notes is gone, and so is the token it kept for it.
        deleteSharedPreferences("github_backup_secrets")
        deleteSharedPreferences("github_backup")
        // So is People's encrypted backup and PC inbox, which only test builds of 2026-11-27 had,
        // with a GitHub token, a passphrase, and the inbox's private key.
        deleteSharedPreferences("people_backup_secrets")
        deleteSharedPreferences("people_backup")
        deleteSharedPreferences("people_pc_inbox")
        // People's own assistant and its permission, which covered its records only, became the one
        // assistant in 2.6, which asks again.
        deleteSharedPreferences(PeopleStorage.ASSISTANT_PREFS)
        // People's check-in went in 2.14, when People became keep-in-touch reminders: its evening
        // reminder, its settings, and the contact and chat names it kept on the phone go with it.
        PeopleStorage.removeCheckin(this)
        if (life.isCloned()) SyncWorker.schedulePeriodic(this)
        // From 2.8 People's records live only in their files: they are read now, and every sync runs
        // around them, so People takes in what changed elsewhere whether or not a screen is open.
        people.store.open(people.appScope)
        // The reminders' alarms follow the connection: set once the repo is on the phone, gone without it.
        // People reads its files once they are on the phone, and forgets them when they go.
        appScope.launch {
            life.connection.collect { state ->
                when (state) {
                    Connection.Ready -> {
                        reminders.schedule()
                        people.store.open(people.appScope)
                    }
                    Connection.Off -> {
                        ReminderAlarms.schedule(this@NotesApplication, on = false)
                        ReminderNotifications.cancelAll(this@NotesApplication)
                        people.appScope.launch { people.store.clear() }
                    }
                    is Connection.Cloning -> Unit
                }
            }
        }
    }
}
