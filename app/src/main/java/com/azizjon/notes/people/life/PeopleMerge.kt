package com.azizjon.notes.people.life

import com.azizjon.notes.life.FileMerger
import com.azizjon.notes.people.data.AffiliationEntity
import com.azizjon.notes.people.data.CapabilityEntity
import com.azizjon.notes.people.data.FactEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.PeopleDataException
import com.azizjon.notes.people.data.PeopleJson
import com.azizjon.notes.people.data.PersonEntity
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/**
 * People's files as JSON, and their three-way merge. Since Notes 2.8 the files in the notes repo are
 * where People keeps its records: agents on the PC change them as well as the phone, so changes
 * made on both sides are merged record by record, in a sync ([fileMerger]) and when the phone reads
 * two files for one person ([PeopleStore]). Where both sides changed the same record, or the same
 * field of the person, the other side's version (GitHub's) wins; git keeps the one that lost.
 */
object PeopleMerge {
    const val PERSON_FORMAT = "notes-people-person"
    const val REPORTS_FORMAT = "notes-people-reports"
    const val VERSION = 1

    /** A person's records, in the order their file holds them. */
    val SECTIONS = listOf("affiliations", "interactions", "needs", "capabilities", "facts")

    /** One person's file: the person, and each section's records, as JSON. */
    class Doc(val person: JSONObject, val sections: Map<String, List<JSONObject>>)

    /** Reads a person's file; an agent's file may leave out sections, ids, and dates. */
    fun parse(text: String): Doc {
        val json = runCatching { JSONObject(text) }.getOrElse { throw PeopleDataException("it is not readable JSON") }
        if (json.optString("format") != PERSON_FORMAT || json.optInt("version", VERSION) != VERSION) {
            throw PeopleDataException("it is not a person's file that this version of Butler knows")
        }
        val person = json.optJSONObject("person") ?: throw PeopleDataException("it has no person")
        return Doc(person, SECTIONS.associateWith { name -> json.optJSONArray(name).objects() })
    }

    /** A person's file as the phone writes it: one record a line, notes newest first, the rest by id. */
    fun write(person: JSONObject, sections: Map<String, List<JSONObject>>, schemaVersion: Int): String = buildString {
        append("{\"format\":\"$PERSON_FORMAT\",\"version\":$VERSION,\"schemaVersion\":$schemaVersion,\n")
        append("\"person\":").append(person.toString())
        SECTIONS.forEach { name -> append(",\n\"").append(name).append("\":").append(lines(sorted(name, sections[name].orEmpty()))) }
        append("\n}\n")
    }

    fun writeReports(reports: List<JSONObject>): String = buildString {
        append("{\"format\":\"$REPORTS_FORMAT\",\"version\":$VERSION,\n\"reports\":")
        append(lines(reports.sortedWith(compareBy({ id(it) <= 0 }, { id(it) }))))
        append("\n}\n")
    }

    /** The reports file's reports; an unreadable one throws. */
    fun parseReports(text: String): List<JSONObject> {
        val json = runCatching { JSONObject(text) }.getOrElse { throw PeopleDataException("it is not readable JSON") }
        if (json.optString("format") != REPORTS_FORMAT) throw PeopleDataException("it is not People's reports file")
        return json.optJSONArray("reports").objects()
    }

    /**
     * Merges one person's file changed on both sides since [base] (null when there is none): each
     * field of the person and each record by id, taking a side's change where only it changed. A
     * record removed on one side and changed on the other is kept, changed. Records without an id
     * are new, from an agent, and are kept from both sides.
     */
    fun merge(base: String?, ours: String, theirs: String): String {
        val b = base?.let { runCatching { parse(it) }.getOrNull() }
        val o = parse(ours)
        val t = parse(theirs)
        val person = mergeObject(b?.person, o.person, t.person)
        val sections = SECTIONS.associateWith { name ->
            mergeRecords(b?.sections?.get(name).orEmpty(), o.sections[name].orEmpty(), t.sections[name].orEmpty())
        }
        return write(person, sections, schemaVersion(theirs))
    }

    fun mergeReports(base: String?, ours: String, theirs: String): String {
        val b = base?.let { runCatching { parseReports(it) }.getOrNull() }.orEmpty()
        return writeReports(mergeRecords(b, parseReports(ours), parseReports(theirs)))
    }

    /** People's merge for a sync: their files record by record, anything else line by line. */
    val fileMerger = FileMerger { path, base, phone, other ->
        val person = PeopleFiles.isPersonFile(path)
        if (!person && path != PeopleFiles.REPORTS) return@FileMerger null
        runCatching {
            val b = base?.toString(Charsets.UTF_8)
            val p = phone.toString(Charsets.UTF_8)
            val o = other.toString(Charsets.UTF_8)
            (if (person) merge(b, p, o) else mergeReports(b, p, o)).toByteArray(Charsets.UTF_8)
        }.getOrNull() // An unreadable side: the line merge keeps both versions, for the user to settle.
    }

    /** Whether two texts hold the same person and records, whatever their spacing and key order. */
    fun sameFile(a: String?, b: String?): Boolean {
        if (a == b) return true
        if (a == null || b == null) return false
        val x = runCatching { parse(a) }.getOrNull() ?: return false
        val y = runCatching { parse(b) }.getOrNull() ?: return false
        return canonical(x.person) == canonical(y.person) &&
            SECTIONS.all { name -> x.sections[name].orEmpty().map(::canonical).sorted() == y.sections[name].orEmpty().map(::canonical).sorted() }
    }

    // ---- Reading a file into the phone's records ----

    /** A person's file read into People's records. Ids of 0 are new records, which get one there. */
    class Imported(
        val person: PersonEntity,
        /** The file leaves out the contact value: keep the one the phone has. */
        val keepContact: Boolean,
        val interactions: List<InteractionEntity>,
        val needs: List<NeedEntity>,
        val capabilities: List<CapabilityEntity>,
        val affiliations: List<AffiliationEntity>,
        val facts: List<FactEntity>,
    )

    /**
     * Reads [doc] into records, filling what an agent may leave out: an id (a new record), a date
     * (today, or its `date` as YYYY-MM-DD), and where a note came from. With [asNew], as for a new
     * person's file, every id in it is dropped, so nothing it holds can clash with the phone's.
     */
    fun imported(doc: Doc, now: Long, zone: ZoneId, asNew: Boolean = false): Imported {
        val p = doc.person
        val name = p.optString("name").trim()
        if (name.isEmpty()) throw PeopleDataException("the person has no name")
        fun id(o: JSONObject) = if (asNew) 0L else o.optLong("id", 0L).coerceAtLeast(0L)
        fun time(o: JSONObject, key: String): Long = when {
            o.has(key) && !o.isNull(key) -> o.optLong(key, now)
            o.optString("date").isNotBlank() -> runCatching {
                LocalDate.parse(o.optString("date").trim()).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            }.getOrElse { throw PeopleDataException("\"${o.optString("date")}\" is not a date like 2026-11-29") }
            else -> now
        }
        fun source(o: JSONObject): Long? =
            if (asNew || !o.has("sourceInteractionId") || o.isNull("sourceInteractionId")) null else o.optLong("sourceInteractionId")
        fun text(o: JSONObject, key: String, what: String): String =
            o.optString(key).trim().ifEmpty { throw PeopleDataException("$what has no $key") }

        val person = PersonEntity(
            id = id(p),
            name = name,
            location = p.optString("location"),
            contact = p.optString("contact"),
            relationship = p.optString("relationship"),
            tags = p.optString("tags"),
            notes = p.optString("notes"),
            isSelf = p.optBoolean("isSelf"),
            archived = p.optBoolean("archived"),
            createdAt = p.optLong("createdAt", now),
            updatedAt = p.optLong("updatedAt", now),
            aliases = p.optString("aliases"),
            formerAliases = p.optString("formerAliases"),
            keepInTouchDays = PeopleJson.keepInTouchDays(p),
            snoozedUntil = PeopleJson.snoozedUntil(p),
        )
        val sections = doc.sections
        return Imported(
            person = person,
            keepContact = !p.has("contact"),
            interactions = sections["interactions"].orEmpty().map { o ->
                InteractionEntity(
                    id = id(o), personId = person.id, note = text(o, "note", "a note"),
                    occurredAt = time(o, "occurredAt"), createdAt = o.optLong("createdAt", now),
                    origin = o.optString("origin").takeIf { it in InteractionEntity.ORIGINS } ?: InteractionEntity.ORIGIN_MANUAL,
                )
            },
            needs = sections["needs"].orEmpty().map { o ->
                NeedEntity(
                    id = id(o), personId = person.id, text = text(o, "text", "a need"),
                    status = o.optString("status").takeIf { it == NeedEntity.STATUS_CLOSED } ?: NeedEntity.STATUS_ACTIVE,
                    lastConfirmedAt = time(o, "lastConfirmedAt"), createdAt = o.optLong("createdAt", now),
                    sourceInteractionId = source(o),
                    helpedAt = if (!o.has("helpedAt") || o.isNull("helpedAt")) null else o.optLong("helpedAt"),
                )
            },
            capabilities = sections["capabilities"].orEmpty().map { o ->
                CapabilityEntity(
                    id = id(o), personId = person.id, text = text(o, "text", "a capability"),
                    lastConfirmedAt = time(o, "lastConfirmedAt"), createdAt = o.optLong("createdAt", now),
                    active = o.optBoolean("active", true), sourceInteractionId = source(o),
                )
            },
            affiliations = sections["affiliations"].orEmpty().map { o ->
                AffiliationEntity(
                    id = id(o), personId = person.id,
                    organization = o.optString("organization").trim(), role = o.optString("role").trim(),
                    current = o.optBoolean("current", true),
                    lastConfirmedAt = time(o, "lastConfirmedAt"), createdAt = o.optLong("createdAt", now),
                    sourceInteractionId = source(o),
                    kind = if (o.optString("kind") == AffiliationEntity.KIND_EDUCATION) AffiliationEntity.KIND_EDUCATION else AffiliationEntity.KIND_WORK,
                ).also { if (it.organization.isEmpty() && it.role.isEmpty()) throw PeopleDataException("a position has neither organization nor role") }
            },
            facts = sections["facts"].orEmpty().map { o ->
                FactEntity(
                    id = id(o), personId = person.id, text = text(o, "text", "a fact"),
                    lastConfirmedAt = time(o, "lastConfirmedAt"), createdAt = o.optLong("createdAt", now),
                    sourceInteractionId = source(o),
                )
            },
        )
    }

    // ---- The merge's parts ----

    private fun id(o: JSONObject): Long = o.optLong("id", 0L)

    private fun schemaVersion(text: String): Int = runCatching { JSONObject(text).optInt("schemaVersion", 10) }.getOrDefault(10)

    private fun mergeObject(base: JSONObject?, ours: JSONObject, theirs: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = LinkedHashSet<String>()
        theirs.keys().forEach { keys += it }
        ours.keys().forEach { keys += it }
        for (key in keys) {
            val b = base?.opt(key)
            val o = ours.opt(key)
            val t = theirs.opt(key)
            val pick = when {
                value(o) == value(t) -> o
                value(o) == value(b) -> t
                value(t) == value(b) -> o
                else -> t ?: o
            }
            if (pick != null) out.put(key, pick)
        }
        return out
    }

    private fun mergeRecords(base: List<JSONObject>, ours: List<JSONObject>, theirs: List<JSONObject>): List<JSONObject> {
        fun byId(list: List<JSONObject>) = list.filter { id(it) > 0 }.associateBy(::id)
        val b = byId(base)
        val o = byId(ours)
        val t = byId(theirs)
        val out = ArrayList<JSONObject>()
        for (rid in LinkedHashSet(t.keys + o.keys + b.keys)) {
            val bb = b[rid]
            val oo = o[rid]
            val tt = t[rid]
            val pick = when {
                bb == null -> tt ?: oo
                oo == null && tt == null -> null
                oo == null -> tt.takeUnless { same(it, bb) }
                tt == null -> oo.takeUnless { same(it, bb) }
                same(oo, tt) -> oo
                same(oo, bb) -> tt
                same(tt, bb) -> oo
                else -> tt
            }
            if (pick != null) out += pick
        }
        // Records without an id are new, from an agent on the PC; the phone gives them ids. One the base
        // already held is no news: a side that no longer has it as it was took it in (with an id) or
        // removed it, so it stays only where both sides still have it.
        val baseNew = base.filter { id(it) <= 0 }
        fun inBase(r: JSONObject) = baseNew.any { same(it, r) }
        out += ours.filter { id(it) <= 0 && (!inBase(it) || theirs.any { t -> same(t, it) }) }
        out += theirs.filter { id(it) <= 0 && !inBase(it) && ours.none { o -> same(o, it) } }
        return out
    }

    private fun same(a: JSONObject?, b: JSONObject?): Boolean = canonical(a) == canonical(b)

    private fun canonical(o: JSONObject?): String =
        if (o == null) "null" else o.keys().asSequence().sorted().joinToString(",", "{", "}") { "$it=${value(o.opt(it))}" }

    private fun value(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> canonical(v)
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { value(v.opt(it)) }
        is Number -> if (v.toDouble() == v.toLong().toDouble()) v.toLong().toString() else v.toString()
        else -> v.toString()
    }

    private fun sorted(section: String, records: List<JSONObject>): List<JSONObject> =
        if (section == "interactions") {
            records.sortedWith(compareByDescending<JSONObject> { it.optLong("occurredAt", 0L) }.thenByDescending(::id))
        } else {
            records.sortedWith(compareBy({ id(it) <= 0 }, ::id))
        }

    private fun lines(items: List<JSONObject>): String =
        if (items.isEmpty()) "[]" else items.joinToString(",\n", prefix = "[\n", postfix = "\n]") { it.toString() }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
