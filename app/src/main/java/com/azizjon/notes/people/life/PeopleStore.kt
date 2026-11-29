package com.azizjon.notes.people.life

import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.life.SyncWatcher
import com.azizjon.notes.people.checkin.CheckinEntity
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.MemoryNetworkDao
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PeopleJson
import com.azizjon.notes.people.data.PeopleTransactions
import java.time.ZoneId
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

open class PeopleSaveException(message: String) : Exception(message)

/** What People needs of the notes repo; the app's is the life repo's clone, tests pass a folder. */
interface PeopleRepo {
    fun isCloned(): Boolean

    /** Runs [block] alone on the clone's files. It must only read. */
    suspend fun <T> readTree(block: (NoteFiles) -> T): T

    /** Changes files and commits just them; the edit reads the files as they are at that moment. Returns the paths it committed. */
    suspend fun commitEdit(edit: (read: (String) -> String?) -> FileEdit?): Set<String>

    /** Whether GitHub says the repo is private; null for a repo that is not on GitHub. */
    suspend fun isPrivateOnGitHub(): Boolean?
}

/** What GitHub last said about the notes repo, and when. */
data class PrivateAnswer(val isPrivate: Boolean, val at: Long)

/** What People keeps on the phone besides the files: never in the notes repo, never in Android's backup. */
interface PeopleLocal {
    /** The highest id each kind of record has been given, so none is given twice. */
    var idMarks: Map<String, Long>
    var privateAnswer: PrivateAnswer?
    var lastSavedAt: Long

    /** Whether the database Notes kept People in until 2.7 has been read and removed. */
    var movedOffDatabase: Boolean
}

/** Where People's files stand, for People's settings. */
data class PeopleStatus(
    /** The files have been read since the app started. */
    val loaded: Boolean = false,
    /** Whether this build writes the people folder: always, but a test build only once switched on. */
    val owns: Boolean = true,
    val lastSavedAt: Long = 0,
    /** Why the last change or look could not be written, or what could not be read. */
    val error: String? = null,
    /** What the last look took in of the changes made elsewhere, in one line. */
    val lastTakeIn: String? = null,
    /** How many people's files the folder holds. */
    val folderPeople: Int = 0,
)

/** What a look at the people folder took in of the changes made elsewhere, such as by an agent on the PC. */
data class TakeIn(
    /** People changed or added, by name. */
    val changed: List<String> = emptyList(),
    /** People whose files were removed, by name. */
    val removed: List<String> = emptyList(),
    /** People whose files were removed together with too many others: kept, and their files put back. */
    val held: List<String> = emptyList(),
    /** Files that could not be read, with why; where the phone had them, its version went back. */
    val unreadable: List<String> = emptyList(),
    val reportsChanged: Boolean = false,
) {
    val anything: Boolean get() = changed.isNotEmpty() || removed.isNotEmpty() || held.isNotEmpty() || unreadable.isNotEmpty() || reportsChanged

    /** One line for People's settings. */
    fun describe(): String = buildList {
        if (changed.isNotEmpty()) add("took in changes to ${names(changed)}")
        if (removed.isNotEmpty()) add("removed ${names(removed)}")
        if (reportsChanged) add("took in changes to the reports")
        if (held.isNotEmpty()) add("kept ${held.size} people whose files were removed at once, more than ${PeopleStore.MAX_REMOVED_AT_ONCE}, and put their files back")
        if (unreadable.isNotEmpty()) add("could not read ${unreadable.joinToString("; ")}")
    }.joinToString("; ").replaceFirstChar { it.uppercase() }

    private fun names(list: List<String>) = if (list.size > 4) list.take(3).joinToString(", ") + ", and ${list.size - 3} more" else list.joinToString(", ")
}

/**
 * People's records, kept in their files in the notes repo (Notes 2.8: there is no database). The
 * `people/` folder holds one JSON file per person and the reports ([PeopleFiles]); this reads them
 * into [dao] when the app starts and keeps the two in step:
 *
 * - Every read and change of the records runs one at a time ([run], [read]: the screens, the
 *   assistant's tools, and its Undo all go through them). A change writes the files of the people
 *   it touched and commits them at once, so a change that is done is in the repo; one that cannot
 *   be written is taken back and fails.
 * - A sync of the notes repo runs while no change does ([aroundSync]); git merges the phone's and
 *   the PC's changes to one person record by record ([PeopleMerge.fileMerger]). Right after, this
 *   reads what the sync changed: a changed file, a removed one, an agent's new person (a file
 *   without an id), and the reports, and writes back what the phone would write otherwise (ids for
 *   new records, a new person's file named after their id).
 *
 * A test build that does not own the folder reads the files and keeps its changes in memory only.
 */
class PeopleStore(
    private val life: PeopleRepo,
    private val local: PeopleLocal,
    private val ownsFolder: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Where GitHub is asked, away from People's own work, whether the repo is private; none in tests. */
    private val background: CoroutineScope? = null,
    /** The database Notes kept People in until 2.7, read once and then removed; none in tests. */
    private val legacy: LegacyPeople? = null,
    /** Where the check-in's answers from that database go. */
    private val legacyCheckins: suspend (List<CheckinEntity>) -> Unit = {},
) : PeopleTransactions, SyncWatcher {
    val dao = MemoryNetworkDao()

    private val gate = Mutex()

    private class Inside(val store: PeopleStore) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Inside>
    }

    private val _status = MutableStateFlow(PeopleStatus(owns = ownsFolder(), lastSavedAt = local.lastSavedAt))
    val status: StateFlow<PeopleStatus> = _status.asStateFlow()

    /**
     * Each person's file as this phone last wrote or read it: its path by id (for someone taken in
     * from an agent's new file, that file until the phone has written theirs), and texts by path.
     */
    private val paths = HashMap<Long, String>()
    private val texts = HashMap<String, String>()

    /** Files this phone removed or renamed since the last look, with their last text, as a base for a merge. */
    private val gone = HashMap<String, String>()

    private var loaded = false

    @Volatile private var checkingPrivate = false

    val owns: Boolean get() = ownsFolder()

    override suspend fun <R> run(block: suspend () -> R): R = enter(write = true, block)

    override suspend fun <R> read(block: suspend () -> R): R = enter(write = false, block)

    /** Reads the files now, in the background, so the screens have them before anyone asks. */
    fun open(scope: CoroutineScope) {
        scope.launch { runCatching { read { } } }
    }

    /** Reads everything again from the files, as after a test build's folder was switched on or off. */
    suspend fun reload() {
        gate.withLock {
            withContext(Inside(this)) {
                forget()
                loadIfNeeded()
                dao.publish()
            }
        }
    }

    /** Forgets every record, as when the notes repo is disconnected. */
    suspend fun clear() {
        gate.withLock {
            withContext(Inside(this)) {
                forget()
                dao.publish()
            }
        }
    }

    private fun forget() {
        dao.clearAll()
        paths.clear()
        texts.clear()
        gone.clear()
        loaded = false
        _status.update { it.copy(loaded = false, owns = owns, lastTakeIn = null, error = null, folderPeople = 0) }
    }

    /**
     * The sync runs on its own, so People never waits for the network: a change that would write a
     * file the sync has changed meanwhile finds that out as it commits ([StaleFiles]), reads the
     * files again, and is made again. Right after the sync, the files are read again in any case.
     */
    override suspend fun <T> aroundSync(sync: suspend () -> T): T {
        try {
            return sync()
        } finally {
            withContext(NonCancellable) {
                gate.withLock {
                    withContext(Inside(this@PeopleStore)) {
                        if (loaded) lookAgain() else runCatching { loadIfNeeded() }
                    }
                }
            }
        }
    }

    private suspend fun <R> enter(write: Boolean, block: suspend () -> R): R {
        if (coroutineContext[Inside]?.store === this) return block()
        return gate.withLock {
            withContext(Inside(this)) {
                loadIfNeeded()
                if (!write) return@withContext block()
                var tries = 0
                while (true) {
                    val before = dao.save()
                    val result = try {
                        block()
                    } catch (failure: Throwable) {
                        dao.restore(before)
                        throw failure
                    }
                    try {
                        saveTouched()
                        dao.publish()
                        return@withContext result
                    } catch (stale: StaleFiles) {
                        // A sync changed some of these files since they were read: read them, and
                        // make the change again on what they say now.
                        dao.restore(before)
                        if (++tries > MAX_TRIES) throw PeopleSaveException("Not saved: your people's files kept changing while this was saved. Try again.")
                        lookAt(readFolder())
                        dao.publish()
                    } catch (failure: Exception) {
                        // Not in the files, so not in People either.
                        dao.restore(before)
                        val message = (failure as? PeopleSaveException)?.message
                            ?: "Not saved: the notes repo could not be written (${failure.message ?: failure.javaClass.simpleName})."
                        _status.update { it.copy(error = message) }
                        throw PeopleSaveException(message)
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }
        }
    }

    /** Files that changed on disk since this store last read or wrote them: a sync got there first. */
    private class StaleFiles : Exception("A sync changed people's files meanwhile")

    // ---- Reading the files ----

    private suspend fun loadIfNeeded() {
        if (loaded || !life.isCloned()) return
        // Ids go on from the highest ever given, even if that record is gone from the files.
        dao.raiseIdMarks(local.idMarks)
        val take = lookAt(readFolder())
        loaded = true
        if (legacy != null && !local.movedOffDatabase) moveOffDatabase()
        dao.publish()
        _status.update {
            it.copy(
                loaded = true,
                owns = owns,
                folderPeople = paths.size,
                lastTakeIn = if (take.anything) take.describe() else it.lastTakeIn,
            )
        }
    }

    /** After a sync: what changed in the files elsewhere comes into People. */
    private suspend fun lookAgain() {
        val take = runCatching { lookAt(readFolder()) }.getOrElse { failure ->
            _status.update { it.copy(error = "Could not look at the people folder: ${failure.message}") }
            return
        }
        dao.publish()
        _status.update {
            it.copy(folderPeople = paths.size, lastTakeIn = if (take.anything) take.describe() else it.lastTakeIn)
        }
    }

    /** People's files directly in the folder (not the drafts), and the reports, by path. */
    private suspend fun readFolder(): Map<String, String> = life.readTree { files ->
        files.file(PeopleFiles.FOLDER).listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            .associate { "${PeopleFiles.FOLDER}/${it.name}" to it.readText(Charsets.UTF_8) }
    }

    /**
     * Brings [folder] into the records: each person whose file changed (or is new, as at the first
     * look), was removed, or is an agent's new person, and the reports. What the phone would write
     * otherwise is written back in one commit; if that fails, the records still hold what the files
     * say, and the write is tried again with the next change.
     */
    private suspend fun lookAt(folder: Map<String, String>): TakeIn {
        val before = dao.save()
        val beforePaths = HashMap(paths)
        val beforeTexts = HashMap(texts)
        val (take, alsoRemove) = try {
            readInto(folder)
        } catch (failure: Exception) {
            dao.restore(before)
            paths.clear()
            paths.putAll(beforePaths)
            texts.clear()
            texts.putAll(beforeTexts)
            throw failure
        }
        try {
            saveTouched(alsoRemove, " (taken in from elsewhere)")
        } catch (failure: Exception) {
            _status.update { it.copy(error = "People took in the changes but could not write them back: ${failure.message}") }
        }
        gone.clear()
        return take
    }

    private suspend fun readInto(folder: Map<String, String>): Pair<TakeIn, Set<String>> {
        val now = clock()
        val byId = LinkedHashMap<Long, MutableList<String>>()
        val newFiles = ArrayList<String>()
        for (path in folder.keys.filter(PeopleFiles::isPersonFile).sorted()) {
            val id = PeopleFiles.idOf(path)
            if (id == null || id <= 0) newFiles += path else byId.getOrPut(id) { ArrayList() } += path
        }
        val changed = ArrayList<String>()
        val removed = ArrayList<String>()
        val held = ArrayList<String>()
        val unreadable = ArrayList<String>()
        val alsoRemove = LinkedHashSet<String>()

        fun readable(path: String, text: String): Boolean = runCatching {
            PeopleMerge.imported(PeopleMerge.parse(text), now, zone())
        }.onFailure { unreadable += "${path.substringAfterLast('/')} (${it.message})" }.isSuccess

        suspend fun put(id: Long, text: String) {
            val imported = PeopleMerge.imported(PeopleMerge.parse(text), now, zone())
            dao.importPerson(
                imported.person.copy(id = id), imported.keepContact, imported.interactions, imported.needs,
                imported.capabilities, imported.affiliations, imported.facts,
            )
        }

        // A changed, new, or moved file of someone with an id.
        for ((id, files) in byId) {
            val ours = paths[id]
            if (files.size == 1 && files[0] == ours && folder[ours] == texts[ours]) continue
            val good = files.filter { path -> folder.getValue(path) == texts[path] || readable(path, folder.getValue(path)) }
            if (good.isEmpty()) {
                // The phone's version goes back in place of a file it cannot read.
                if (ours != null && dao.person(id) != null) dao.markTouched(id)
                continue
            }
            // Two files for one person (renamed on one side, changed on the other) merge into one.
            val base = files.firstNotNullOfOrNull { gone[it] } ?: ours?.let { texts[it] }
            val text = good.drop(1).fold(folder.getValue(good.first())) { acc, path -> PeopleMerge.merge(base, acc, folder.getValue(path)) }
            put(id, text)
            if (ours != null) dao.person(id)?.let { changed += it.name }
            paths[id] = good.first()
            files.forEach { path -> texts[path] = folder.getValue(path) }
            files.filter { it != good.first() }.forEach { alsoRemove += it }
        }

        // Removed: someone whose file this phone knows is gone, and no file names them now.
        val missing = paths.filter { (id, path) -> id !in byId && path !in folder }.keys
        if (missing.size > MAX_REMOVED_AT_ONCE) {
            // So many at once is a mistake, not a change: they stay, and their files go back.
            missing.forEach { id ->
                val person = dao.person(id) ?: return@forEach
                held += person.name
                dao.markTouched(id)
            }
        } else {
            missing.forEach { id ->
                dao.person(id)?.let { person ->
                    removed += person.name
                    dao.deletePersonById(id)
                }
                texts.remove(paths.remove(id))
            }
        }

        // An agent's new person: a file without an id. Once taken in, the file stays theirs until the
        // phone has written their own; a change to it meanwhile goes to them, not to someone new.
        for (path in newFiles) {
            val text = folder.getValue(path)
            val owner = paths.entries.firstOrNull { it.value == path }?.key
            if (owner != null && text == texts[path]) continue
            if (!readable(path, text)) continue
            val current = owner?.let { id -> dao.person(id)?.let { PeopleFiles.personFile(it, dao.recordsOf(id)) } }
            if (owner != null && current != null) {
                put(owner, PeopleMerge.merge(texts[path], current, text))
                dao.person(owner)?.let { changed += it.name }
            } else {
                val imported = PeopleMerge.imported(PeopleMerge.parse(text), now, zone(), asNew = true)
                val id = dao.importPerson(
                    imported.person, imported.keepContact, imported.interactions, imported.needs,
                    imported.capabilities, imported.affiliations, imported.facts,
                )
                paths[id] = path
                changed += imported.person.name
            }
            texts[path] = text
        }

        // The reports, which the phone adds to and an agent may clear.
        var reportsChanged = false
        val reportsText = folder[PeopleFiles.REPORTS]
        if (reportsText != null && reportsText != texts[PeopleFiles.REPORTS]) {
            val reports = runCatching { PeopleMerge.parseReports(reportsText).map(PeopleJson::readFeedback) }
                .onFailure { unreadable += "reports.json (${it.message})" }
                .getOrNull()
            if (reports == null) {
                if (texts.containsKey(PeopleFiles.REPORTS)) dao.markReportsTouched()
            } else {
                if (PeopleFiles.reportsFile(reports) != PeopleFiles.reportsFile(dao.allFeedback())) {
                    dao.replaceFeedback(reports)
                    reportsChanged = texts.containsKey(PeopleFiles.REPORTS)
                }
                texts[PeopleFiles.REPORTS] = reportsText
            }
        }

        // What the folder holds now: the next look compares with it, and a write must still find it.
        texts.keys.removeAll { it !in folder }
        folder.forEach { (path, text) -> if (PeopleFiles.isPersonFile(path) || path == PeopleFiles.REPORTS) texts[path] = text }
        return TakeIn(changed, removed, held, unreadable, reportsChanged) to alsoRemove
    }

    // ---- Writing the files ----

    /**
     * Writes and commits the files of the people the changes since the last save touched, and the
     * reports if they did, and removes [alsoRemove]. Nothing is forgotten until the commit is made.
     */
    private suspend fun saveTouched(alsoRemove: Set<String> = emptySet(), suffix: String = "") {
        val touched = dao.touched()
        if (touched.isEmpty && alsoRemove.isEmpty()) return
        // A test build that does not own the folder keeps its changes in memory.
        if (!owns) {
            dao.clearTouched()
            return
        }
        if (!life.isCloned()) throw PeopleSaveException("Not saved: connect your notes repo first.")
        val files = LinkedHashMap<String, String?>()
        val names = HashMap<String, String>()
        val moved = HashMap<Long, String?>()
        for (id in touched.people) {
            val person = dao.person(id)
            val old = paths[id]
            if (person == null) {
                if (old != null) files[old] = null
                moved[id] = null
                continue
            }
            val path = PeopleFiles.pathOf(person)
            files[path] = PeopleFiles.personFile(person, dao.recordsOf(id))
            names[path] = person.name
            if (old != null && old != path && old !in files) files[old] = null
            moved[id] = path
        }
        if (touched.reports) files[PeopleFiles.REPORTS] = PeopleFiles.reportsFile(dao.allFeedback())
        alsoRemove.filter { it !in files }.forEach { files[it] = null }
        commit(files, names, suffix)
        dao.clearTouched()
        moved.forEach { (id, path) -> if (path == null) paths.remove(id) else paths[id] = path }
        _status.update { it.copy(folderPeople = paths.size) }
    }

    /**
     * Commits [files] (null removes one), skipping those already so, and remembers what the folder
     * holds now. Each file must still be as this store last read or wrote it, or nothing is written
     * ([StaleFiles]): a sync may have changed it since.
     */
    private suspend fun commit(files: Map<String, String?>, names: Map<String, String>, suffix: String) {
        refusePublicRepo()
        var stale = false
        val written = life.commitEdit { read ->
            if (files.keys.any { path -> read(path) != texts[path] }) {
                stale = true
                return@commitEdit null
            }
            val changes = files.filter { (path, text) -> read(path) != text }
            if (changes.isEmpty()) null else FileEdit(commitMessage(changes, names) + suffix, changes)
        }
        if (stale) throw StaleFiles()
        files.forEach { (path, text) ->
            if (text == null) {
                texts.remove(path)?.let { gone[path] = it }
            } else {
                texts[path] = text
            }
        }
        local.idMarks = dao.idMarks()
        if (written.isNotEmpty()) {
            val now = clock()
            local.lastSavedAt = now
            _status.update { it.copy(lastSavedAt = now, error = null) }
            checkPrivateSoon()
        }
    }

    /**
     * People's files go only into a repo that GitHub has not said is public (Network App's rule for
     * its backups, kept for its files). GitHub is asked at most once an hour, in the background, so a
     * change never waits on the network and works offline; once it says the repo is public, nothing
     * more is written.
     */
    private fun refusePublicRepo() {
        if (local.privateAnswer?.isPrivate == false) throw PeopleSaveException(PUBLIC)
    }

    private fun checkPrivateSoon() {
        val scope = background ?: return
        val answer = local.privateAnswer
        if (checkingPrivate || (answer != null && clock() - answer.at < PRIVATE_CHECK_EVERY_MS)) return
        checkingPrivate = true
        scope.launch {
            try {
                val private = runCatching { life.isPrivateOnGitHub() }.getOrNull() ?: return@launch
                local.privateAnswer = PrivateAnswer(private, clock())
                if (!private) _status.update { it.copy(error = PUBLIC) }
            } finally {
                checkingPrivate = false
            }
        }
    }

    // ---- The database of Notes 2.5 to 2.7 ----

    /**
     * Once, at the first look of 2.8: whatever the phone's old database held that its files did not
     * (a change 2.7 had not saved yet) goes into the files, and the check-in's answers to their own
     * file; then the database goes. Where the files changed since 2.7 last wrote them too, both are
     * merged, as a sync would.
     */
    private suspend fun moveOffDatabase() {
        val source = legacy ?: return
        if (!source.exists()) {
            local.movedOffDatabase = true
            return
        }
        val old = runCatching { source.read() }.getOrElse { failure ->
            _status.update { it.copy(error = "The phone's old People database could not be read (${failure.message}); People uses your files as they are.") }
            local.movedOffDatabase = true
            return
        }
        dao.raiseIdMarks(old.idMarks)
        val now = clock()
        val ours = dao.save()
        try {
            val ids = (old.snapshot.people.map { it.id } + dao.allPeople().map { it.id }).toSortedSet()
            for (id in ids) {
                val dbText = old.snapshot.person(id)?.let { PeopleFiles.personFile(it, old.snapshot) }
                val fileText = dao.person(id)?.let { PeopleFiles.personFile(it, dao.recordsOf(id)) }
                when (val decision = LegacyMerge.decide(dbText, fileText, old.base(id))) {
                    LegacyMerge.Decision.KeepFile -> Unit
                    LegacyMerge.Decision.Remove -> dao.deletePersonById(id)
                    is LegacyMerge.Decision.Take -> {
                        val imported = PeopleMerge.imported(PeopleMerge.parse(decision.text), now, zone())
                        dao.importPerson(
                            imported.person.copy(id = id), imported.keepContact, imported.interactions, imported.needs,
                            imported.capabilities, imported.affiliations, imported.facts,
                        )
                    }
                }
            }
            val decision = LegacyMerge.decideReports(PeopleFiles.reportsFile(old.feedback), PeopleFiles.reportsFile(dao.allFeedback()), old.baseReports)
            if (decision is LegacyMerge.Decision.Take) {
                dao.replaceFeedback(PeopleMerge.parseReports(decision.text).map(PeopleJson::readFeedback))
            }
            saveTouched(suffix = " (from the phone's old database)")
        } catch (failure: Exception) {
            dao.restore(ours)
            _status.update { it.copy(error = "People could not move off the phone's old database (${failure.message}); it tries again at the next start.") }
            return
        }
        runCatching { legacyCheckins(old.checkins) }
        source.delete()
        local.movedOffDatabase = true
    }

    companion object {
        const val MAX_REMOVED_AT_ONCE = 5
        private const val PRIVATE_CHECK_EVERY_MS = 60 * 60 * 1000L

        /** How often a change is made again after a sync changed its files under it. */
        private const val MAX_TRIES = 3
        const val PUBLIC = "Not saved: your notes repo is public on GitHub, and People's files go only into a private repo."

        /**
         * "People: Dana Whitfield, Priya Raman, and 3 more", naming whose files changed. A renamed
         * person's old file, and an agent's new-person file now under the person's own name, are not
         * removals, so they go unnamed.
         */
        internal fun commitMessage(changes: Map<String, String?>, names: Map<String, String>): String {
            val writtenIds = changes.filterValues { it != null }.keys.mapNotNull(PeopleFiles::idOf).toSet()
            val who = changes.keys.sorted().mapNotNull { path ->
                when {
                    path == PeopleFiles.REPORTS -> "reports"
                    changes[path] != null -> names[path] ?: path.substringAfterLast('/').removeSuffix(".json")
                    PeopleFiles.idOf(path).let { it == null || it in writtenIds } -> null
                    else -> "removed ${path.substringAfterLast('/').removeSuffix(".json")}"
                }
            }
            if (who.isEmpty()) return "People: renamed files"
            val shown = who.take(3).joinToString(", ")
            return "People: " + if (who.size > 3) "$shown, and ${who.size - 3} more" else shown
        }
    }
}

/** People's records as Notes 2.5 to 2.7 kept them in a database on the phone, read once (see [PeopleStore]). */
interface LegacyPeople {
    fun exists(): Boolean

    fun read(): Contents

    /** Removes the database and what 2.7 kept beside it. */
    fun delete()

    class Contents(
        val snapshot: NetworkSnapshot,
        val feedback: List<AiFeedbackEntity>,
        val checkins: List<CheckinEntity>,
        /** The highest id each table gave out. */
        val idMarks: Map<String, Long>,
        /** Each person's file as 2.7 last wrote or read it, by id. */
        val base: (Long) -> String?,
        val baseReports: String?,
    )
}

/** What the move off the old database does with one person's file (or the reports): decided from three texts. */
object LegacyMerge {
    sealed interface Decision {
        data object KeepFile : Decision
        data object Remove : Decision
        data class Take(val text: String) : Decision
    }

    /**
     * [db] is the person as the database had them, [file] as their file has them, and [base] as 2.7
     * last wrote or read the file (each null when there is none). The side that changed since [base]
     * wins; where both did, they merge.
     */
    fun decide(db: String?, file: String?, base: String?): Decision = when {
        PeopleMerge.sameFile(db, file) -> Decision.KeepFile
        // Not in the database: removed on the phone after 2.7 last wrote the file, or new from elsewhere.
        db == null -> if (base != null && PeopleMerge.sameFile(file, base)) Decision.Remove else Decision.KeepFile
        // No file: added on the phone and not saved yet, or removed elsewhere after 2.7 wrote it.
        file == null -> if (base == null) Decision.Take(db) else Decision.KeepFile
        base == null -> Decision.KeepFile
        PeopleMerge.sameFile(file, base) -> Decision.Take(db)
        PeopleMerge.sameFile(db, base) -> Decision.KeepFile
        else -> Decision.Take(PeopleMerge.merge(base, db, file))
    }

    fun decideReports(db: String, file: String, base: String?): Decision = when {
        db == file -> Decision.KeepFile
        base == null || file == base -> Decision.Take(db)
        db == base -> Decision.KeepFile
        else -> Decision.Take(PeopleMerge.mergeReports(base, db, file))
    }
}
