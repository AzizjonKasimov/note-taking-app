package com.azizjon.notes.people.checkin

import com.azizjon.notes.people.checkin.CheckinEntity.Companion.SOURCE_CONTACTS
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.SOURCE_RECORDS
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_OPEN
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The check-in's bookkeeping: who turned up where, and what the user answered. */
class CheckinRepository(
    private val store: CheckinStore,
    private val contacts: ContactsScanner,
    /** Outlives any screen, so a chat notification is recorded even with the app closed. */
    private val scope: CoroutineScope,
) {
    fun observe(): Flow<List<CheckinEntity>> = store.observeAll()

    suspend fun all(): List<CheckinEntity> = store.read { it.values.toList() }

    /**
     * Answers handed over from elsewhere: Network App's, once, when it moved into Notes
     * ([com.azizjon.notes.people.move.MoveFromNetworkApp]), and the old database's in 2.8. They
     * replace the rows kept for the same contacts and chats, since they carry what the user answered.
     */
    suspend fun takeHandover(rows: List<CheckinEntity>) = store.change { map -> rows.forEach { map[it.ref] = it } }

    /** Called from the notification listener, which must not block. */
    fun recordSightings(sightings: List<Sighting>, seenAt: Long) {
        scope.launch {
            store.change { map ->
                sightings.forEach { sighting ->
                    if (NameKey.of(sighting.name).isEmpty()) return@forEach
                    val name = sighting.name.take(MAX_NAME)
                    // Keyed with the brackets, so "Minsu (Gym)" and "Minsu (Lumen CTO)" stay two people.
                    val ref = CheckinEntity.chatRef(sighting.source, NameKey.exact(name))
                    val known = map[ref]
                    // Keeps the newest name and message time; never moves the time backwards.
                    map[ref] = known?.copy(name = name, lastSeenAt = maxOf(known.lastSeenAt, seenAt))
                        ?: CheckinEntity(ref, sighting.source, name, seenAt, seenAt, STATUS_OPEN, seenAt)
                }
            }
        }
    }

    /**
     * Brings the address book's names up to date. A contact seen for the first
     * time becomes a question; one deleted from the phone stops being one,
     * while answers already given are kept.
     */
    suspend fun refreshContacts(now: Long = System.currentTimeMillis()) {
        if (!contacts.permitted) return
        val phone = withContext(Dispatchers.IO) { contacts.read() }.associateBy { CheckinEntity.contactRef(it.lookupKey) }
        store.change { map ->
            val known = map.values.filter { it.source == SOURCE_CONTACTS }.associateBy { it.ref }
            phone.forEach { (ref, contact) ->
                val name = contact.name.take(MAX_NAME)
                val row = known[ref]
                when {
                    row == null -> map[ref] = CheckinEntity(ref, SOURCE_CONTACTS, name, now, now, STATUS_OPEN, now)
                    row.name != name -> map[ref] = row.copy(name = name)
                }
            }
            known.values.filter { it.ref !in phone && it.status == STATUS_OPEN }.forEach { map.remove(it.ref) }
        }
    }

    suspend fun setStatus(refs: List<String>, status: String, now: Long = System.currentTimeMillis()) {
        store.change { map -> refs.forEach { ref -> map[ref]?.let { map[ref] = it.copy(status = status, statusAt = now) } } }
    }

    /** "Later" or "never" on a record question; its row is created by the first answer. */
    suspend fun setRecordStatus(ref: String, status: String, now: Long = System.currentTimeMillis()) {
        store.change { map -> map[ref] = CheckinEntity(ref, SOURCE_RECORDS, "", now, now, status, now) }
    }

    private companion object {
        const val MAX_NAME = 200
    }
}
