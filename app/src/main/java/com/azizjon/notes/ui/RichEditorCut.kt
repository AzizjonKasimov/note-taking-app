package com.azizjon.notes.ui

import android.content.ClipData
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import com.mohamedrejeb.richeditor.model.RichTextState

/**
 * Puts the right words on the clipboard when they are cut in [editor], the rich text editor of [state].
 *
 * A text field takes the words out first and sets the clipboard after that. The rich text library does
 * not use the words it is given then: it reads them from the note once more, at their old place, where
 * by now other words stand, or none (its issue 805, fixed in its 1.3.0: this can go with that version).
 * So the words are kept from when they are selected. A copy leaves the note as it is, and what the
 * library reads is right.
 */
@Composable
internal fun RichEditorCut(state: RichTextState, editor: @Composable () -> Unit) {
    val system = LocalClipboard.current
    val clipboard = remember(state, system) { CutClipboard(SelectedWords(state), system) }
    // Read here so that each change of them is kept in the same step in which the text field learns of
    // it: there is no moment in which the field could cut words that are not kept yet.
    val note = state.annotatedString
    val selection = state.selection
    SideEffect { clipboard.selected.keep(note, selection) }
    CompositionLocalProvider(LocalClipboard provides clipboard, content = editor)
}

private class CutClipboard(val selected: SelectedWords, private val system: Clipboard) : Clipboard by system {
    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val cut = selected.wordsIfCut()
        system.setClipEntry(if (cut == null) clipEntry else ClipEntry(ClipData.newHtmlText("rich text", cut.text, cut.html)))
    }
}

/** The words last selected in the editor of [state], as the library puts them on the clipboard for a copy. */
internal class SelectedWords(private val state: RichTextState) {
    class Words(val note: AnnotatedString, val selection: TextRange, val text: String, val html: String)

    private var words: Words? = null

    fun keep(note: AnnotatedString, selection: TextRange) {
        if (selection.collapsed || words?.let { it.selection == selection && it.note == note } == true) return
        words = Words(note, selection, state.toText(selection), state.toHtml(selection))
    }

    /** The words, when they are no longer in the note as it was when they were selected; null for a copy. */
    fun wordsIfCut(): Words? = words?.takeIf { it.note.text != state.annotatedString.text }
}
