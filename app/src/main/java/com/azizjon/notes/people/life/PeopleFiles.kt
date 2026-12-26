package com.azizjon.notes.people.life

import com.azizjon.notes.people.data.AiFeedbackEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PeopleDataException
import com.azizjon.notes.people.data.PeopleJson
import com.azizjon.notes.people.data.PeopleJson.mapObjects
import com.azizjon.notes.people.data.PeoplePayload
import com.azizjon.notes.people.data.PersonEntity
import java.text.Normalizer
import java.util.Locale
import org.json.JSONObject

/**
 * People's records as files in the notes repo (life): one JSON file per person in `people/`, named
 * after them, and the reported answers in `people/reports.json` (the user's decision of 2026-11-28,
 * in place of Network App's encrypted backup). From Notes 2.8 they are the only place People keeps
 * its records (the user's decisions of 2026-11-29): the phone writes a person's file with each
 * change, agents on the PC may change them too, and each sync brings their changes in ([PeopleStore],
 * [PeopleMerge]). They hold everything, contact values too (also the user's choice that day: the
 * repo is private), so git can bring back anything.
 *
 * Each record is one line, so git keeps a small change for each save, merges changes to different
 * records, and the files stay readable.
 */
object PeopleFiles {
    const val FOLDER = "people"
    const val DRAFTS = "$FOLDER/drafts"
    const val REPORTS = "$FOLDER/reports.json"

    /** Long enough to tell people apart by their file's name; the id keeps every name unique. */
    private const val MAX_NAME = 40

    /** Every file the folder should hold for [payload], by path: the people's, then the reports. */
    fun files(payload: PeoplePayload): Map<String, String> {
        val snapshot = payload.snapshot
        val out = linkedMapOf<String, String>()
        snapshot.people.sortedBy { it.id }.forEach { person -> out[pathOf(person)] = personFile(person, snapshot) }
        out[REPORTS] = reportsFile(payload.feedback)
        return out
    }

    fun pathOf(person: PersonEntity): String = "$FOLDER/${fileName(person)}"

    /** "dana-whitfield-12.json": the name in lower case with anything but letters and digits as one dash, then the id. */
    fun fileName(person: PersonEntity): String {
        val name = Normalizer.normalize(person.name, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .map { if (it.isLetterOrDigit()) it else '-' }
            .joinToString("")
            .replace(Regex("-+"), "-")
            .trim('-')
            .take(MAX_NAME)
            .trimEnd('-')
        return if (name.isEmpty()) "person-${person.id}.json" else "$name-${person.id}.json"
    }

    /** A person's own file (not the reports), directly in the folder. */
    fun isPersonFile(path: String): Boolean =
        path.startsWith("$FOLDER/") && path.indexOf('/', FOLDER.length + 1) < 0 &&
            path.endsWith(".json") && path != REPORTS

    /** The id at the end of a person's file name ("dana-whitfield-12.json" is 12), or null without one. */
    fun idOf(path: String): Long? =
        path.substringAfterLast('/').removeSuffix(".json").substringAfterLast('-').toLongOrNull()

    /** One person's file, as the phone writes it from its records (notes newest first, as a reader wants them). */
    fun personFile(person: PersonEntity, snapshot: NetworkSnapshot): String {
        val id = person.id
        val sections = mapOf(
            "affiliations" to snapshot.affiliations.filter { it.personId == id }.map(PeopleJson::affiliation),
            "interactions" to snapshot.interactions.filter { it.personId == id }.map(PeopleJson::interaction),
            "needs" to snapshot.needs.filter { it.personId == id }.map(PeopleJson::need),
            "capabilities" to snapshot.capabilities.filter { it.personId == id }.map(PeopleJson::capability),
            "facts" to snapshot.facts.filter { it.personId == id }.map(PeopleJson::fact),
        )
        return PeopleMerge.write(PeopleJson.person(person, withContact = true), sections, PeopleJson.SCHEMA_VERSION)
    }

    fun reportsFile(feedback: List<AiFeedbackEntity>): String = PeopleMerge.writeReports(feedback.map(PeopleJson::feedback))

    /**
     * The folder's files ([files] by path, people's and the reports) read back into one payload,
     * checked as a whole, for a People that is still empty.
     */
    fun read(files: Map<String, String>): PeoplePayload {
        val people = mutableListOf<PersonEntity>()
        val parts = NetworkSnapshot()
        var snapshot = parts
        var feedback = emptyList<AiFeedbackEntity>()
        files.forEach { (path, text) ->
            val json = runCatching { JSONObject(text) }.getOrElse { throw PeopleDataException("$path is not readable.") }
            when {
                path == REPORTS -> {
                    require(json, PeopleMerge.REPORTS_FORMAT, path)
                    feedback = json.getJSONArray("reports").mapObjects(PeopleJson::readFeedback)
                }
                isPersonFile(path) -> {
                    require(json, PeopleMerge.PERSON_FORMAT, path)
                    people += PeopleJson.readPerson(json.getJSONObject("person"))
                    snapshot = snapshot.copy(
                        affiliations = snapshot.affiliations + json.getJSONArray("affiliations").mapObjects(PeopleJson::readAffiliation),
                        interactions = snapshot.interactions + json.getJSONArray("interactions").mapObjects(PeopleJson::readInteraction),
                        needs = snapshot.needs + json.getJSONArray("needs").mapObjects(PeopleJson::readNeed),
                        capabilities = snapshot.capabilities + json.getJSONArray("capabilities").mapObjects(PeopleJson::readCapability),
                        facts = snapshot.facts + json.getJSONArray("facts").mapObjects(PeopleJson::readFact),
                    )
                }
            }
        }
        return PeoplePayload(snapshot.copy(people = people.sortedBy { it.id }), feedback).also(PeopleJson::validate)
    }

    private fun require(json: JSONObject, format: String, path: String) {
        if (json.optString("format") != format || json.optInt("version") != PeopleMerge.VERSION) {
            throw PeopleDataException("$path was written by a version of Butler that this one does not know.")
        }
    }
}
