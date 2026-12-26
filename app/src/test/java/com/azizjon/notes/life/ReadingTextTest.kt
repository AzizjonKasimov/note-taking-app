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
    fun aWrappedLineThatStartsWithANumberStaysText() {
        assertEquals(
            "- The club grew in 2025. It has 30 members, and gave the test 6 of 10. Then:\n  1. books\n  2. talks\n  12) tea",
            readingMarkdown("- The club grew in\n  2025. It has 30 members, and gave the test 6 of\n  10. Then:\n  1. books\n  2. talks\n  12) tea"),
        )
        assertEquals("It opened on 5 May 2025. It is free.", readingMarkdown("It opened on 5 May\n2025. It is free."))
        // After an empty line, or beside another item, it starts an item.
        val lists = "Steps\n\n3. three\n4. four\n\n1. one\n\n   more about\n   one\n2. two\n- a\n   7. inner"
        assertEquals("Steps\n\n3. three\n4. four\n\n1. one\n\n   more about one\n2. two\n- a 7. inner", readingMarkdown(lists))
    }

    @Test
    fun toDoLinesGetABox() {
        assertEquals(
            "- ☐ call the club about\n  - ☑ the room\n- ⊟ bake a cake\n1. ☑ tea\n* ☐\n> - ☐ in a quote",
            readingMarkdown("- [ ] call the club about\n  - [x] the room\n- [-] bake a cake\n1. [X] tea\n* [ ]\n> - [ ] in a quote"),
        )
        // The lines a computer wrapped are joined as in any item.
        assertEquals("- ☑ call the club about the room\n- ☐ tea", readingMarkdown("- [x] call the club about\n  the room\n- [ ] tea"))
        // Not to-do lines: a link, a mark further on, and code.
        val others = "- [x](https://example.com) is a link\n- type [x] when done\n\n[ ] no item\n\n```\n- [ ] code\n```"
        assertEquals(others, readingMarkdown(others))
    }

    @Test
    fun aNoteWithoutClosedFrontMatterOrWithWindowsLineEndingsStaysReadable() {
        assertEquals("---\nNot front matter, as it never closes.", readingMarkdown("---\nNot front matter, as it never closes."))
        assertEquals("", readingMarkdown("---\na: b\n---"))
        assertEquals("First line and second line.\n\nNext paragraph.", readingMarkdown("First line and\r\nsecond line.\r\n\r\nNext paragraph."))
    }
}
