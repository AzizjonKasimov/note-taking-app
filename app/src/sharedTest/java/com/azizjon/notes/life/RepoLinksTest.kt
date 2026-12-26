package com.azizjon.notes.life

import org.junit.Assert.assertEquals
import org.junit.Test

/** Runs on a device too (`am instrument -e class`), since Android's regex engine differs from the PC's. */
class RepoLinksTest {
    private val note = "certificates/README.md"

    private fun inRepo(path: String, heading: String? = null) = LinkTarget.InRepo(path, heading)

    @Test
    fun aPathLeadsFromTheNotesFolderOrFromTheTop() {
        assertEquals(inRepo("certificates/forms/test.pdf"), RepoLinks.target(note, "forms/test.pdf"))
        assertEquals(inRepo("certificates/forms/test.pdf"), RepoLinks.target(note, "./forms//test.pdf"))
        assertEquals(inRepo("reading/club.md"), RepoLinks.target(note, "../reading/club.md"))
        assertEquals(inRepo("reading/club.md"), RepoLinks.target(note, "/reading/club.md"))
        assertEquals(inRepo("certificates/forms"), RepoLinks.target(note, "forms/"))
        assertEquals(inRepo(""), RepoLinks.target(note, "../"))
        assertEquals(inRepo("plans/a.md"), RepoLinks.target("README.md", "plans/a.md"))
        assertEquals(LinkTarget.Outside, RepoLinks.target(note, "../../other/a.md"))
        assertEquals(LinkTarget.Outside, RepoLinks.target("README.md", "../a.md"))
    }

    @Test
    fun spacesBracketsAndOtherScriptsAreReadBack() {
        val table = inRepo("certificates/forms/score table (draft).csv")
        assertEquals(table, RepoLinks.target(note, "forms/score%20table%20%28draft%29.csv"))
        assertEquals(table, RepoLinks.target(note, "<forms/score table (draft).csv>"))
        assertEquals(inRepo("certificates/시험.pdf"), RepoLinks.target(note, "시험.pdf"))
        assertEquals(inRepo("certificates/시험.pdf"), RepoLinks.target(note, "%EC%8B%9C%ED%97%98.pdf"))
        assertEquals(inRepo("certificates/100% sure.md"), RepoLinks.target(note, "100% sure.md"))
    }

    @Test
    fun headingsAndWebAddresses() {
        assertEquals(LinkTarget.SameNote("how-to-renew"), RepoLinks.target(note, "#how-to-renew"))
        assertEquals(inRepo("reading/club.md", "next-books"), RepoLinks.target(note, "../reading/club.md#next-books"))
        assertEquals(inRepo("reading/club.md"), RepoLinks.target(note, "../reading/club.md?plain=1"))
        for (url in listOf("https://example.com/a_(b)?c=1#d", "http://example.com", "mailto:me@example.com", "tel:+100")) {
            assertEquals(LinkTarget.Web(url), RepoLinks.target(note, url))
        }
        assertEquals(LinkTarget.Web("https://www.example.com"), RepoLinks.target(note, "www.example.com"))
        assertEquals(LinkTarget.Web("https://example.com/a"), RepoLinks.target(note, "//example.com/a"))
        assertEquals("danas-next-steps", RepoLinks.slug("Dana's next steps "))
        assertEquals("1-before-2-pm--after", RepoLinks.slug("1. Before 2 PM: & after"))
    }

    private val repo = setOf(
        "certificates/forms", "certificates/forms/test.pdf", "certificates/plan.md", "certificates/forms/score table (draft).csv",
        "reading", "reading/club.md", "README.md", "ideas", "certificates/50% off #1?.md",
    )

    private fun linked(markdown: String) = RepoLinks.withLinks(note, markdown) { it in repo }

    @Test
    fun aPathInCodeMarksBecomesALinkWhenTheRepoHoldsIt() {
        assertEquals(
            "The form: [forms/test.pdf](/certificates/forms/test.pdf), from the portal.",
            linked("The form: `forms/test.pdf`, from the portal."),
        )
        assertEquals("[../reading/club.md](/reading/club.md)", linked("`../reading/club.md`"))
        assertEquals("[reading/club.md](/reading/club.md)", linked("`reading/club.md`"))
        assertEquals("[plan.md](/certificates/plan.md)", linked("`plan.md`"))
        assertEquals("[forms/](/certificates/forms) and [reading/](/reading)", linked("`forms/` and `reading/`"))
        assertEquals("[forms/score table (draft).csv](/certificates/forms/score%20table%20%28draft%29.csv)", linked("`forms/score table (draft).csv`"))
    }

    @Test
    fun otherCodeStaysCode() {
        for (code in listOf(
            "`git status`", "`forms/lost.pdf`", "`forms`", "`ideas`", "`2.17`", "`..`", "`../`", "`README.md`", "`https://example.com/a`",
            "`a[0].md`", "``forms/test.pdf`", "`E:\\files\\test.pdf`",
        )) {
            assertEquals(code, linked(code))
        }
        val block = "```\n`forms/test.pdf`\n```"
        assertEquals("$block\n[plan.md](/certificates/plan.md)", linked("$block\n`plan.md`"))
    }

    @Test
    fun linksStayAndLostOnesAreWrittenOut() {
        val links = "[the form](forms/test.pdf), [`plan.md`](plan.md), [a [b] c](<x y.md> \"Title\") and https://example.com/a"
        assertEquals(links, linked(links))
        assertEquals("See [https://example.com/a_(b)](https://example.com/a_%28b%29).", linked("See <https://example.com/a_(b)>."))
        assertEquals("[me@example.com](mailto:me@example.com)", linked("<mailto:me@example.com>"))
        assertEquals("[🖼 The form](forms/test.png)", linked("![The form](forms/test.png)"))
        assertEquals("[🖼 test one.png](<forms/test one.png>)", linked("![](<forms/test one.png>)"))
        assertEquals("<!-- a note --> <b>bold</b> 1 < 2 > 1", linked("<!-- a note --> <b>bold</b> 1 < 2 > 1"))
    }

    /** What [RepoLinks.withLinks] writes, [RepoLinks.target] must read back as the same file. */
    @Test
    fun aWrittenLinkLeadsToItsFile() {
        for (path in repo.filter { it.startsWith("certificates/") }) {
            val link = Regex("""\]\((.*)\)$""").find(linked("`${path.removePrefix("certificates/")}${if ('.' in path) "" else "/"}`"))
            assertEquals(inRepo(path), RepoLinks.target("elsewhere/deep/note.md", link!!.groupValues[1]))
        }
    }

    /**
     * An open bracket must not make a long paragraph hard to match. (Android's regex engine does give up
     * on one of 160,000 characters, though not of 40,000, and then leaves its line as it is.)
     */
    @Test
    fun longLinesAreRead() {
        val long = "[" + "a word, ".repeat(4_000) + "`plan.md` " + "[(".repeat(2_000) + "`"
        assertEquals(long.replace("`plan.md`", "[plan.md](/certificates/plan.md)"), linked(long))
    }
}
