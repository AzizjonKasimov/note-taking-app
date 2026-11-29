package com.azizjon.notes.people.feedback

import com.azizjon.notes.people.ai.ActionState
import com.azizjon.notes.people.ai.PendingItem
import com.azizjon.notes.people.data.AiFeedbackEntity

/**
 * One assistant reply as a report keeps it: what it said, and everything it did. Since Notes 2.6
 * the reply is the one assistant's in the Today box, so it can have changed the notes repo's files
 * ([fileChanges]) as well as people's records ([saved]).
 */
data class ReplySnapshot(
    val text: String,
    val failed: Boolean = false,
    val fileChanges: List<String> = emptyList(),
    val saved: List<String> = emptyList(),
    val undone: Boolean = false,
    val undoError: String? = null,
    val pending: List<PendingItem> = emptyList(),
    val calls: List<String> = emptyList(),
)

/**
 * Flattens an assistant response into the plain text a report stores.
 *
 * A report has to stand on its own. The card under a reply is live Compose state that is gone once
 * the app restarts, so the moment the user reports it, everything worth analysing is copied out as
 * text. Reading it later needs no app, no database, and no conversation.
 *
 * Contact values never make it out: people's tool calls are recorded with any contact argument
 * replaced before they reach the card, because a report is meant to be shareable and a phone number
 * is not a fault description.
 */
object ResponseSnapshot {
    /** Which kind of reply it was, for grouping in the report. */
    fun stageOf(reply: ReplySnapshot): String = when {
        reply.failed -> AiFeedbackEntity.Stage.ERROR
        reply.fileChanges.isNotEmpty() || reply.saved.isNotEmpty() || reply.pending.isNotEmpty() -> AiFeedbackEntity.Stage.AGENT
        else -> AiFeedbackEntity.Stage.MESSAGE
    }

    /**
     * Everything the reply did, with the people tool calls that did it.
     *
     * The calls are the point: a note filed on the wrong person shows up as the find_people query
     * that matched the wrong name, which the saved lines alone would never reveal.
     */
    fun detailOf(reply: ReplySnapshot): String = buildString {
        section("Changed in the notes", reply.fileChanges)
        section("Saved", reply.saved)
        if (reply.undone) appendLine("Undone by the user afterwards.")
        reply.undoError?.let { appendLine("Undo was refused: $it") }
        section(
            "Waiting for confirmation",
            reply.pending.map { item ->
                val state = when (item.state) {
                    ActionState.PENDING, ActionState.WORKING -> "not answered"
                    ActionState.DONE -> "confirmed"
                    ActionState.KEPT -> "declined"
                    ActionState.FAILED -> "failed: ${item.outcome}"
                }
                "${item.action.description} [$state]"
            },
        )
        section("Tool calls, in order", reply.calls)
    }.trim()

    /** Skips a heading entirely when nothing under it happened. */
    private fun StringBuilder.section(title: String, values: List<String>) {
        if (values.isEmpty()) return
        appendLine()
        appendLine("$title:")
        values.forEach { appendLine("- $it") }
    }
}

/** Builds the row stored when the user reports [reply] as wrong. */
fun buildFeedback(
    reply: ReplySnapshot,
    userMessage: String,
    label: AiFeedbackLabel,
    note: String,
    appVersion: String,
    now: Long = System.currentTimeMillis(),
): AiFeedbackEntity = AiFeedbackEntity(
    stage = ResponseSnapshot.stageOf(reply),
    label = label.id,
    note = note,
    userMessage = userMessage,
    assistantMessage = reply.text,
    assistantDetail = ResponseSnapshot.detailOf(reply),
    appVersion = appVersion,
    createdAt = now,
)
