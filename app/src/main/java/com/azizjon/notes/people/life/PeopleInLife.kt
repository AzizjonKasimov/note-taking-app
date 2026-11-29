package com.azizjon.notes.people.life

import android.content.Context
import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.life.GitHubAccess
import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.people.PeopleStorage
import com.azizjon.notes.people.data.NetworkRepository
import com.azizjon.notes.people.data.PeopleDataException
import com.azizjon.notes.people.data.PeopleJson
import com.azizjon.notes.people.data.PeoplePayload
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

open class PeopleSaveException(message: String) : Exception(message)

/** A save held back because it would remove more people's files than an ordinary change does. */
class PeopleRemovalException(val removing: Int) :
    PeopleSaveException("Saving would remove $removing people's files from your notes repo at once, so nothing was saved.")

/** A draft a session on the PC left in `people/drafts/`, waiting for the user to send it. */
data class InboxDraft(val id: String, val text: String, val queuedAt: Long)

data class SaveStatus(
    val lastSavedAt: Long = 0,
    val lastAttemptAt: Long = 0,
    val lastError: String = "",
    val saveNeeded: Boolean = false,
)

/** When People last saved to the notes repo, and whether a change is waiting to be saved. */
class PeopleSaveState(context: Context) {
    private val prefs = context.getSharedPreferences(PeopleStorage.SAVE_PREFS, Context.MODE_PRIVATE)

    val status: SaveStatus
        get() = SaveStatus(
            lastSavedAt = prefs.getLong(KEY_LAST_SAVED_AT, 0L),
            lastAttemptAt = prefs.getLong(KEY_LAST_ATTEMPT_AT, 0L),
            lastError = prefs.getString(KEY_LAST_ERROR, "").orEmpty(),
            saveNeeded = prefs.getBoolean(KEY_SAVE_NEEDED, false),
        )

    /** A test build writes the people folder only once switched on, so it never overwrites the real one. */
    var testBuildOwnsFolder: Boolean
        get() = prefs.getBoolean(KEY_TEST_BUILD_OWNS, false)
        set(value) = prefs.edit().putBoolean(KEY_TEST_BUILD_OWNS, value).apply()

    /** How many people came over from Network App on the phone; null until they did. */
    val movedFromNetworkApp: Int?
        get() = if (prefs.contains(KEY_MOVED)) prefs.getInt(KEY_MOVED, 0) else null

    fun markMovedFromNetworkApp(people: Int) {
        prefs.edit().putInt(KEY_MOVED, people).putBoolean(KEY_SAVE_NEEDED, true).commit()
    }

    /** Written before a change, so a process killed halfway still leaves the save due. */
    fun markSaveNeeded() {
        prefs.edit().putBoolean(KEY_SAVE_NEEDED, true).apply()
    }

    fun markAttemptStarted() {
        prefs.edit().putLong(KEY_LAST_ATTEMPT_AT, System.currentTimeMillis()).apply()
    }

    fun markSaved() {
        val now = System.currentTimeMillis()
        prefs.edit()
            .putLong(KEY_LAST_SAVED_AT, now)
            .putLong(KEY_LAST_ATTEMPT_AT, now)
            .putString(KEY_LAST_ERROR, "")
            .putBoolean(KEY_SAVE_NEEDED, false)
            .apply()
    }

    fun markFailed(message: String) {
        prefs.edit()
            .putLong(KEY_LAST_ATTEMPT_AT, System.currentTimeMillis())
            .putString(KEY_LAST_ERROR, message.trim().take(300))
            .putBoolean(KEY_SAVE_NEEDED, true)
            .apply()
    }

    private companion object {
        const val KEY_LAST_SAVED_AT = "last_saved_at"
        const val KEY_LAST_ATTEMPT_AT = "last_attempt_at"
        const val KEY_LAST_ERROR = "last_error"
        const val KEY_SAVE_NEEDED = "save_needed"
        const val KEY_TEST_BUILD_OWNS = "test_build_owns_folder"
        const val KEY_MOVED = "moved_from_network_app"
    }
}

/** What People needs of the notes repo; the app's is the life repo's clone, tests pass a folder. */
interface PeopleRepo {
    fun isCloned(): Boolean

    /** Runs [block] alone on the clone's files. It must only read. */
    suspend fun <T> readTree(block: (NoteFiles) -> T): T

    /** Changes files and commits just them; the edit reads the files as they are at that moment. */
    suspend fun commitEdit(edit: (read: (String) -> String?) -> FileEdit?): Set<String>

    /** Whether GitHub says the repo is private; null for a repo that is not on GitHub. */
    suspend fun isPrivateOnGitHub(): Boolean?
}

/** What a look at the people folder took in of the changes made elsewhere, such as by an agent on the PC. */
data class TakeIn(
    /** People changed or added, by name. */
    val changed: List<String> = emptyList(),
    /** People whose files were removed, by name. */
    val removed: List<String> = emptyList(),
    /** People whose files were removed together with too many others: kept, and their files put back. */
    val held: List<String> = emptyList(),
    /** Files that could not be read, with why: the phone's version goes back in their place. */
    val unreadable: List<String> = emptyList(),
    val reportsChanged: Boolean = false,
    /** The first look since the files became the master copy: a save then writes what they lack (contact values). */
    val firstLook: Boolean = false,
) {
    val anything: Boolean get() = changed.isNotEmpty() || removed.isNotEmpty() || held.isNotEmpty() || unreadable.isNotEmpty() || reportsChanged

    /** A save then puts back the files of the people held back and of the unreadable files, or completes the files. */
    val saveDue: Boolean get() = held.isNotEmpty() || unreadable.isNotEmpty() || firstLook

    /** One line for People's settings. */
    fun describe(): String = buildList {
        if (changed.isNotEmpty()) add("took in changes to ${names(changed)}")
        if (removed.isNotEmpty()) add("removed ${names(removed)}")
        if (reportsChanged) add("took in changes to the reports")
        if (held.isNotEmpty()) add("kept ${held.size} people whose files were removed at once, more than $MAX_AT_ONCE, and put their files back")
        if (unreadable.isNotEmpty()) add("could not read ${unreadable.joinToString("; ")}, so the phone's version went back")
    }.joinToString("; ").replaceFirstChar { it.uppercase() }

    private fun names(list: List<String>) = if (list.size > 4) list.take(3).joinToString(", ") + ", and ${list.size - 3} more" else list.joinToString(", ")

    private companion object {
        const val MAX_AT_ONCE = PeopleInLife.MAX_REMOVED_AT_ONCE
    }
}

/**
 * People in the notes repo, whose files are its master copy from Notes 2.7 (the user's decision of
 * 2026-11-29: agents on the PC change people too, and git can undo any mistake). The phone keeps
 * its database as the working copy, for search, Undo, and the check-in, and:
 *
 * - [takeInChanges], after each sync, takes into it what changed in the files elsewhere: a changed
 *   file, a removed one, or a new one without an id (an agent's new person). Where the phone changed
 *   the same person meanwhile, the two are merged ([PeopleMerge]); [PeopleBase] holds what the phone
 *   last wrote or took in, to tell the two apart.
 * - [save] writes the people the phone changed, after taking in what changed elsewhere, and never
 *   over a file that changed since it last looked.
 */
class PeopleInLife(
    private val life: PeopleRepo,
    private val repository: NetworkRepository,
    private val base: PeopleBase,
    private val ownsFolder: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** The released app owns the people folder; a test build only when switched on in People's settings. */
    val owns: Boolean get() = ownsFolder()

    /** One look or save at a time. */
    private val mutex = Mutex()

    /** What a save did: [complete] is false when files changed elsewhere meanwhile were left for the next look. */
    data class Saved(val people: Int, val complete: Boolean)

    /**
     * Takes in what changed elsewhere, then writes every person whose file the phone changed, and
     * removes the files of people deleted here. A save that would remove more than
     * [MAX_REMOVED_AT_ONCE] people's files is refused unless [allowRemovals], which the user gives
     * in People's settings.
     */
    suspend fun save(allowRemovals: Boolean = false): Saved = mutex.withLock {
        if (!owns) throw PeopleSaveException("This test build does not save people to your notes repo.")
        if (!life.isCloned()) throw PeopleSaveException("Connect your notes repo first.")
        takeIn()
        saveLocked(allowRemovals)
    }

    /** After a sync: takes in the changes made to the people folder elsewhere. */
    suspend fun takeInChanges(): TakeIn = mutex.withLock {
        if (!owns || !life.isCloned()) TakeIn() else takeIn()
    }

    private suspend fun saveLocked(allowRemovals: Boolean): Saved {
        val payload = PeoplePayload(repository.snapshot(), repository.allFeedback())
        // An empty People would remove everyone's file.
        if (payload.snapshot.people.isEmpty()) throw PeopleSaveException("There is nobody to save yet.")
        val ids = payload.snapshot.people.map { it.id }.toSet()
        val wanted = PeopleFiles.files(payload)
        val present = personFiles()
        // Only files with an id are the phone's to remove; one without is an agent's new person.
        val stale = present.filter { (PeopleFiles.idOf(it) ?: 0L) > 0L }.toSet() - wanted.keys
        // An ordinary change removes one person (a delete or a merge); many at once means something is wrong.
        val gone = gone(stale, ids)
        if (gone > MAX_REMOVED_AT_ONCE && !allowRemovals) throw PeopleRemovalException(gone)
        // New people's files already taken in, which a look could not yet replace.
        val consumed = present.filter { (PeopleFiles.idOf(it) ?: 0L) <= 0L }
        requirePrivateRepo()
        val names = payload.snapshot.people.associate { PeopleFiles.pathOf(it) to it.name }
        val known = HashMap<String, String?>()
        val skipped = HashSet<String>()
        life.commitEdit { read ->
            val changes = LinkedHashMap<String, String?>()
            for ((path, text) in wanted + stale.associateWith { null }) {
                val now = read(path)
                if (now == text) continue
                // Write only over what the phone last saw there: a file changed since is taken in first.
                // An unreadable one is the exception: the phone's version goes back in its place.
                val expected = if (path == PeopleFiles.REPORTS) base.reports() else PeopleFiles.idOf(path)?.let(base::person)
                if (now != null && expected != null && !sameText(path, now, expected) && readable(path, now)) {
                    skipped += path
                    continue
                }
                changes[path] = text
            }
            for (path in consumed) {
                val now = read(path) ?: continue
                val taken = base.taken(path) ?: continue
                if (PeopleMerge.sameFile(taken.text, now)) {
                    changes[path] = null
                    known[path] = now
                }
            }
            if (changes.isEmpty()) null else FileEdit(commitMessage(changes, names), changes)
        }
        // What the folder holds now is what the phone has, but where a file was left for the next look.
        payload.snapshot.people.forEach { person ->
            val path = PeopleFiles.pathOf(person)
            if (path !in skipped) base.setPerson(person.id, wanted.getValue(path))
        }
        if (PeopleFiles.REPORTS !in skipped) base.setReports(wanted.getValue(PeopleFiles.REPORTS))
        (base.personIds() - ids).forEach(base::removePerson)
        known.keys.forEach(base::forgetTaken)
        return Saved(payload.snapshot.people.size, complete = skipped.isEmpty())
    }

    /**
     * One person to put in the database: [text] is their file, merged with the phone's changes where
     * both changed; [fileText] is what their file holds now, which stays the base until the phone has
     * written the person back. [newFile] is an agent's new person's file (without an id), taken in as
     * a new person, or, once taken, as a later change to the person it became.
     */
    private data class Upsert(
        val name: String,
        val text: String,
        val fileText: String,
        val paths: List<String>,
        val newFile: Boolean = false,
        /** Every id in [text] is dropped: a new person. */
        val asNew: Boolean = false,
    )

    private suspend fun takeIn(): TakeIn {
        val texts = folderTexts()
        val snapshot = repository.snapshot()
        val known = snapshot.people.associateBy { it.id }
        if (base.isEmpty && known.isNotEmpty()) {
            // The first look since the files became the master copy (2.7), or since People was loaded:
            // the files count as what the phone last wrote, and the next save adds what they lack. A
            // file whose person the phone no longer has was left by a delete not yet saved, so the
            // next save removes it, rather than this look bringing the person back.
            texts.forEach { (path, text) ->
                val id = PeopleFiles.idOf(path)
                if (PeopleFiles.isPersonFile(path) && id != null && id > 0) base.setPerson(id, text)
            }
            texts[PeopleFiles.REPORTS]?.let(base::setReports)
            return TakeIn(firstLook = true)
        }
        val ours = snapshot.people.associate { it.id to PeopleFiles.personFile(it, snapshot) }
        val pathsById = LinkedHashMap<Long, MutableList<String>>()
        val newFiles = ArrayList<String>()
        for (path in texts.keys.filter(PeopleFiles::isPersonFile).sorted()) {
            val id = PeopleFiles.idOf(path)
            if (id == null || id <= 0) newFiles += path else pathsById.getOrPut(id) { ArrayList() } += path
        }
        val unreadable = ArrayList<String>()
        fun readable(path: String): String? {
            val text = texts[path] ?: return null
            return runCatching { PeopleMerge.imported(PeopleMerge.parse(text), clock(), zone()); text }
                .getOrElse { e ->
                    unreadable += "${path.substringAfterLast('/')} (${e.message})"
                    null
                }
        }

        // A new person's file taken in and since removed needs no remembering.
        base.takenPaths().filter { it !in texts }.forEach(base::forgetTaken)

        val upserts = ArrayList<Upsert>()
        // Each person's file as merged so far in this look, by id.
        val merged = HashMap<Long, String>()
        val removals = ArrayList<Long>()
        for (id in LinkedHashSet(pathsById.keys + base.personIds())) {
            val paths = pathsById[id].orEmpty()
            val b = base.person(id)
            val o = ours[id]
            if (paths.isEmpty()) {
                // Removed elsewhere: gone here too, unless the phone changed them meanwhile.
                when {
                    o == null -> base.removePerson(id)
                    b != null && PeopleMerge.sameFile(o, b) -> removals += id
                }
                continue
            }
            val changed = paths.mapNotNull { path -> readable(path)?.takeUnless { b != null && PeopleMerge.sameFile(it, b) } }
            if (changed.isEmpty()) continue
            // Two changed files for one person (renamed on one side, changed on the other) merge into one.
            val f = changed.drop(1).fold(changed.first()) { acc, next -> PeopleMerge.merge(b, acc, next) }
            val text = when {
                o == null -> f
                b != null && PeopleMerge.sameFile(o, b) -> f
                else -> PeopleMerge.merge(b, o, f)
            }
            upserts += Upsert(nameIn(text) ?: known[id]?.name.orEmpty(), text, changed.first(), paths)
            merged[id] = text
        }
        for (path in newFiles) {
            val text = readable(path) ?: continue
            val taken = base.taken(path)
            // Taken in already, and waiting for the file named after the new person's id to replace it.
            if (taken != null && PeopleMerge.sameFile(taken.text, text)) continue
            // Changed again before that file replaced it: a change to the person it became, so merged
            // with what the phone has of them since, as any other person's file.
            val into = taken?.let { merged[it.id] ?: ours[it.id] }
            upserts += if (taken != null && into != null) {
                val combined = PeopleMerge.merge(taken.text, into, text)
                merged[taken.id] = combined
                Upsert(nameIn(combined).orEmpty(), combined, text, listOf(path), newFile = true)
            } else {
                Upsert(nameIn(text).orEmpty(), text, text, listOf(path), newFile = true, asNew = true)
            }
        }

        // Apply to the database: what changed elsewhere, then who was removed.
        val written = LinkedHashMap<Long, MutableList<Upsert>>()
        for (change in upserts) {
            val imported = runCatching { PeopleMerge.imported(PeopleMerge.parse(change.text), clock(), zone(), change.asNew) }.getOrElse {
                unreadable += "${change.paths.first().substringAfterLast('/')} (${it.message})"
                null
            } ?: continue
            val id = repository.importPerson(
                imported.person, imported.keepContact, imported.interactions, imported.needs,
                imported.capabilities, imported.affiliations, imported.facts,
            )
            if (change.newFile) base.markTaken(change.paths.single(), id, texts.getValue(change.paths.single()))
            written.getOrPut(id) { ArrayList() } += change
        }
        val held = if (removals.size > MAX_REMOVED_AT_ONCE) removals.toList() else emptyList()
        val removed = if (held.isEmpty()) removals.toList() else emptyList()
        removed.forEach { id ->
            repository.removePerson(id)
            base.removePerson(id)
        }

        // The reports, which the phone adds to and an agent may clear.
        var reportsChanged = false
        val reportsText = texts[PeopleFiles.REPORTS]
        val reportsBase = base.reports()
        if (reportsText != null && reportsText != reportsBase) {
            runCatching {
                val oursReports = PeopleFiles.reportsFile(repository.allFeedback())
                val merged = if (reportsBase == null || oursReports == reportsBase) reportsText else PeopleMerge.mergeReports(reportsBase, oursReports, reportsText)
                val reports = PeopleMerge.parseReports(merged).map(PeopleJson::readFeedback)
                if (PeopleFiles.reportsFile(reports) != oursReports) {
                    repository.replaceFeedback(reports)
                    reportsChanged = true
                } else {
                    base.setReports(reportsText)
                }
            }.onFailure { unreadable += "reports.json (${it.message})" }
        }

        // Back to the files: each person taken in as the phone now has them (ids for new records, the
        // name the file goes by), never over a file that changed since it was read.
        if (written.isNotEmpty() || reportsChanged) {
            val after = repository.snapshot()
            val feedback = repository.allFeedback()
            val files = LinkedHashMap<String, String?>()
            for ((id, changes) in written) {
                val person = after.person(id) ?: continue
                val path = PeopleFiles.pathOf(person)
                files[path] = PeopleFiles.personFile(person, after)
                changes.flatMap { it.paths }.filter { it != path }.forEach { files[it] = null }
            }
            if (reportsChanged) files[PeopleFiles.REPORTS] = PeopleFiles.reportsFile(feedback)
            val done = runCatching {
                requirePrivateRepo()
                val names = after.people.associate { PeopleFiles.pathOf(it) to it.name }
                val committed = HashSet<String>()
                life.commitEdit { read ->
                    val changes = files.filter { (path, text) ->
                        val now = read(path)
                        now != text && (now == null || now == texts[path] || path !in texts)
                    }
                    committed += files.keys.filter { read(it) == files[it] || it in changes }
                    if (changes.isEmpty()) null else FileEdit("${commitMessage(changes, names)} (taken in from elsewhere)", changes)
                }
                committed
            }.getOrDefault(emptySet())
            for ((id, changes) in written) {
                val person = after.person(id) ?: continue
                val path = PeopleFiles.pathOf(person)
                val ownFile = changes.lastOrNull { !it.newFile }
                when {
                    path in done -> base.setPerson(id, files.getValue(path)!!)
                    // Not written yet: their file still holds what was taken in, so the base does too,
                    // and the next save writes the phone's version over it.
                    ownFile != null -> base.setPerson(id, ownFile.fileText)
                    // A new person not written yet has no file of their own: the next save writes it,
                    // and removes the agent's file, which is marked as taken in meanwhile.
                    else -> Unit
                }
                // An agent's new person's file, once removed, needs no remembering.
                changes.filter { it.newFile }.map { it.paths.single() }.filter { it in done }.forEach(base::forgetTaken)
            }
            if (reportsChanged) base.setReports(if (PeopleFiles.REPORTS in done) files.getValue(PeopleFiles.REPORTS)!! else reportsText!!)
        }
        return TakeIn(
            changed = written.values.map { it.last().name },
            removed = removed.mapNotNull { known[it]?.name },
            held = held.mapNotNull { known[it]?.name },
            unreadable = unreadable,
            reportsChanged = reportsChanged,
        )
    }

    /** How many people's files the folder holds. */
    suspend fun folderPeople(): Int = personFiles().size

    /** The folder's people and reports, checked, for a People that is still empty. */
    suspend fun load(): PeoplePayload {
        val texts = folderTexts()
        if (texts.keys.none(PeopleFiles::isPersonFile)) throw PeopleSaveException("Your notes repo has no people yet.")
        // What the next look compares with is the folder as it is now, once these are in.
        base.clear()
        // An agent's new person (a file without an id) comes in with the next look.
        return PeopleFiles.read(texts.filterKeys { it == PeopleFiles.REPORTS || (PeopleFiles.idOf(it) ?: 0L) > 0L })
    }

    /** The drafts waiting in `people/drafts/`, oldest first; none for a test build that does not own the folder. */
    suspend fun drafts(): List<InboxDraft> {
        if (!owns || !life.isCloned()) return emptyList()
        return life.readTree { files ->
            files.file(PeopleFiles.DRAFTS).listFiles { f -> f.isFile && f.name.endsWith(DRAFT_SUFFIX) }.orEmpty()
                .map { f ->
                    val id = f.name.removeSuffix(DRAFT_SUFFIX)
                    InboxDraft(id, f.readText(Charsets.UTF_8).trim().take(MAX_DRAFT_CHARACTERS), queuedAt(id) ?: f.lastModified())
                }
                .filter { it.text.isNotEmpty() }
                .sortedBy { it.queuedAt }
        }
    }

    /** Removes a draft the user sent, moved into the message box, or discarded. */
    suspend fun takeDraft(id: String) {
        if (!owns || !DRAFT_ID.matches(id)) return
        val path = "${PeopleFiles.DRAFTS}/$id$DRAFT_SUFFIX"
        life.commitEdit { read -> if (read(path) == null) null else FileEdit("People: took a draft from the PC", mapOf(path to null)) }
    }

    /** When GitHub last said, in this run of the app, that the notes repo is private. */
    @Volatile private var privateCheckedAt = 0L

    /**
     * People's files go only into a private repo (Network App's rule for its backups, kept when
     * they became files in the notes repo). GitHub is asked at most once an hour, so saving does not
     * wait on the network after each change; a repo that is not on GitHub (the emulator's test
     * server, which only test builds reach) is not asked.
     */
    private suspend fun requirePrivateRepo() {
        val now = System.currentTimeMillis()
        if (now - privateCheckedAt < PRIVATE_CHECK_EVERY_MS) return
        val private = try {
            life.isPrivateOnGitHub()
        } catch (e: GitHubAccess.TokenRejected) {
            throw PeopleSaveException("Not saved: GitHub did not accept your token. Enter it again in Settings.")
        } catch (e: IOException) {
            throw PeopleSaveException("Not saved yet: GitHub could not be asked whether your notes repo is private. People saves once the phone is online.")
        }
        if (private == false) {
            throw PeopleSaveException("Not saved: your notes repo is public on GitHub, and People's files go only into a private repo.")
        }
        privateCheckedAt = now
    }

    /** People's files directly in the folder (not the drafts), and the reports, by path. */
    private suspend fun folderTexts(): Map<String, String> = life.readTree { files ->
        files.file(PeopleFiles.FOLDER).listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            .associate { "${PeopleFiles.FOLDER}/${it.name}" to it.readText(Charsets.UTF_8) }
    }

    private suspend fun personFiles(): Set<String> = folderTexts().keys.filter(PeopleFiles::isPersonFile).toSet()

    private fun sameText(path: String, a: String, b: String): Boolean =
        a == b || (PeopleFiles.isPersonFile(path) && PeopleMerge.sameFile(a, b))

    /** Whether [text] reads as the file at [path] should: a person's file, or the reports. */
    private fun readable(path: String, text: String): Boolean = runCatching {
        if (path == PeopleFiles.REPORTS) PeopleMerge.parseReports(text) else PeopleMerge.imported(PeopleMerge.parse(text), clock(), zone())
    }.isSuccess

    private fun nameIn(text: String): String? = runCatching { PeopleMerge.parse(text).person.optString("name").trim().ifEmpty { null } }.getOrNull()

    companion object {
        const val MAX_REMOVED_AT_ONCE = 5
        private const val PRIVATE_CHECK_EVERY_MS = 60 * 60 * 1000L

        /** The assistant's limit for one message. */
        const val MAX_DRAFT_CHARACTERS = 4_000

        /** `scripts/queue-draft.ps1` names a draft by when it was queued and a random part: 20261128T201530Z-1a2b3c4d.txt. */
        const val DRAFT_SUFFIX = ".txt"
        private val DRAFT_ID = Regex("^[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}$")
        private val DRAFT_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

        /**
         * How many of the [stale] files belong to people no longer among [ids]. A renamed person's
         * old file is stale too, but they are not gone, so a new naming rule never blocks a save.
         */
        internal fun gone(stale: Set<String>, ids: Set<Long>): Int = stale.count { PeopleFiles.idOf(it) !in ids }

        internal fun queuedAt(id: String): Long? = runCatching {
            LocalDateTime.parse(id.substringBefore('-'), DRAFT_TIME).toInstant(ZoneOffset.UTC).toEpochMilli()
        }.getOrNull()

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
