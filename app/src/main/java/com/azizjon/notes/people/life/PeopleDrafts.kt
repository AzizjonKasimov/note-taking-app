package com.azizjon.notes.people.life

import com.azizjon.notes.life.FileEdit
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** A draft a session on the PC left in `people/drafts/`, waiting for the user to send it. */
data class InboxDraft(val id: String, val text: String, val queuedAt: Long)

/**
 * Drafts that sessions on the PC leave for the assistant in the notes repo (`people/drafts/`, put
 * there by `scripts/queue-draft.ps1`): read after each sync, and removed once the user sends, edits,
 * or discards one. A test build that does not own the people folder leaves them alone.
 */
class PeopleDrafts(private val life: PeopleRepo, private val ownsFolder: () -> Boolean) {
    /** The drafts waiting in `people/drafts/`, oldest first. */
    suspend fun drafts(): List<InboxDraft> {
        if (!ownsFolder() || !life.isCloned()) return emptyList()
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
        if (!ownsFolder() || !DRAFT_ID.matches(id)) return
        val path = "${PeopleFiles.DRAFTS}/$id$DRAFT_SUFFIX"
        life.commitEdit { read -> if (read(path) == null) null else FileEdit("People: took a draft from the PC", mapOf(path to null)) }
    }

    companion object {
        /** The assistant's limit for one message. */
        const val MAX_DRAFT_CHARACTERS = 4_000

        /** `scripts/queue-draft.ps1` names a draft by when it was queued and a random part: 20261128T201530Z-1a2b3c4d.txt. */
        const val DRAFT_SUFFIX = ".txt"
        private val DRAFT_ID = Regex("^[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}$")
        private val DRAFT_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

        internal fun queuedAt(id: String): Long? = runCatching {
            LocalDateTime.parse(id.substringBefore('-'), DRAFT_TIME).toInstant(ZoneOffset.UTC).toEpochMilli()
        }.getOrNull()
    }
}
