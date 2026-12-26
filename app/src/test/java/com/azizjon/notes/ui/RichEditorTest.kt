package com.azizjon.notes.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.mohamedrejeb.richeditor.model.RichTextState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

/**
 * Typing in the rich editor, sent to its state as the text field sends it: what the writer did not touch
 * stays as it was, since the note is saved from there. Run it after every update of the library.
 */
class RichEditorTest {
    /** The library's own, internal entry for each change of its text field; its full name differs by version. */
    private val onTextFieldValueChange = RichTextState::class.java.methods.single {
        it.name.startsWith("onTextFieldValueChange\$") && it.parameterTypes.contentEquals(arrayOf(TextFieldValue::class.java))
    }

    private fun RichTextState.field(text: String, cursor: Int, composing: TextRange? = null) {
        onTextFieldValueChange.invoke(this, TextFieldValue(text, TextRange(cursor), composing))
    }

    private val RichTextState.text get() = annotatedString.text

    private fun edit(markdown: String, act: RichTextState.() -> Unit): String =
        RichTextState().apply { setMarkdown(markdown) }.apply(act).toMarkdown()

    private fun RichTextState.cursorAfter(words: String) {
        selection = TextRange(text.indexOf(words) + words.length)
    }

    private fun RichTextState.type(letters: String) = letters.forEach { letter ->
        val at = selection.min
        field(text.replaceRange(at, selection.max, letter.toString()), at + 1)
    }

    private fun RichTextState.backspace() {
        val from = if (selection.collapsed) selection.min - 1 else selection.min
        field(text.removeRange(from, selection.max), from)
    }

    private fun numbered(items: List<String>) = items.mapIndexed { i, item -> "${i + 1}. $item" }.joinToString("\n")

    private fun items(count: Int) = (1..count).map { "item $it" }

    @Test
    fun leavingAListKeepsTheParagraphBelow() {
        assertEquals("- one\n- two\n\nnew\nAfter", edit("- one\n- two\n\nAfter") { cursorAfter("two"); type("\n\nnew") })
        assertEquals("1. one\n2. two\n\nnew\nAfter", edit("1. one\n2. two\n\nAfter") { cursorAfter("two"); type("\n\nnew") })
    }

    @Test
    fun aListGrowsAndShrinksPastTenItems() {
        assertEquals(
            numbered(items(10) + listOf("eleven", "twelve", "thirteen", "fourteen")),
            edit(numbered(items(10))) { cursorAfter("item 10"); type("\neleven\ntwelve\nthirteen\nfourteen") },
        )
        assertEquals(
            numbered(listOf("item 1", "new") + items(12).drop(1)),
            edit(numbered(items(12))) { cursorAfter("1. item 1"); type("\nnew") },
        )
        assertEquals(
            numbered(items(12) - "item 3"),
            edit(numbered(items(12))) { selection = TextRange(text.indexOf("3. item 3"), text.indexOf("4. item 4")); backspace() },
        )
        assertEquals(
            numbered(items(12)),
            edit(items(12).joinToString("\n")) { selection = TextRange(0, text.length); toggleOrderedList() },
        )
    }

    @Test
    fun eachEditChangesOnlyWhatWasTyped() {
        val notes = listOf(
            "Shopping\n\n${numbered(items(14))}\n\nThe end of it",
            "Intro line\n\n- one\n- two with **bold** words\n- three\n    - inner one\n    - inner two\n\nAfter the list",
            "## Heading here\n\nSome **bold** and *slanted* words, and [a link](https://example.com) inside.\n\nLast line",
            "First line\n\nSecond line with more words\n\nThird line",
        )
        for ((i, note) in notes.withIndex()) {
            val random = Random(i.toLong())
            var state = RichTextState().apply { setMarkdown(note) }
            repeat(400) { step ->
                if (step % 20 == 0) state = RichTextState().apply { setMarkdown(note) }
                val before = state.text
                // The words of one paragraph: not its number or bullet, and not the sign that ends it.
                val (from, to) = state.annotatedString.paragraphStyles.map { p ->
                    val mark = listMark.find(before.substring(p.start, p.end))?.value.orEmpty()
                    p.start + mark.length to (if (p.end == before.length) p.end else p.end - 1)
                }.filter { it.second > it.first }.let { it[random.nextInt(it.size)] }
                val at = from + random.nextInt(to - from + 1)
                state.selection = TextRange(at)
                val what: String
                when (random.nextInt(4)) {
                    0 -> {
                        what = "a letter at $at"
                        val after = before.replaceRange(at, at, "q")
                        state.field(after, at + 1, TextRange(at, at + 1).takeIf { random.nextBoolean() })
                        assertEquals("note $i, step $step, $what", after, state.text)
                    }
                    1 -> {
                        if (at == from) return@repeat
                        what = "Backspace at $at"
                        val after = before.removeRange(at - 1, at)
                        state.field(after, at - 1)
                        assertEquals("note $i, step $step, $what", after, state.text)
                    }
                    2 -> {
                        // The keyboard puts a suggestion in place of the word at the cursor.
                        val start = (at downTo from).first { it == from || !before[it - 1].isLetter() }
                        val end = (at..to).first { it == to || !before[it].isLetter() }
                        if (end - start < 2) return@repeat
                        what = "another word for ${before.substring(start, end)}"
                        val after = before.replaceRange(start, end, "suggestion")
                        state.selection = TextRange(end)
                        state.field(after, start + 10, TextRange(start, start + 10).takeIf { random.nextBoolean() })
                        assertEquals("note $i, step $step, $what", after, state.text)
                    }
                    else -> {
                        what = "Enter at $at"
                        val words = words(state)
                        state.field(before.replaceRange(at, at, "\n"), at + 1)
                        assertEquals("note $i, step $step, $what", words, words(state))
                    }
                }
                assertEquals("note $i, step $step, $what: the saved words", words(state), savedWords(state))
            }
        }
    }

    /** The clipboard itself is RichEditorCutTest's, on a device. */
    @Test
    fun aCutHasTheWordsThatWereSelected() {
        val note = "alpha **bravo** charlie delta\n\n- one\n- two\n- three\n\nThe end"
        // The words as the screen shows them, and as a copy of them gives them.
        val cuts = listOf("bravo" to "bravo", "charlie delta" to "charlie delta", "two • three" to "• two\n• three", "The end" to "The end")
        for ((shown, copied) in cuts) {
            val state = RichTextState().apply { setMarkdown(note) }
            val at = state.text.indexOf(shown)
            state.selection = TextRange(at, at + shown.length)
            val selected = SelectedWords(state).apply { keep(state.annotatedString, state.selection) }
            assertNull("the words are still there: a copy", selected.wordsIfCut())
            state.field(state.text.removeRange(at, at + shown.length), at)
            assertEquals(copied, selected.wordsIfCut()?.text)
            if (shown == "bravo") assertEquals("<p><b>bravo</b></p>", selected.wordsIfCut()?.html)
        }
    }

    /** The letters and digits on the screen, without the numbers of the lists. */
    private fun words(state: RichTextState): String = state.annotatedString.paragraphStyles.joinToString("") { p ->
        state.text.substring(p.start, p.end).replace(listMark, "")
    }.filter(Char::isLetterOrDigit)

    /** The same of the Markdown that the note is saved as. */
    private fun savedWords(state: RichTextState): String = state.toMarkdown().split('\n').joinToString("") { line ->
        line.replace(savedListMark, "").replace("<br>", "").replace("](https://example.com)", "")
    }.filter(Char::isLetterOrDigit)

    private val listMark = Regex("""^\s*(?:[•◦▪]|\d+\.|[ivx]+\.) """)
    private val savedListMark = Regex("""^\s*(?:-|\d+\.) """)
}
