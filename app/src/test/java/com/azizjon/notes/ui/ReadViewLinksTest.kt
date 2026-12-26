package com.azizjon.notes.ui

import com.azizjon.notes.life.LinkTarget
import com.azizjon.notes.life.NoteFiles
import com.azizjon.notes.life.RepoItem
import com.azizjon.notes.life.RepoLinks
import com.azizjon.notes.life.readingMarkdown
import com.mohamedrejeb.richeditor.model.RichTextState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** The links as the read view holds them, once the rich text library has read the note. */
class ReadViewLinksTest {
    private val href = Regex("""<a href="([^"]*)"[^>]*>(.*?)</a>""")

    private fun view(path: String, text: String, has: (String) -> Boolean) =
        RichTextState().apply { setMarkdown(RepoLinks.withLinks(path, readingMarkdown(text), has)) }

    /** Each link's words and where a tap on it leads. */
    private fun links(path: String, state: RichTextState): List<Pair<String, LinkTarget>> =
        href.findAll(state.toHtml()).map { plain(it.groupValues[2]) to RepoLinks.target(path, unescape(it.groupValues[1])) }.toList()

    private fun plain(html: String) = unescape(html.replace(Regex("<[^>]*>"), ""))

    /** The library's HTML has most signs as entities, such as `&period;`. */
    private fun unescape(html: String) = html.replace(Regex("&([a-z]+);")) { signs[it.groupValues[1]] ?: it.value }

    private val signs = mapOf(
        "period" to ".", "sol" to "/", "lowbar" to "_", "colon" to ":", "lpar" to "(", "rpar" to ")", "lt" to "<", "gt" to ">",
        "quot" to "\"", "amp" to "&", "num" to "#", "quest" to "?", "equals" to "=", "percnt" to "%", "comma" to ",", "apos" to "'",
    )

    @Test
    fun everyKindOfLinkLeadsToItsPlace() {
        val note = """# Certificates

- The form: [the form](forms/test.pdf), also written `forms/test.pdf`, downloaded
  from the portal.
- [Club](../reading/club.md#next-books) and [below](#how-to-renew).
- [Table](<forms/score table (draft).csv>), <https://example.com/bare>, https://example.com/plain.
- ![The covered form](forms/covered.png)

## How to renew
"""
        val state = view("certificates/README.md", note) { it == "certificates/forms/test.pdf" }
        assertEquals(
            listOf(
                "the form" to LinkTarget.InRepo("certificates/forms/test.pdf"),
                "forms/test.pdf" to LinkTarget.InRepo("certificates/forms/test.pdf"),
                "Club" to LinkTarget.InRepo("reading/club.md", "next-books"),
                "below" to LinkTarget.SameNote("how-to-renew"),
                "Table" to LinkTarget.InRepo("certificates/forms/score table (draft).csv"),
                "https://example.com/bare" to LinkTarget.Web("https://example.com/bare"),
                "https://example.com/plain" to LinkTarget.Web("https://example.com/plain"),
                "🖼 The covered form" to LinkTarget.InRepo("certificates/forms/covered.png"),
            ),
            links("certificates/README.md", state),
        )
    }

    @Test
    fun aHeadingIsFoundByItsLinkName() {
        val state = view("a.md", "# Club\n\nNext books, but not the heading.\n\n- item\n\n## Dana's **next** books\n\nEnd\n") { false }
        val start = headingStart(state.annotatedString, "danas-next-books")
        assertEquals("Dana's next books", state.annotatedString.text.substring(start!!, start + 17))
        assertEquals(start, headingStart(state.annotatedString, "Danas-Next-Books"))
        assertNull(headingStart(state.annotatedString, "no-such-heading"))
    }

    /**
     * Follows every link in a real repo's notes as the read view does, and prints how many lead
     * where, with each one that leads nowhere. Reads only:
     * `gradlew testDebugUnitTest --tests *ReadViewLinksTest -Plinks.census=<repo folder>`
     */
    @Test
    fun followEveryLinkOfARealRepo() {
        val folder = System.getProperty("links.census")
        assumeTrue("no -Plinks.census folder", folder != null)
        val files = NoteFiles(File(folder!!))
        val counts = sortedMapOf<String, Int>()
        val lost = ArrayList<String>()
        var slowest = 0L to ""
        for (path in files.listMarkdown().sorted()) {
            val text = files.read(path).orEmpty()
            val began = System.nanoTime()
            val state = view(path, text) { files.itemAt(it) != RepoItem.NOTHING }
            slowest = maxOf(slowest, (System.nanoTime() - began) / 1_000_000 to path, compareBy { it.first })
            for ((words, target) in links(path, state)) {
                val end = when (target) {
                    is LinkTarget.Web -> "web page"
                    is LinkTarget.Outside -> "outside"
                    is LinkTarget.SameNote -> when {
                        target.heading.isEmpty() -> "nothing"
                        headingStart(state.annotatedString, target.heading) == null -> "no such heading"
                        else -> "heading in the note"
                    }
                    is LinkTarget.InRepo -> {
                        val item = files.itemAt(target.path)
                        val heading = target.heading
                        when {
                            item != RepoItem.NOTE || heading == null -> item.name.lowercase()
                            headingStart(view(target.path, files.read(target.path).orEmpty()) { false }.annotatedString, heading) == null -> "note, no such heading"
                            else -> "note, at a heading"
                        }
                    }
                }
                counts.merge(end, 1, Int::plus)
                if (end == "nothing" || end == "outside" || "no such" in end) lost += "$path: [$words] -> $target"
            }
        }
        println("links by where they lead: $counts\nslowest note to read: ${slowest.first} ms, ${slowest.second}")
        lost.forEach { println("  leads nowhere: $it") }
    }
}
