package com.azizjon.notes.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mohamedrejeb.richeditor.model.RichTextState
import com.mohamedrejeb.richeditor.ui.BasicRichTextEditor
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cut, Copy, and Paste of the rich editor's own text field. `RichEditorCut` stands between the text field,
 * the library, and the clipboard, so run this after an update of the library or of Compose.
 */
@RunWith(AndroidJUnit4::class)
class RichEditorCutTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * Stands in for Android's own clipboard: an emulator shares that one with the computer it runs on, where
     * the test would replace what the user has copied, and which hands it back without its formatting.
     */
    private val clipboard = object : Clipboard {
        var entry: ClipEntry? = null
        val item: ClipData.Item get() = compose.runOnIdle { entry!!.clipData.getItemAt(0) }

        override suspend fun getClipEntry(): ClipEntry? = entry
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            entry = clipEntry
        }

        override val nativeClipboard: ClipboardManager
            get() = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(ClipboardManager::class.java)
    }
    private var state by mutableStateOf(RichTextState())
    private val field get() = compose.onNode(hasSetTextAction())

    @Before
    fun showTheEditor() = compose.setContent {
        CompositionLocalProvider(LocalClipboard provides clipboard) {
            key(state) {
                MarkdownShortcuts(state)
                RichEditorCut(state) { BasicRichTextEditor(state) }
            }
        }
    }

    /** Selects [words] of a new note with the text [markdown]; the note as it is shown. */
    private fun select(markdown: String, words: String): String {
        val shown = compose.runOnIdle {
            RichTextState().apply { setMarkdown(markdown) }.also { state = it }.annotatedString.text
        }
        val at = shown.indexOf(words)
        field.performTextInputSelection(TextRange(at, at + words.length))
        return shown
    }

    @Test
    fun whatIsCutCanBePasted() {
        val note = "alpha **bravo** charlie delta\n\n- one\n- two\n- three\n\nThe end"
        val cuts = listOf("bravo" to "bravo", "alpha bravo" to "alpha bravo", "two • three" to "• two\n• three", "The end" to "The end")
        for ((words, copied) in cuts) {
            val shown = select(note, words)
            field.performSemanticsAction(SemanticsActions.CutText)
            assertEquals(copied, clipboard.item.text.toString())
            compose.runOnIdle { assertEquals(shown.length - words.length, state.annotatedString.text.length) }
            field.performSemanticsAction(SemanticsActions.PasteText)
            compose.runOnIdle { assertEquals(note, state.toMarkdown()) }
        }
    }

    /** Smart paste looks at every paste, and must see that the library has done this one. */
    @Test
    fun anItemMovesWithItsFormatting() {
        select("For the trip\n\n- tent\n- a **big** lamp\n- rope", "• a big lamp ")
        field.performSemanticsAction(SemanticsActions.CutText)
        field.performTextInputSelection(TextRange("For the trip".length))
        field.performTextInput("\n")
        field.performSemanticsAction(SemanticsActions.PasteText)
        compose.runOnIdle {
            assertEquals("For the trip\n\n- a **big** lamp\n\n- tent\n- rope", state.toMarkdown())
        }
    }

    @Test
    fun aCopyLeavesTheNoteAlone() {
        val note = "alpha **bravo** charlie"
        select(note, "bravo")
        field.performSemanticsAction(SemanticsActions.CopyText)
        assertEquals("bravo", clipboard.item.text.toString())
        assertEquals("<p><b>bravo</b></p>", clipboard.item.htmlText)
        compose.runOnIdle { assertEquals(note, state.toMarkdown()) }
    }
}
