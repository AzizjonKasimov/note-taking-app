package com.azizjon.notes.people

import android.app.Application
import com.azizjon.notes.BuildConfig
import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.life.LifeRepository
import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.people.ai.CaptureDraftStore
import com.azizjon.notes.people.data.AssistantStore
import com.azizjon.notes.people.data.NetworkRepository
import com.azizjon.notes.people.life.LegacyPeopleDatabase
import com.azizjon.notes.people.life.PcDrafts
import com.azizjon.notes.people.life.PeopleDrafts
import com.azizjon.notes.people.life.PeopleRepo
import com.azizjon.notes.people.life.PeopleSaveState
import com.azizjon.notes.people.life.PeopleStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The People part of the app, which was Network App until Notes 2.5: the people records and drafts
 * from the PC. From 2.6 the one assistant in the Today box reads and changes the records
 * ([assistantStore]); from 2.14 the People tab and Today remind the user to keep in touch with them
 * ([com.azizjon.notes.people.followup.KeepInTouch]), in place of Network App's check-in and needs.
 * One instance for the process, kept by [com.azizjon.notes.NotesApplication] like the app's other
 * singletons.
 *
 * From 2.8 the records live only in their files in the notes repo (`people/`), which [store] reads
 * at the start and writes with each change; there is no database (the user's decision of
 * 2026-11-29).
 */
class PeopleModule(
    private val context: Application,
    /** The notes repo, which holds People's files and the PC's drafts. */
    val life: LifeRepository,
) {
    /** For work that must finish even when no screen is open, such as a save or a read after a sync. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val repo = object : PeopleRepo {
        override fun isCloned(): Boolean = life.isCloned()
        override suspend fun <T> readTree(block: (NoteFiles) -> T): T = life.readTree(block)
        override suspend fun commitEdit(edit: (read: (String) -> String?) -> FileEdit?): Set<String> = life.commitEdit(edit)
        override suspend fun isPrivateOnGitHub(): Boolean? = life.isPrivateOnGitHub()
    }

    val saveState: PeopleSaveState by lazy { PeopleSaveState(context) }

    /** A test build writes the people folder only once that is switched on in People's settings; the released app always does. */
    private val ownsFolder: () -> Boolean = { !BuildConfig.DEBUG || saveState.testBuildOwnsFolder }

    /** People's records, from their files; every sync of the notes repo runs around it. */
    val store: PeopleStore by lazy {
        PeopleStore(
            life = repo,
            local = saveState,
            ownsFolder = ownsFolder,
            background = appScope,
            legacy = LegacyPeopleDatabase(context),
        ).also { life.syncWatcher = it }
    }

    val repository: NetworkRepository by lazy { NetworkRepository(store.dao, store) }
    val assistantStore: AssistantStore by lazy { AssistantStore(store.dao, store) }
    val drafts: PcDrafts by lazy { PcDrafts(PeopleDrafts(repo, ownsFolder), appScope, life) }
    val captureDraftStore: CaptureDraftStore by lazy { CaptureDraftStore(context) }
}
