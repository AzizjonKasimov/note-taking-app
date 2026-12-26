package com.azizjon.notes.life

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RepoFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String, changedAt: Long = 0) = RepoFile(path, size = 1, changedAt = changedAt)

    private fun note(path: String, changedAt: Long = 0) =
        NoteEntry(path, title = path, folder = path.substringBefore('/', ""), preview = "", changedAt = changedAt, conflicted = false, text = "")

    @Test
    fun aSearchFindsFilesByTheWordsOfTheirPath() {
        val form = file("career/certificates/language-test-form.pdf", changedAt = 1)
        val covered = file("career/certificates/language-test-form-covered.png", changedAt = 2)
        val practice = file("language/test/practice.html", changedAt = 9)
        val files = listOf(form, covered, practice, file("posters/meetup.png"))
        assertEquals(listOf(covered, form), RepoFile.search(files, "language certificate"))
        assertEquals(listOf(covered, form), RepoFile.search(files, " FORM  Language "))
        assertEquals("a word in the name counts more than one in the folder", listOf(covered, form, practice), RepoFile.search(files, "language test"))
        assertEquals(emptyList<RepoFile>(), RepoFile.search(files, "language passport"))
        assertEquals(emptyList<RepoFile>(), RepoFile.search(files, "  "))
    }

    @Test
    fun kindsAreNamedInPlainWords() {
        assertEquals("PDF", RepoFile.kindOf("form.PDF"))
        assertEquals("Picture", RepoFile.kindOf("a.b.jpeg"))
        assertEquals("Word document", file("x/cv.docx").kind)
        assertEquals("PY file", RepoFile.kindOf("tool.py"))
        assertEquals("File", RepoFile.kindOf("LICENSE"))
    }

    @Test
    fun aFolderListsWhatIsRightInsideIt() {
        val notes = listOf(note("clubs/b.md", 3), note("clubs/README.md", 1), note("clubs/plans/x.md", 9), note("clubs-old/y.md"), note("top.md"))
        val files = listOf(file("clubs/logo.png", 1), file("clubs/form.pdf", 5), file("clubs/Brand/a/b.svg"))
        val clubs = RepoFolder.of("clubs", notes, files)
        assertEquals(listOf("Brand", "plans"), clubs.subfolders)
        assertEquals("the README first, then the newest", listOf("clubs/README.md", "clubs/b.md"), clubs.notes.map { it.path })
        assertEquals(listOf("clubs/form.pdf", "clubs/logo.png"), clubs.files.map { it.path })
        val top = RepoFolder.of("", notes, files)
        assertEquals(listOf("clubs", "clubs-old"), top.subfolders)
        assertEquals(listOf("top.md"), top.notes.map { it.path })
        assertTrue(RepoFolder.of("nowhere", notes, files).isEmpty)
    }

    @Test
    fun thePhonesFilesByWhatTheyAre() {
        for (path in listOf(
            "README.md", "forms/test.pdf", "forms/한국어.pdf", "cooking/guides/soup.html", "posters/a.html",
            "people/dana-1.json", "people/README.md", ".git/config", ".github/x.yml", "node_modules/m/i.js",
        )) {
            File(tmp.root, path).apply { parentFile!!.mkdirs() }.writeText("x")
        }
        val files = NoteFiles(tmp.root)
        assertEquals(setOf("forms/test.pdf", "forms/한국어.pdf", "posters/a.html"), files.listOthers().toSet())
        assertEquals(
            listOf(RepoItem.NOTE, RepoItem.FILE, RepoItem.PAGE, RepoItem.FILE, RepoItem.FOLDER, RepoItem.FOLDER, RepoItem.NOTHING),
            listOf("README.md", "forms/test.pdf", "cooking/guides/soup.html", "posters/a.html", "forms", "", "forms/lost.pdf").map { files.itemAt(it) },
        )
        for (closed in listOf(".git", ".git/config", "../x", "/README.md", "forms/../README.md", "a\\b")) {
            assertEquals(closed, RepoItem.NOTHING, files.itemAt(closed))
        }
    }
}
