package com.azizjon.notes.people.checkin

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The check-in's bookkeeping, by [CheckinEntity.ref], in a file of its own on the phone (Notes 2.8,
 * in place of a table in People's database). It never goes into the notes repo, which holds only
 * people's records, and lives in no-backup storage, which Android's backup leaves out. A change is
 * written a moment after it is made, so a burst of chat notifications is one write.
 */
class CheckinStore(private val file: File, private val scope: CoroutineScope, private val writeDelayMs: Long = 1_000L) {
    private val mutex = Mutex()
    private var rows: LinkedHashMap<String, CheckinEntity>? = null
    private val all = MutableStateFlow<List<CheckinEntity>>(emptyList())
    private var writing: Job? = null

    /** Every row, as it changes; read from the file the first time. */
    fun observeAll(): Flow<List<CheckinEntity>> {
        if (rows == null) scope.launch { read { } }
        return all.asStateFlow()
    }

    suspend fun <T> read(block: (Map<String, CheckinEntity>) -> T): T = mutex.withLock { block(loaded()) }

    /** Changes rows in one go; the file follows shortly. */
    suspend fun <T> change(block: (MutableMap<String, CheckinEntity>) -> T): T = mutex.withLock {
        val map = loaded()
        val result = block(map)
        all.value = map.values.toList()
        writeSoon()
        result
    }

    /** Writes now what is waiting to be written, as tests and a closing app want. */
    suspend fun flush() {
        writing?.cancel()
        val text = mutex.withLock { rows?.let(::encode) } ?: return
        write(text)
    }

    private suspend fun loaded(): LinkedHashMap<String, CheckinEntity> {
        rows?.let { return it }
        val read = withContext(Dispatchers.IO) { if (file.isFile) runCatching { decode(file.readText(Charsets.UTF_8)) }.getOrNull() else null }
        val map = LinkedHashMap<String, CheckinEntity>()
        read?.forEach { map[it.ref] = it }
        rows = map
        all.value = map.values.toList()
        return map
    }

    private fun writeSoon() {
        writing?.cancel()
        writing = scope.launch {
            delay(writeDelayMs)
            val text = mutex.withLock { rows?.let(::encode) } ?: return@launch
            write(text)
        }
    }

    /** Through a file beside it and a rename, so a process killed halfway leaves the old rows or the new. */
    private suspend fun write(text: String) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.writeText(text, Charsets.UTF_8)
        try {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        fun encode(rows: Map<String, CheckinEntity>): String = JSONArray(
            rows.values.map { row ->
                JSONObject()
                    .put("ref", row.ref).put("source", row.source).put("name", row.name)
                    .put("firstSeenAt", row.firstSeenAt).put("lastSeenAt", row.lastSeenAt)
                    .put("status", row.status).put("statusAt", row.statusAt)
            },
        ).toString()

        fun decode(text: String): List<CheckinEntity> {
            val array = JSONArray(text)
            return (0 until array.length()).mapNotNull { index ->
                val row = array.optJSONObject(index) ?: return@mapNotNull null
                val ref = row.optString("ref").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                CheckinEntity(
                    ref = ref,
                    source = row.optString("source"),
                    name = row.optString("name"),
                    firstSeenAt = row.optLong("firstSeenAt"),
                    lastSeenAt = row.optLong("lastSeenAt"),
                    status = row.optString("status", CheckinEntity.STATUS_OPEN),
                    statusAt = row.optLong("statusAt"),
                )
            }
        }
    }
}
