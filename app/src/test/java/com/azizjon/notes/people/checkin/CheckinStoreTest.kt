package com.azizjon.notes.people.checkin

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The check-in's bookkeeping in its own file on the phone (Notes 2.8). Made-up names only. */
class CheckinStoreTest {
    private val dir = Files.createTempDirectory("checkins").toFile()
    private val file = File(dir, "people-checkins.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun row(ref: String, status: String = CheckinEntity.STATUS_OPEN) =
        CheckinEntity(ref, "telegram", "Minsu (Gym)", 10, 20, status, 20)

    @Test
    fun answersAreKeptAcrossAStart() = runBlocking {
        val store = CheckinStore(file, scope)
        store.change { it["chat:telegram:minsu (gym)"] = row("chat:telegram:minsu (gym)", CheckinEntity.STATUS_NEVER) }
        store.change { it["contact:abc"] = row("contact:abc") }
        store.flush()

        val again = CheckinStore(file, scope)
        val rows = again.read { it.values.toList() }

        assertEquals(listOf(row("chat:telegram:minsu (gym)", CheckinEntity.STATUS_NEVER), row("contact:abc")), rows)
    }

    @Test
    fun aMissingOrBrokenFileIsAnEmptyStart() = runBlocking {
        assertTrue(CheckinStore(file, scope).read { it.isEmpty() })
        file.writeText("{ not a list")
        assertTrue(CheckinStore(file, scope).read { it.isEmpty() })
    }
}
