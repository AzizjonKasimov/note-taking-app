package com.azizjon.notes.people.checkin

import com.azizjon.notes.people.checkin.CheckinEntity.Companion.SOURCE_RECORDS
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_DONE
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_LATER
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_NEVER
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_OPEN
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonEntity

/** Someone from the address book or a chat app who is not in the network, at least not under this name. */
data class NewPersonItem(
    val name: String,
    val refs: List<String>,
    /** Where they turned up, most recent first. */
    val sources: List<String>,
    val lastSeenAt: Long,
    /** Saved people whose names come close, offered first when the user says this is someone saved. */
    val maybe: List<PersonEntity> = emptyList(),
)

/** Someone added recently with nothing saved about what they do. */
data class MissingItem(val person: PersonEntity) {
    val ref: String get() = CheckinEntity.basicsRef(person.id)
}

/**
 * What the check-in asks about. Until Notes 2.9 it also asked about chats with people already
 * saved ("Talked to recently") and about needs and positions unconfirmed for a while ("Still
 * true?"); the user had them taken out on 2026-11-29 as more nagging than useful.
 */
data class CheckinList(
    val newPeople: List<NewPersonItem> = emptyList(),
    val missingInfo: List<MissingItem> = emptyList(),
) {
    val count: Int get() = newPeople.size + missingInfo.size
}

/**
 * Decides what the check-in asks about today.
 *
 * Kept as one pure function over the stored answers and the network, so a
 * person added through the assistant, or the work saved for someone, takes
 * its question off the list by itself.
 */
object CheckinRules {
    private const val DAY = 24 * 60 * 60 * 1000L

    /** "Later" on a person brings them back after this long. */
    const val LATER_PEOPLE = 7 * DAY

    /** "Later" on a missing detail. */
    const val LATER_RECORDS = 30 * DAY

    /** How long after being added someone is asked about if nothing on their work or study is saved. */
    const val MISSING_WINDOW = 30 * DAY

    /**
     * Missing-detail questions shown at once, oldest first, so they come a few
     * at a time rather than as a wall of them.
     */
    const val MAX_RECORD_ITEMS = 5

    fun build(rows: List<CheckinEntity>, snapshot: NetworkSnapshot, now: Long): CheckinList {
        val names = PeopleByName(snapshot.people)
        val recordRows = rows.filter { it.source == SOURCE_RECORDS }.associateBy { it.ref }

        // Each name is matched on its own, and only a name that matches nobody is asked about: two
        // names that differ only in their brackets can be two people.
        val unknown = rows.filter { it.source != SOURCE_RECORDS && NameKey.of(it.name).isNotEmpty() && names.find(it.name).isEmpty() }
        val newPeople = unknown.groupBy { NameKey.exact(it.name) }.values.mapNotNull { group -> newPerson(group, now, names) }

        fun quiet(ref: String): Boolean {
            val row = recordRows[ref] ?: return false
            return row.status == STATUS_NEVER || (row.status == STATUS_LATER && now - row.statusAt < LATER_RECORDS)
        }

        val placed = snapshot.affiliations.filter { it.current }.map { it.personId }.toSet()
        val missingInfo = snapshot.people
            .filter { !it.isSelf && !it.archived && it.id !in placed && now - it.createdAt <= MISSING_WINDOW }
            .map(::MissingItem)
            .filterNot { quiet(it.ref) }
            .sortedBy { it.person.createdAt }
            .take(MAX_RECORD_ITEMS)

        return CheckinList(
            newPeople = newPeople.sortedByDescending { it.lastSeenAt },
            missingInfo = missingInfo,
        )
    }

    /**
     * One card per name, however many places they turned up. "Never" or
     * "added" on any of them settles the name; "later" waits out its week
     * unless they turn up somewhere new meanwhile.
     */
    private fun newPerson(group: List<CheckinEntity>, now: Long, names: PeopleByName): NewPersonItem? {
        if (group.any { it.status == STATUS_NEVER || it.status == STATUS_DONE }) return null
        val due = group.any { it.status == STATUS_OPEN || (it.status == STATUS_LATER && now - it.statusAt >= LATER_PEOPLE) }
        if (!due) return null
        val latest = group.maxBy { it.lastSeenAt }
        return NewPersonItem(
            name = latest.name,
            refs = group.map { it.ref },
            sources = group.sortedByDescending { it.lastSeenAt }.map { it.source }.distinct(),
            lastSeenAt = latest.lastSeenAt,
            maybe = names.likely(latest.name),
        )
    }
}
