package com.azizjon.notes.people.feedback

import com.azizjon.notes.people.ai.ActionState
import com.azizjon.notes.people.ai.PendingAction
import com.azizjon.notes.people.ai.PendingItem
import com.azizjon.notes.people.data.AiFeedbackEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponseSnapshotTest {
    @Test
    fun anAgentReplyIsFlattenedIntoSomethingReadableWithoutTheApp() {
        val reply = ReplySnapshot(
            text = "Saved the new job for Synthetic Person, and a reminder.",
            fileChanges = listOf("Added a reminder to call Synthetic Person on Fri 28 Nov (reminders/upcoming.md)"),
            saved = listOf("Saved a note on Synthetic Person", "Added a position for Synthetic Person: CTO at Northwind Labs"),
            calls = listOf("find_people {\"query\":\"Synthetic\"}", "add_note {\"person_id\":7}"),
        )

        val detail = ResponseSnapshot.detailOf(reply)

        assertEquals(AiFeedbackEntity.Stage.AGENT, ResponseSnapshot.stageOf(reply))
        assertTrue(detail.contains("Changed in the notes:\n- Added a reminder"))
        assertTrue(detail.contains("Saved:"))
        assertTrue(detail.contains("CTO at Northwind Labs"))
        // How the reply got there is the part a saved line cannot show.
        assertTrue(detail.substringAfter("Tool calls, in order:").contains("find_people"))
        assertFalse(detail.contains("Undone"))
    }

    @Test
    fun undoAndAnsweredConfirmationsAreRecorded() {
        val reply = ReplySnapshot(
            text = "Deleting is waiting for you.",
            saved = listOf("Archived Synthetic Person"),
            undone = true,
            pending = listOf(
                PendingItem(PendingAction.DeleteNote("action_1", 3, "Synthetic Person", "2026-09-01", "Met at the fair"), ActionState.KEPT),
                PendingItem(PendingAction.MergePeople("action_2", 1, "Ana Lee", 2, "Ana L."), ActionState.FAILED, "That person no longer exists"),
            ),
        )

        val detail = ResponseSnapshot.detailOf(reply)

        assertTrue(detail.contains("Undone by the user afterwards."))
        assertTrue(detail.contains("Met at the fair” [declined]"))
        assertTrue(detail.contains("[failed: That person no longer exists]"))
    }

    @Test
    fun aFailedTurnIsRecordedAsAnError() {
        val reply = ReplySnapshot(text = "The gateway timed out.", failed = true)

        assertEquals(AiFeedbackEntity.Stage.ERROR, ResponseSnapshot.stageOf(reply))
        assertEquals("", ResponseSnapshot.detailOf(reply))
    }

    @Test
    fun anAnswerKeepsItsLookupsButCountsAsAMessage() {
        val reply = ReplySnapshot(text = "Dana knows seed investors.", calls = listOf("browse_records {}"))

        assertEquals(AiFeedbackEntity.Stage.MESSAGE, ResponseSnapshot.stageOf(reply))
        assertTrue(ResponseSnapshot.detailOf(reply).contains("browse_records"))
    }

    @Test
    fun theStoredRowCarriesBothHalvesOfTheExchange() {
        val feedback = buildFeedback(
            reply = ReplySnapshot(text = "Ana works at Northwind Labs."),
            userMessage = "Where does Ana work?",
            label = AiFeedbackLabel.WRONG_RECORD_TYPE,
            note = "That was a job, not a need",
            appVersion = "0.14.0 (16)",
            now = 1_788_912_000_000L,
        )

        assertEquals(AiFeedbackLabel.WRONG_RECORD_TYPE.id, feedback.label)
        assertEquals("Where does Ana work?", feedback.userMessage)
        assertEquals("Ana works at Northwind Labs.", feedback.assistantMessage)
        assertEquals(AiFeedbackEntity.Stage.MESSAGE, feedback.stage)
        assertEquals("0.14.0 (16)", feedback.appVersion)
    }
}
