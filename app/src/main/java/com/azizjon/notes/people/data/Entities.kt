package com.azizjon.notes.people.data

data class PersonEntity(
    val id: Long = 0,
    val name: String,
    val location: String = "",
    val contact: String = "",
    val relationship: String = "",
    val tags: String = "",
    val notes: String = "",
    val isSelf: Boolean = false,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    /** Other names, one per line: see [PersonNames]. */
    val aliases: String = "",
    /** The other names that used to be the main name, one per line: see [PersonNames.withNames]. */
    val formerAliases: String = "",
    /**
     * How often the user wants to be reminded to keep in touch, in days: null for everyone's
     * default ([com.azizjon.notes.people.followup.KeepInTouch.DEFAULT_DAYS]), 0 for never.
     */
    val keepInTouchDays: Int? = null,
    /** A day as YYYY-MM-DD before which no keep-in-touch reminder names them ("Later"), or empty. */
    val snoozedUntil: String = "",
) {
    val otherNames: List<String> get() = PersonNames.split(aliases)
    val formerNames: List<String> get() = PersonNames.split(formerAliases)
}

data class InteractionEntity(
    val id: Long = 0,
    val personId: Long,
    val note: String,
    val occurredAt: Long,
    val createdAt: Long,
    val origin: String = ORIGIN_MANUAL,
) {
    companion object {
        const val ORIGIN_MANUAL = "manual"

        /** Saved by the review-card flow in versions before the assistant became an agent. */
        const val ORIGIN_AI_REVIEWED = "ai_reviewed"

        /** Saved by the assistant directly, undoable from the reply that saved it. */
        const val ORIGIN_ASSISTANT = "assistant"

        /**
         * Saved by the assistant from a web lookup the user asked for, ending
         * with the pages it came from. What a page says about someone is less
         * certain than what the user was told, so it is labelled apart.
         */
        const val ORIGIN_WEB = "web"

        val ORIGINS = setOf(ORIGIN_MANUAL, ORIGIN_AI_REVIEWED, ORIGIN_ASSISTANT, ORIGIN_WEB)
    }
}

data class NeedEntity(
    val id: Long = 0,
    val personId: Long,
    val text: String,
    val status: String = "active",
    val lastConfirmedAt: Long,
    val createdAt: Long,
    val sourceInteractionId: Long? = null,
    /**
     * When the user marked that they helped with this, or null while they have
     * not. Kept apart from [status]: an introduction or a pointer helps without
     * solving anything, so a need can be helped with and still open.
     */
    val helpedAt: Long? = null,
) {
    companion object {
        const val STATUS_ACTIVE = "active"
        const val STATUS_CLOSED = "closed"
    }
}

data class CapabilityEntity(
    val id: Long = 0,
    val personId: Long,
    val text: String,
    val lastConfirmedAt: Long,
    val createdAt: Long,
    val active: Boolean = true,
    val sourceInteractionId: Long? = null,
)

/**
 * One organization a person belongs to, with the role they hold there.
 *
 * People commonly hold more than one position at once - a founder who is also a
 * CTO elsewhere, an advisor with a day job - so this is a list rather than a
 * pair of fields on the person. [current] separates a position someone still
 * holds from one they have left, which keeps history without implying it is
 * still true.
 */
data class AffiliationEntity(
    val id: Long = 0,
    val personId: Long,
    val organization: String = "",
    val role: String = "",
    val current: Boolean = true,
    val lastConfirmedAt: Long,
    val createdAt: Long,
    val sourceInteractionId: Long? = null,
    /** [KIND_WORK] or [KIND_EDUCATION]. Studying somewhere is not a job. */
    val kind: String = KIND_WORK,
) {
    /** "Role at Organization", collapsing gracefully when only one is known. */
    val label: String
        get() = when {
            organization.isBlank() -> role
            role.isBlank() -> organization
            else -> "$role at $organization"
        }

    val isEducation: Boolean get() = kind == KIND_EDUCATION

    companion object {
        const val KIND_WORK = "work"
        const val KIND_EDUCATION = "education"
    }
}

/**
 * A stated fact about a person that is not a need, a capability, or a position.
 *
 * Without this, anything that did not fit those three shapes survived only
 * inside the verbatim interaction text - findable, but not something the user
 * could see on the person, correct, re-date, or have cited on its own. Keep it
 * deliberately plain: one sentence of stored fact, dated, with provenance.
 */
data class FactEntity(
    val id: Long = 0,
    val personId: Long,
    val text: String,
    val lastConfirmedAt: Long,
    val createdAt: Long,
    val sourceInteractionId: Long? = null,
)

/**
 * One assistant response the user marked as wrong, kept for later analysis.
 *
 * The chat thread is memory-only and a reply's card disappears when a new chat
 * starts, so a report has to copy the response into itself rather than point
 * at it. That makes each row self-contained: it can be
 * read and acted on long after the conversation is gone.
 *
 * This is diagnostic data about the assistant rather than a network record, so
 * it carries no foreign keys and survives the records it describes being
 * corrected or deleted. It travels in the encrypted backup with everything
 * else, which is how a report reaches the machine where the fault gets fixed.
 */
data class AiFeedbackEntity(
    val id: Long = 0,
    /** Which assistant step produced the response. See [Stage]. */
    val stage: String,
    /** The fault the user picked. Matches an `AiFeedbackLabel` id. */
    val label: String,
    /** The user's own description of what went wrong. Optional. */
    val note: String = "",
    /** The message that produced the response. */
    val userMessage: String,
    /** What the assistant said in the thread. */
    val assistantMessage: String,
    /** The card rendered under the message, flattened to readable text. */
    val assistantDetail: String = "",
    /** App version at the time, so a fixed fault is not re-investigated. */
    val appVersion: String,
    val createdAt: Long,
) {
    object Stage {
        /** A reply from the agent, with whatever it saved or queued for confirmation. */
        const val AGENT = "agent"
        const val MESSAGE = "message"
        const val ERROR = "error"

        // Written by versions before the agent, and still found in older reports.
        const val PROPOSAL = "proposal"
        const val SEARCH = "search"
        const val TARGET_CHOICE = "target_choice"
        const val MOVE = "move"
    }
}
