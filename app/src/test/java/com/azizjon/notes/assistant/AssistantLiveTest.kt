package com.azizjon.notes.assistant

import com.azizjon.notes.life.FileEdit
import com.azizjon.notes.people.ai.PeopleTools
import com.azizjon.notes.people.data.AffiliationEntity
import com.azizjon.notes.people.data.CapabilityEntity
import com.azizjon.notes.people.data.InteractionEntity
import com.azizjon.notes.people.data.MemoryNetworkDao
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.PersonEntity
import com.azizjon.notes.people.data.memoryPeople
import com.azizjon.notes.reminders.ReminderPlan
import com.azizjon.notes.reminders.Reminders
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.diff.DiffAlgorithm
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.diff.RawText
import org.eclipse.jgit.diff.RawTextComparator
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The one assistant (Notes 2.6) against the real AI gateway, on a throwaway copy of a repository
 * and made-up people in memory: each message's reply, time, changes to files as diffs, and what it
 * saved on people, so its rules can be tried without a phone. The source repo's uncommitted
 * `ASSISTANT.md` and `reminders/README.md` go into the copy, since rule edits are what this is for.
 * Nothing reaches the source repo, GitHub, or a phone. Use a made-up repo with life's rules, never
 * a copy of life, whose files would go to the gateway. Run it through bwenv, which gives it the
 * gateway key from Bitwarden:
 *
 *     bwenv .\gradlew.bat testDebugUnitTest --rerun --tests *AssistantLiveTest -Passistant.live=E:\path\to\repo
 *
 * `-Passistant.messages=<file>` takes the messages from a file, one per line, in place of the
 * built-in ones; each message sees the earlier ones, as in the app. `-Passistant.model=claude-haiku-5-5`
 * and `-Passistant.effort=low` try another model or thinking level than the app's first pick.
 * Through bwenv on Windows, PowerShell splits `-Passistant.live=E:\...` at the drive's colon, so give
 * the settings as environment variables instead, which Gradle reads as the same properties:
 * `${env:ORG_GRADLE_PROJECT_assistant.live} = 'E:\path\to\repo'`.
 */
class AssistantLiveTest {
    @Test
    fun liveTurns() = runBlocking {
        val source = System.getProperty("assistant.live")
        assumeTrue("Set -Passistant.live=<repo> to talk to the real gateway.", source != null)
        val token = System.getenv("GATEWAY_TOKEN")
        check(!token.isNullOrBlank()) { "Run this through bwenv, so that GATEWAY_TOKEN comes from Bitwarden." }
        val repo = copyOf(File(source!!))
        val (store, dao) = memoryPeople()
        seed(dao)
        val messages = System.getProperty("assistant.messages")?.let { path -> File(path).readLines().filter { it.isNotBlank() } }
            ?: DEFAULT_MESSAGES
        val assistant = Assistant(
            gateway = GatewayClient(token = { token }),
            tools = AssistantTools(repo),
            repo = repo,
            people = PeopleTools(store),
            afterTurn = { changes -> expand(repo, changes) },
            clock = ZonedDateTime::now,
        )
        val choice = AssistantChoice(
            model = System.getProperty("assistant.model")?.let { id -> AssistantModel.entries.single { it.id == id } }
                ?: AssistantChoice.DEFAULT.model,
            effort = System.getProperty("assistant.effort")?.let { id -> AssistantEffort.entries.single { it.id == id } }
                ?: AssistantChoice.DEFAULT.effort,
        )
        println("Running on ${choice.label}")
        val earlier = mutableListOf<AssistantPrompt.Earlier>()
        var total = 0.0
        for (message in messages) {
            val started = System.nanoTime()
            val steps = mutableListOf<String>()
            val log = TurnLog()
            val outcome = assistant.run(message, earlier.takeLast(AssistantSession.MAX_EARLIER), log, choice) { progress ->
                if (progress != Assistant.THINKING) steps += progress
            }
            val seconds = (System.nanoTime() - started) / 1e9
            total += seconds
            println("\n=== \"$message\"  (%.1f s, %d steps)".format(seconds, steps.size))
            steps.forEach { println("    . $it") }
            outcome.error?.let { println("  ERROR: $it") }
            outcome.reply?.let { println("  Reply: $it") }
            for (change in outcome.changes) {
                println("  Change: ${change.summary}")
                change.files.forEach { f -> println(diff(f).prependIndent("      ")) }
            }
            log.people.saved.forEach { println("  People: $it") }
            log.people.pending.forEach { println("  Waiting for the user: ${it.description}") }
            earlier += AssistantPrompt.Earlier(message, outcome.reply, outcome.changes.map { it.summary }, log.people.memory.toList())
        }
        println("\n${messages.size} messages in %.0f s; the copy is at ${repo.root}".format(total))
        println("\nPeople at the end:")
        val end = store.snapshot()
        end.people.forEach { person ->
            val keep = listOfNotNull(
                person.keepInTouchDays?.let { "keep in touch every $it days" },
                person.snoozedUntil.takeIf { it.isNotEmpty() }?.let { "put off until $it" },
            ).joinToString("; ").takeIf { it.isNotEmpty() }?.let { " [$it]" }.orEmpty()
            println("- ${person.name} (person ${person.id})" + (if (person.otherNames.isEmpty()) "" else " (also ${person.otherNames.joinToString()})") + keep)
            end.affiliations.filter { it.personId == person.id }.forEach { println("    ${if (it.isEducation) "studied" else "works"}: ${it.label}") }
            end.needs.filter { it.personId == person.id }.forEach { println("    needs: ${it.text}") }
            end.capabilities.filter { it.personId == person.id }.forEach { println("    can: ${it.text}") }
            end.facts.filter { it.personId == person.id }.forEach { println("    fact: ${it.text}") }
            end.interactions.filter { it.personId == person.id }.forEach { println("    note: ${it.note}") }
        }
    }

    /**
     * Made-up people, with ordinary-looking names: placeholder-looking ones make the model hesitate.
     * Dana (person 1) last talked 100 days ago, so she is due to keep in touch with (2.14), with a
     * need that Jordan's team could help with.
     */
    private suspend fun seed(dao: MemoryNetworkDao) {
        val now = System.currentTimeMillis()
        val talk = now - 100L * 24 * 60 * 60 * 1000
        val dana = dao.insertPerson(PersonEntity(name = "Dana Whitfield", location = "Berlin", createdAt = talk, updatedAt = now))
        dao.insertCapability(CapabilityEntity(personId = dana, text = "Knows seed investors in Berlin.", lastConfirmedAt = now, createdAt = now))
        val note = dao.insertInteraction(
            InteractionEntity(
                personId = dana, note = "Dana Whitfield is moving to Seoul in December and is looking for a frontend developer job there.",
                occurredAt = talk, createdAt = talk, origin = InteractionEntity.ORIGIN_ASSISTANT,
            ),
        )
        dao.insertNeed(
            NeedEntity(personId = dana, text = "Dana Whitfield is looking for a frontend developer job in Seoul.", lastConfirmedAt = talk, createdAt = talk, sourceInteractionId = note),
        )
        dao.insertPerson(PersonEntity(name = "Priya Raman", createdAt = now, updatedAt = now))
        val jordan = dao.insertPerson(PersonEntity(name = "Jordan Kim", createdAt = now, updatedAt = now))
        dao.insertAffiliation(
            AffiliationEntity(personId = jordan, organization = "Quanta Health", role = "Data scientist", lastConfirmedAt = now, createdAt = now),
        )
        dao.insertCapability(CapabilityEntity(personId = jordan, text = "Jordan Kim's team at Quanta Health hires frontend developers.", lastConfirmedAt = now, createdAt = now))
    }

    private fun copyOf(source: File): FolderRepo {
        FolderRepo.isolateGitConfig()
        val dir = Files.createTempDirectory("assistant-live").toFile()
        Git.cloneRepository().setURI(source.toURI().toString()).setDirectory(dir).call().use { git ->
            val rules = listOf(AssistantPrompt.RULES_FILE, AssistantPrompt.LIST_RULES_FILE).filter { File(source, it).isFile }
            rules.forEach { File(source, it).copyTo(File(dir, it), overwrite = true) }
            git.add().apply { rules.forEach { addFilepattern(it) } }.call()
            if (!git.status().call().isClean) {
                val who = org.eclipse.jgit.lib.PersonIdent("PC", "pc@example.com")
                git.commit().setAuthor(who).setCommitter(who).setMessage("The rules being tried").call()
            }
        }
        return FolderRepo(dir)
    }

    /** What the app does after a turn that changed the list: add new events' checklist steps. */
    private suspend fun expand(repo: FolderRepo, changes: List<AssistantChange>): List<AssistantChange> {
        if (changes.none { Reminders.UPCOMING in it.paths }) return emptyList()
        val checklists = ReminderPlan.checklists(
            repo.read { files ->
                files.file(Reminders.CHECKLISTS).listFiles { f -> f.name.endsWith(".md") }.orEmpty()
                    .associate { it.name to it.readText() }
            },
        )
        var change: AssistantChange? = null
        repo.commitEdit { read ->
            val text = read(Reminders.UPCOMING) ?: return@commitEdit null
            val (after, added) = ReminderPlan.expand(text, checklists, LocalDate.now())
            val real = added.filterNot { it.startsWith("warning:") }
            if (real.isEmpty() || after == text) return@commitEdit null
            change = AssistantChange(real.joinToString("; "), listOf(FileChange(Reminders.UPCOMING, text, after)))
            FileEdit("Reminders: " + real.joinToString("; "), mapOf(Reminders.UPCOMING to after))
        }
        return listOfNotNull(change)
    }

    private fun diff(f: FileChange): String {
        val a = RawText((f.before ?: "").toByteArray())
        val b = RawText((f.after ?: "").toByteArray())
        val edits = DiffAlgorithm.getAlgorithm(DiffAlgorithm.SupportedAlgorithm.HISTOGRAM).diff(RawTextComparator.DEFAULT, a, b)
        val out = ByteArrayOutputStream()
        DiffFormatter(out).apply { setContext(1) }.format(edits, a, b)
        return "${f.path}${if (f.before == null) " (new)" else ""}\n" + out.toString(Charsets.UTF_8.name()).trimEnd()
    }

    private companion object {
        /**
         * The notes box's messages, People's live checks (a capture of work, study, and neither; two
         * people at once; a question that changes nothing; a delete that only waits), keeping in
         * touch (2.14: follow-up ideas that change nothing, how often, putting someone off, a talk
         * that starts the count again, who is due), and messages that need both.
         */
        val DEFAULT_MESSAGES = listOf(
            "Remind me to call the bank on Monday about my new card",
            "Actually make it Tuesday",
            "Idea: an app that tells me which bus to take when it rains",
            "I met Marta Okafor today. She is a product designer at Brightline Studio, studied Spanish at Cedar Hill " +
                "Language Institute last year, and volunteers at Harbor Animal Shelter on weekends.",
            "Dana Whitfield and Priya Raman both joined Lumen Labs as advisors.",
            "Who could introduce me to seed investors?",
            "Ideas to follow up with Dana Whitfield (person 1)",
            "Keep in touch with Priya every month",
            "Priya needs a bookkeeper for her startup. Remind me on Friday to send her the name of mine.",
            "Please delete Priya Raman from my network.",
            "What do I have this Saturday?",
            "Not now for Jordan, remind me about Jordan in two weeks",
            "I had coffee with Dana today. She found a frontend job at Brightline in Seoul.",
            "Who should I reach out to this week?",
        )
    }
}
