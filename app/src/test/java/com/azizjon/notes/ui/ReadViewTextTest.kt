package com.azizjon.notes.ui

import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.life.RepoItem
import com.azizjon.notes.life.RepoLinks
import com.azizjon.notes.life.readingMarkdown
import com.mohamedrejeb.richeditor.model.RichTextState
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** The words and numbers as the read view shows them, once the rich text library has read the note. */
class ReadViewTextTest {
    private fun view(path: String, text: String, has: (String) -> Boolean = { false }) =
        RichTextState().apply { setMarkdown(RepoLinks.withLinks(path, readingMarkdown(text), has)) }

    private fun lines(text: String): List<String> = view("a.md", text).annotatedString.let { shown ->
        shown.paragraphStyles.map { shown.text.substring(it.start, it.end).trim() }.filter { it.isNotEmpty() }
    }

    @Test
    fun aLongListKeepsItsWords() {
        val words = listOf("apple", "bread", "carrot", "dates", "eggs", "flour", "grapes", "honey", "icing", "jam", "kiwi", "lemon", "mango", "nuts")
        val list = words.mapIndexed { i, word -> "${i + 1}. $word" }
        assertEquals(list + "The end.", lines(list.joinToString("\n") + "\n\nThe end."))
        // Markdown counts by itself when every item is written as 1.
        assertEquals(list, lines(words.joinToString("\n") { "1. $it" }))
    }

    @Test
    fun aListInsideAnItemKeepsItsWords() {
        assertEquals(
            listOf("1. fruit", "i. apple", "ii. pear", "iii. plum", "iv. fig", "2. bread"),
            lines("1. fruit\n   1. apple\n   2. pear\n   3. plum\n   4. fig\n2. bread"),
        )
    }

    @Test
    fun aListKeepsTheNumbersOfTheFile() {
        assertEquals(listOf("5. five", "6. six"), lines("5. five\n6. six"))
        assertEquals(
            listOf("1. one", "more about one", "2. two", "3. three"),
            lines("1. one\n\n   more about one\n\n2. two\n3. three"),
        )
    }

    @Test
    fun aToDoLineShowsWhetherItIsDone() {
        assertEquals(
            listOf("• ☐ call the club", "• ☑ buy tea", "• ⊟ bake a cake", "• a plain item"),
            lines("- [ ] call the club\n- [x] buy tea\n- [-] bake a cake\n- a plain item"),
        )
    }

    @Test
    fun wordsBetweenTildesStay() {
        assertEquals(listOf("Reached ~5 a day, then settled at~ 3 a day."), lines("Reached **~5 a day, then settled at ~3 a day**."))
    }

    /**
     * Compares every note of a real repo with what the read view shows of it, words, top-level list
     * numbers, and the marks of to-do lines, and prints each one that differs. Reads only:
     * `gradlew testDebugUnitTest --tests *ReadViewTextTest -Plinks.census=<repo folder>`
     */
    @Test
    fun everyWordOfARealRepo() {
        val folder = System.getProperty("links.census")
        assumeTrue("no -Plinks.census folder", folder != null)
        val files = NoteFiles(File(folder!!))
        val notes = files.listMarkdown().sorted()
        var toDos = 0
        val differ = notes.mapNotNull { path ->
            val text = files.read(path).orEmpty()
            val state = view(path, text) { files.itemAt(it) != RepoItem.NOTHING }
            val marks = marks(text)
            val boxes = state.annotatedString.text.filter { it in "☐☑⊟" }
            toDos += marks.length
            if (marks != boxes) return@mapNotNull "$path: to-do lines [$marks] shown [$boxes]"
            val written = written(RepoLinks.withLinks(path, readingMarkdown(text)) { files.itemAt(it) != RepoItem.NOTHING })
            val shown = shown(state)
            if (written == shown) return@mapNotNull null
            val at = maxOf(0, written.commonPrefixWith(shown).length - 15)
            "$path: written [${written.drop(at).take(60)}] shown [${shown.drop(at).take(60)}]"
        }
        println("${notes.size} notes read, with $toDos to-do lines; the read view shows other words, numbers, or marks in ${differ.size}")
        differ.forEach { println("  $it") }
    }

    /** The boxes that the to-do lines of [note] should show, in their order. */
    private fun marks(note: String): String {
        var inFence = false
        return note.lines().mapNotNull { line ->
            if (fence.containsMatchIn(line)) inFence = !inFence
            toDo.find(line)?.takeUnless { inFence }?.let { mapOf(" " to "☐", "-" to "⊟")[it.groupValues[1]] ?: "☑" }
        }.joinToString("")
    }

    /** The letters and digits of a note's Markdown that a reader should see. */
    private fun written(markdown: String): String {
        var inFence = false
        // Markdown hides comments and tags, but not in code.
        return markdown.replace(codeOrComment) { if (it.value.startsWith("<!--")) "" else it.value }.split('\n').joinToString("") { line ->
            if (fence.containsMatchIn(line)) {
                inFence = !inFence
                ""
            } else if (inFence) {
                line
            } else {
                val item = listItem.find(line)
                // The library numbers a list inside another one as i, ii, iii.
                val number = item?.groupValues?.get(2).takeIf { item != null && item.groupValues[1].length < 2 }.orEmpty()
                val words = line.removePrefix(item?.value.orEmpty()).replace(linkTarget, "]")
                number + words.replace(codeOrTag) { if (it.value.startsWith("`")) it.value else "" }
            }
        }.filter(Char::isLetterOrDigit)
    }

    private fun shown(state: RichTextState): String = state.annotatedString.paragraphStyles.joinToString("") { p ->
        val line = state.annotatedString.text.substring(p.start, p.end)
        // Only list items stand further in than the text around them.
        if ((p.item.textIndent?.restLine?.value ?: 0f) > 0f) line.replace(innerNumber, "") else line
    }.filter(Char::isLetterOrDigit)

    private val codeOrComment = Regex("""(?m)^\s*```[\s\S]*?^\s*```|`[^`\n]*`|<!--[\s\S]*?-->""")
    private val codeOrTag = Regex("""`[^`]*`|</?[a-zA-Z][^>]*>""")
    private val fence = Regex("""^\s*(```|~~~)""")
    private val listItem = Regex("""^(\s*)(?:[-*+]|(\d{1,9})[.)])\s+""")
    private val toDo = Regex("""^[\s>]*(?:[-*+]|\d{1,9}[.)])\s+\[([ xX-])]\s""")
    private val linkTarget = Regex("""]\([^()\s]*(?:\([^()\s]*\)[^()\s]*)*(?:\s+"[^"]*")?\)""")
    private val innerNumber = Regex("""^\s*[a-z]+\. """)
}
