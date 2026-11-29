package com.azizjon.notes.people.life

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.azizjon.notes.people.PeopleStorage
import com.azizjon.notes.people.checkin.CheckinEntity
import com.azizjon.notes.people.data.AffiliationEntity
import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.CapabilityEntity
import com.azizjon.notes.people.data.FactEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonEntity
import java.io.File

/**
 * The database Notes kept People in from 2.5 to 2.7 (`people.db`, Room's, at schema 10), read once
 * by [PeopleStore] when 2.8 first starts and then removed, with the folder 2.7 kept beside it
 * (`people-base`: each person's file as 2.7 last wrote or read it). Read with Android's own SQLite.
 */
class LegacyPeopleDatabase(private val context: Context) : LegacyPeople {
    private val file: File get() = context.getDatabasePath(PeopleStorage.DATABASE)
    private val baseDir: File get() = File(context.noBackupFilesDir, "people-base")

    override fun exists(): Boolean = file.exists()

    override fun read(): LegacyPeople.Contents =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            val snapshot = NetworkSnapshot(
                people = db.rows("SELECT * FROM people") { c ->
                    PersonEntity(
                        id = c.long("id"), name = c.text("name"), location = c.text("location"), contact = c.text("contact"),
                        relationship = c.text("relationship"), tags = c.text("tags"), notes = c.text("notes"),
                        isSelf = c.bool("isSelf"), archived = c.bool("archived"), createdAt = c.long("createdAt"),
                        updatedAt = c.long("updatedAt"), aliases = c.text("aliases"), formerAliases = c.text("formerAliases"),
                    )
                },
                interactions = db.rows("SELECT * FROM interactions") { c ->
                    InteractionEntity(
                        id = c.long("id"), personId = c.long("personId"), note = c.text("note"), occurredAt = c.long("occurredAt"),
                        createdAt = c.long("createdAt"), origin = c.text("origin"),
                    )
                },
                needs = db.rows("SELECT * FROM needs") { c ->
                    NeedEntity(
                        id = c.long("id"), personId = c.long("personId"), text = c.text("text"), status = c.text("status"),
                        lastConfirmedAt = c.long("lastConfirmedAt"), createdAt = c.long("createdAt"),
                        sourceInteractionId = c.longOrNull("sourceInteractionId"), helpedAt = c.longOrNull("helpedAt"),
                    )
                },
                capabilities = db.rows("SELECT * FROM capabilities") { c ->
                    CapabilityEntity(
                        id = c.long("id"), personId = c.long("personId"), text = c.text("text"), lastConfirmedAt = c.long("lastConfirmedAt"),
                        createdAt = c.long("createdAt"), active = c.bool("active"), sourceInteractionId = c.longOrNull("sourceInteractionId"),
                    )
                },
                affiliations = db.rows("SELECT * FROM affiliations") { c ->
                    AffiliationEntity(
                        id = c.long("id"), personId = c.long("personId"), organization = c.text("organization"), role = c.text("role"),
                        current = c.bool("current"), lastConfirmedAt = c.long("lastConfirmedAt"), createdAt = c.long("createdAt"),
                        sourceInteractionId = c.longOrNull("sourceInteractionId"), kind = c.text("kind"),
                    )
                },
                facts = db.rows("SELECT * FROM facts") { c ->
                    FactEntity(
                        id = c.long("id"), personId = c.long("personId"), text = c.text("text"), lastConfirmedAt = c.long("lastConfirmedAt"),
                        createdAt = c.long("createdAt"), sourceInteractionId = c.longOrNull("sourceInteractionId"),
                    )
                },
            )
            val feedback = db.rows("SELECT * FROM ai_feedback") { c ->
                AiFeedbackEntity(
                    id = c.long("id"), stage = c.text("stage"), label = c.text("label"), note = c.text("note"),
                    userMessage = c.text("userMessage"), assistantMessage = c.text("assistantMessage"),
                    assistantDetail = c.text("assistantDetail"), appVersion = c.text("appVersion"), createdAt = c.long("createdAt"),
                )
            }
            val checkins = db.rows("SELECT * FROM checkins") { c ->
                CheckinEntity(
                    ref = c.text("ref"), source = c.text("source"), name = c.text("name"), firstSeenAt = c.long("firstSeenAt"),
                    lastSeenAt = c.long("lastSeenAt"), status = c.text("status"), statusAt = c.long("statusAt"),
                )
            }
            // The highest id each table gave out, which a deleted row's id may be above.
            val marks = runCatching { db.rows("SELECT name, seq FROM sqlite_sequence") { c -> c.text("name") to c.long("seq") }.toMap() }
                .getOrDefault(emptyMap())
            LegacyPeople.Contents(
                snapshot = snapshot,
                feedback = feedback,
                checkins = checkins,
                idMarks = marks,
                base = { id -> File(baseDir, "$id.json").takeIf { it.isFile }?.readText(Charsets.UTF_8) },
                baseReports = File(baseDir, "reports.json").takeIf { it.isFile }?.readText(Charsets.UTF_8),
            )
        }

    override fun delete() {
        context.deleteDatabase(PeopleStorage.DATABASE)
        baseDir.deleteRecursively()
    }
}

private fun <T> SQLiteDatabase.rows(sql: String, row: (Cursor) -> T): List<T> =
    rawQuery(sql, null).use { cursor -> buildList { while (cursor.moveToNext()) add(row(cursor)) } }

private fun Cursor.long(name: String): Long = getLong(getColumnIndexOrThrow(name))

private fun Cursor.text(name: String): String = getString(getColumnIndexOrThrow(name)).orEmpty()

private fun Cursor.bool(name: String): Boolean = getInt(getColumnIndexOrThrow(name)) != 0

private fun Cursor.longOrNull(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }
