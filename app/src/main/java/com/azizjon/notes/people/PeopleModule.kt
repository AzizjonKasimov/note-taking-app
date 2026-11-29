package com.azizjon.notes.people

import android.app.Application
import com.azizjon.notes.BuildConfig
import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.life.LifeRepository
import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.people.life.PeopleBase
import com.azizjon.notes.people.life.PeopleRepo
import java.io.File
import kotlinx.coroutines.flow.map
import com.azizjon.notes.people.ai.CaptureDraftStore
import com.azizjon.notes.people.checkin.CheckinRepository
import com.azizjon.notes.people.checkin.CheckinSettings
import com.azizjon.notes.people.checkin.ContactsScanner
import com.azizjon.notes.people.data.AssistantStore
import com.azizjon.notes.people.data.NetworkDatabase
import com.azizjon.notes.people.data.NetworkRepository
import com.azizjon.notes.people.life.PcDrafts
import com.azizjon.notes.people.life.PeopleInLife
import com.azizjon.notes.people.life.PeopleSaveState
import com.azizjon.notes.people.life.PeopleSaver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The People part of the app, which was Network App until Notes 2.5: the people records, the
 * check-in, their copy in the notes repo (`people/`), and drafts from the PC. From 2.6 the one
 * assistant in the Today box reads and changes the records ([assistantStore]). One instance for the
 * process, kept by [com.azizjon.notes.NotesApplication] like the app's other singletons.
 *
 * The records live in their own database on the phone; [saver] writes a readable copy into the
 * notes repo a few seconds after each change (the user's decision of 2026-11-28).
 */
class PeopleModule(
    private val context: Application,
    /** The notes repo, which holds People's copy and the PC's drafts. */
    val life: LifeRepository,
) {
    /** For work that must finish even when no screen is open, such as recording a chat notification or a save. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val repository: NetworkRepository by lazy {
        NetworkRepository(NetworkDatabase.get(context).networkDao())
    }
    val assistantStore: AssistantStore by lazy { AssistantStore(NetworkDatabase.get(context)) }
    val saveState: PeopleSaveState by lazy { PeopleSaveState(context) }
    val peopleInLife: PeopleInLife by lazy {
        val repo = object : PeopleRepo {
            override fun isCloned(): Boolean = life.isCloned()
            override suspend fun <T> readTree(block: (NoteFiles) -> T): T = life.readTree(block)
            override suspend fun commitEdit(edit: (read: (String) -> String?) -> FileEdit?): Set<String> = life.commitEdit(edit)
            override suspend fun isPrivateOnGitHub(): Boolean? = life.isPrivateOnGitHub()
        }
        PeopleInLife(
            life = repo,
            repository = repository,
            base = PeopleBase(File(context.noBackupFilesDir, "people-base")),
            ownsFolder = { !BuildConfig.DEBUG || saveState.testBuildOwnsFolder },
        )
    }
    val saver: PeopleSaver by lazy { PeopleSaver(peopleInLife, saveState, appScope, life.sync.map { it.lastSyncAt }) }
    val drafts: PcDrafts by lazy { PcDrafts(peopleInLife, appScope, life) }
    val captureDraftStore: CaptureDraftStore by lazy { CaptureDraftStore(context) }
    val checkinSettings: CheckinSettings by lazy { CheckinSettings(context) }
    val checkins: CheckinRepository by lazy {
        CheckinRepository(NetworkDatabase.get(context), ContactsScanner(context), appScope)
    }
}
