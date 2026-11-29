package com.azizjon.notes.people.life

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONObject

/**
 * For each person's file in the notes repo, the text the phone last wrote or took in (Notes 2.7).
 * It tells a change made elsewhere apart from the phone's own, and is the base of the merge when
 * both changed the same person. Kept in the app's no-backup storage, beside the database it goes
 * with; if it is lost, the next look takes the files as they are as the base.
 */
class PeopleBase(private val dir: File) {
    private fun personFile(id: Long) = File(dir, "$id.json")
    private val reportsFile get() = File(dir, "reports.json")
    private val takenFile get() = File(dir, "taken-new.json")

    fun person(id: Long): String? = personFile(id).takeIf { it.isFile }?.readText(Charsets.UTF_8)

    fun setPerson(id: Long, text: String) = write(personFile(id), text)

    fun removePerson(id: Long) {
        personFile(id).delete()
    }

    fun personIds(): Set<Long> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }
            .toSet()

    fun reports(): String? = reportsFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)

    fun setReports(text: String) = write(reportsFile, text)

    val isEmpty: Boolean get() = personIds().isEmpty() && !reportsFile.isFile

    fun clear() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    /** A new person's file (one without an id) that the phone took in: who it became, and the text it took. */
    data class Taken(val id: Long, val text: String)

    /**
     * What the phone took from the new person's file at [path] while that file is still there, so a
     * file it could not yet replace with one named after the id is never taken in twice, and a later
     * change to it goes to the same person.
     */
    fun taken(path: String): Taken? = takenAll()[path]

    fun takenPaths(): Set<String> = takenAll().keys

    fun markTaken(path: String, id: Long, text: String) = writeTaken(takenAll() + (path to Taken(id, text)))

    fun forgetTaken(path: String) {
        val all = takenAll()
        if (path in all) writeTaken(all - path)
    }

    private fun takenAll(): Map<String, Taken> {
        val json = takenFile.takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText(Charsets.UTF_8)) }.getOrNull() }
            ?: return emptyMap()
        return json.keys().asSequence().mapNotNull { path ->
            json.optJSONObject(path)?.let { path to Taken(it.optLong("id"), it.optString("text")) }
        }.toMap()
    }

    private fun writeTaken(all: Map<String, Taken>) {
        if (all.isEmpty()) {
            takenFile.delete()
            return
        }
        val json = JSONObject()
        all.forEach { (path, taken) -> json.put(path, JSONObject().put("id", taken.id).put("text", taken.text)) }
        write(takenFile, json.toString())
    }

    /** Through a file beside it and a rename, so a process killed halfway leaves the old text or the new one. */
    private fun write(target: File, text: String) {
        dir.mkdirs()
        val temp = File(dir, target.name + ".tmp")
        temp.writeText(text, Charsets.UTF_8)
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
