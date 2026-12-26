package com.azizjon.notes.life

private val FENCE = Regex("""^\s*(```|~~~)""")
private val HEADING_START = Regex("""^\s{0,3}#{1,6}(\s|$)""")
private val LIST_START = Regex("""^(\s*)([-*+]|(\d{1,9})[.)])\s+""")
private val THEMATIC_BREAK = Regex("""^\s{0,3}([-*_])(\s*\1){2,}\s*$""")
private val HARD_BREAK = Regex("""( {2,}|\\)$""")

/**
 * A note's Markdown as the read view shows it: without a front matter block at its top, and with
 * the lines of each paragraph and list item joined, as Markdown reads them. Files written on the PC
 * wrap their lines at about 100 characters; the rich text view kept each of those breaks, which on a
 * phone left short broken lines, and cut list items apart so their numbers started again at 1.
 * The note's file is never changed: this is only what the read view is given.
 */
fun readingMarkdown(text: String): String {
    val out = ArrayList<String>()
    var inFence = false
    // Whether the last line given out is text of a paragraph, a list item, or a quote, which a
    // following plain line continues, and how far in that text stands.
    var continues = false
    var textIndent = 0
    for (line in withoutFrontMatter(text.replace("\r\n", "\n")).split('\n')) {
        val trimmed = line.trimStart()
        val indent = line.length - trimmed.length
        // As in Markdown, only a 1 starts a numbered list inside a paragraph: "in" and, on the next
        // line, "2025. Then" is a sentence.
        val item = LIST_START.find(line)
            ?.takeUnless { continues && indent >= textIndent && it.groupValues[3].let { n -> n.isNotEmpty() && n.toInt() != 1 } }
        when {
            FENCE.containsMatchIn(line) -> {
                inFence = !inFence
                out += line
                continues = false
            }
            inFence -> out += line
            line.isBlank() -> {
                out += ""
                continues = false
            }
            HEADING_START.containsMatchIn(line) || THEMATIC_BREAK.matches(line) ||
                trimmed.startsWith("|") || trimmed.startsWith("<") -> {
                out += line
                continues = false
            }
            item != null || trimmed.startsWith(">") -> {
                out += line
                continues = true
                textIndent = item?.value?.length ?: indent
            }
            continues && !HARD_BREAK.containsMatchIn(out.last()) -> out[out.lastIndex] = out.last().trimEnd() + " " + trimmed
            else -> {
                out += line
                continues = true
                textIndent = indent
            }
        }
    }
    return out.joinToString("\n")
}

/** [text] without a `---` front matter block at its very top; unchanged when the block is not closed. */
private fun withoutFrontMatter(text: String): String {
    if (!text.startsWith("---\n")) return text
    val close = text.indexOf("\n---\n", startIndex = 3).takeIf { it >= 0 }
        ?: text.indexOf("\n---", startIndex = 3).takeIf { it >= 0 && it + 4 == text.length }
        ?: return text
    return text.substring(minOf(close + 5, text.length)).trimStart('\n')
}
