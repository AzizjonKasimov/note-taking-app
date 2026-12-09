package com.azizjon.notes.life

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingTextTest {
    @Test
    fun frontMatterIsLeftOutAndWrappedLinesAreJoined() {
        val sheet = """---
type: meeting_cheat_sheet
meeting: 2026-12-12 14:00, at the corner café
---

# Book club meeting: cheat sheet

Saturday 2:00 PM, at a café. You will talk about the club and the
meetup working together.

**Your goal:** plan one event together, to bring variety to the
meetup. Leave with a month.

## Before 2 PM

1. If you can, ask Mina which months
   are good for her.
2. Have the links ready: https://example.com/club (all
   our events).
3. Bring business cards.

- **What it is:** a book club since 2023. Its page has about 2,000
  followers.
  - A nested point that is
    wrapped.
"""
        assertEquals(
            """# Book club meeting: cheat sheet

Saturday 2:00 PM, at a café. You will talk about the club and the meetup working together.

**Your goal:** plan one event together, to bring variety to the meetup. Leave with a month.

## Before 2 PM

1. If you can, ask Mina which months are good for her.
2. Have the links ready: https://example.com/club (all our events).
3. Bring business cards.

- **What it is:** a book club since 2023. Its page has about 2,000 followers.
  - A nested point that is wrapped.
""",
            readingMarkdown(sheet),
        )
    }

    @Test
    fun codeTablesHeadingsBreaksAndQuotesKeepTheirLines() {
        val note = "Line one,  \nafter a hard break.\nEnds with a backslash\\\nnext.\n\n" +
            "```\ncode line 1\ncode line 2\n```\n" +
            "| a | b |\n| --- | --- |\n| 1 | 2 |\n" +
            "# Heading\nText after it\nand more.\n---\n<!-- a note -->\n> A quote that\ngoes on.\n"
        assertEquals(
            "Line one,  \nafter a hard break. Ends with a backslash\\\nnext.\n\n" +
                "```\ncode line 1\ncode line 2\n```\n" +
                "| a | b |\n| --- | --- |\n| 1 | 2 |\n" +
                "# Heading\nText after it and more.\n---\n<!-- a note -->\n> A quote that goes on.\n",
            readingMarkdown(note),
        )
    }

    @Test
    fun aNoteWithoutClosedFrontMatterOrWithWindowsLineEndingsStaysReadable() {
        assertEquals("---\nNot front matter, as it never closes.", readingMarkdown("---\nNot front matter, as it never closes."))
        assertEquals("", readingMarkdown("---\na: b\n---"))
        assertEquals("First line and second line.\n\nNext paragraph.", readingMarkdown("First line and\r\nsecond line.\r\n\r\nNext paragraph."))
    }
}
