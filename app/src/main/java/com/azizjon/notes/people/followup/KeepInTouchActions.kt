package com.azizjon.notes.people.followup

import com.azizjon.notes.assistant.AssistantComposer
import com.azizjon.notes.people.data.NetworkRepository
import com.azizjon.notes.people.data.PersonEntity
import java.time.LocalDate

/**
 * What a keep-in-touch reminder's buttons do, on Today and on the People tab alike. Each change is a
 * commit of that person's file (through [repository]) and says what it did, with a way to take it
 * back for the snackbar's Undo.
 */
class KeepInTouchActions(
    private val repository: NetworkRepository,
    private val composer: AssistantComposer,
    private val today: () -> LocalDate = LocalDate::now,
) {
    class Outcome(val text: String, val undo: suspend () -> Unit)

    /** Done: the user reached out, so the count starts again from today. */
    suspend fun done(person: PersonEntity): Outcome {
        val done = repository.reachedOut(person.id)
        return Outcome("Saved: you reached out to ${person.name}.") { repository.undoReachedOut(person.id, done) }
    }

    /** Later: off the reminders for [KeepInTouch.LATER_DAYS] days. */
    suspend fun later(person: PersonEntity): Outcome {
        val until = today().plusDays(KeepInTouch.LATER_DAYS)
        val before = repository.putOff(person.id, until.toString())
        return Outcome("${person.name} comes back on ${KeepInTouch.date(until)}.") { repository.putOff(person.id, before.snoozedUntil) }
    }

    /** How often, from the person page's choices: the default is saved as no choice, so it follows the default. */
    suspend fun setEvery(person: PersonEntity, days: Int): Outcome {
        val before = repository.setKeepInTouch(person.id, days.takeUnless { it == KeepInTouch.DEFAULT_DAYS })
        val text = if (days == 0) "No more reminders about ${person.name}." else "Keep in touch with ${person.name} ${KeepInTouch.rhythm(days)}."
        return Outcome(text) { repository.setKeepInTouch(person.id, before.keepInTouchDays) }
    }

    /** Ideas: asks the assistant on Today what the user could follow up about, and shows Today. */
    fun ideas(person: PersonEntity) = composer.requestSend(KeepInTouch.ideasRequest(person))
}
