package com.azizjon.notes.life

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PagesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val guide = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>Bulgogi: picture guide</title>
<style>h1{color:red}</style>
</head>
<body>
<h1>Bulgogi</h1>
<p class="lead">Korean thin beef in a sweet soy sauce. 6 portions: 3 dinners for 2.</p>
<!-- not shown -->
<h2>1. Make the sauce</h2>
<svg viewBox="0 0 200 130" role="img" aria-label="A bowl"><text>picture words</text></svg>
<p>Mix soy sauce &amp; sugar &middot; stir.</p>
<button class="tbtn" data-sec="120">Start 2 min timer</button>
<script>const ignored = "script words";</script>
</body>
</html>
"""

    @Test
    fun onlyHtmlFilesRightInsideAGuidesFolderAreListed() {
        assertTrue(Pages.isListed("cooking/guides/bulgogi.html"))
        assertTrue(Pages.isListed("guides/index.htm"))
        assertFalse(Pages.isListed("cooking/guides/recipes/bulgogi.mjs"))
        assertFalse(Pages.isListed("cooking/guides/notes.md"))
        assertFalse(Pages.isListed("meetups/posters/meetup-18.html"))
        assertFalse(Pages.isListed("cooking/guides/old/bulgogi.html"))
        assertTrue(Pages.isPage("meetups/posters/meetup-18.HTML"))
        assertFalse(Pages.isPage("cooking/README.md"))
    }

    @Test
    fun titlePreviewAndTextComeFromWhatThePageShows() {
        assertEquals("Bulgogi", Pages.title("cooking/guides/bulgogi.html", guide))
        assertEquals("Korean thin beef in a sweet soy sauce. 6 portions: 3 dinners for 2.", Pages.preview(guide))
        val text = Pages.text(guide)
        assertTrue(text, text.startsWith("Bulgogi Korean thin beef"))
        assertTrue(text, "Mix soy sauce & sugar · stir." in text)
        assertTrue(text, "Start 2 min timer" in text)
        for (hidden in listOf("picture words", "script words", "not shown", "color:red", "picture guide")) {
            assertFalse(hidden, hidden in text)
        }
    }

    @Test
    fun aPageWithoutHeadingFallsBackToItsTitleThenItsName() {
        assertEquals("Only a title", Pages.title("x/guides/a.html", "<title> Only a\n title </title><p>Text</p>"))
        assertEquals("plain-page", Pages.title("x/guides/plain-page.html", "<p>Just text</p>"))
        assertEquals("Just text", Pages.preview("<p>Just text</p>"))
        assertEquals("", Pages.preview("<div>no paragraphs</div>"))
    }

    @Test
    fun listPagesFindsTheGuidesBesideTheNotes() {
        val root = tmp.newFolder("life")
        fun put(path: String) = root.resolve(path).apply { parentFile.mkdirs() }.writeText("x")
        put("cooking/README.md")
        put("cooking/guides/bulgogi.html")
        put("cooking/guides/make-guide.mjs")
        put("cooking/guides/recipes/bulgogi.mjs")
        put("meetups/posters/meetup-18.html")
        put(".git/guides/hidden.html")
        val files = NoteFiles(root)
        assertEquals(listOf("cooking/guides/bulgogi.html"), files.listPages())
        assertEquals(listOf("cooking/README.md"), files.listMarkdown())
    }
}
