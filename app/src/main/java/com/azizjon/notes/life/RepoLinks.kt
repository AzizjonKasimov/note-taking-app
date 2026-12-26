package com.azizjon.notes.life

/** Where a link in a note leads ([RepoLinks.target]). */
sealed interface LinkTarget {
    /** A web page, an email address, or whatever else another app opens. */
    data class Web(val url: String) : LinkTarget

    /** A heading of the note that holds the link. */
    data class SameNote(val heading: String) : LinkTarget

    /** A file or folder of the repo, by its path from the top (""), and the heading named after a `#`. */
    data class InRepo(val path: String, val heading: String? = null) : LinkTarget

    /** A path that climbs out of the repo. */
    data object Outside : LinkTarget
}

/**
 * The links in notes. Files written on a computer link to each other as GitHub and editors there read
 * them: by a path from the note's own folder, or from the repo's top after a leading `/`.
 */
object RepoLinks {
    /** Two letters or more, so that the drive letter of a Windows path is not taken for one. */
    private val SCHEME = Regex("""^[A-Za-z][A-Za-z0-9+.-]+:""")
    private val PERCENT = Regex("""(?:%[0-9A-Fa-f]{2})+""")
    private val FENCE = Regex("""^\s*(```|~~~)""")

    /** Code in backticks (1, 2), a link or a picture (3 is "!", 4, 5), or an address in angle brackets (6). */
    private val SPAN = Regex(
        """(?<!`)(`+)(?!`)(.+?)(?<!`)\1(?!`)""" +
            """|(!?)\[([^\[\]]*+(?:\[[^\[\]]*+\][^\[\]]*+)*+)\]\((<[^<>]*+>|[^()\s<]*+(?:\([^()\s]*+\)[^()\s]*+)*+)(?:\s+"[^"]*+")?\s*\)""" +
            """|<((?:https?://|mailto:)[^\s<>]++)>""",
    )

    /** Where [link], as it stands in the note at [note], leads. */
    fun target(note: String, link: String): LinkTarget {
        val text = link.trim().removeSurrounding("<", ">").trim()
        when {
            text.startsWith("//") -> return LinkTarget.Web("https:$text")
            text.startsWith("www.", ignoreCase = true) -> return LinkTarget.Web("https://$text")
            SCHEME.containsMatchIn(text) -> return LinkTarget.Web(text)
        }
        val heading = decode(text.substringAfter('#', ""))
        val path = decode(text.substringBefore('#').substringBefore('?'))
        if (path.isEmpty()) return LinkTarget.SameNote(heading)
        val from = if (path.startsWith("/")) "" else folderOf(note)
        val found = resolve(from, path) ?: return LinkTarget.Outside
        return LinkTarget.InRepo(found, heading.ifEmpty { null })
    }

    /**
     * [markdown], from the note at [note], with what a reader would expect to tap written as links,
     * for the read view:
     * - a path in code marks when [has] says the repo holds it, since notes written by agents on a
     *   computer name files that way as often as they link to them;
     * - an address in angle brackets, which the rich text view leaves out;
     * - a picture, which it cannot draw: the picture's words, leading to its file.
     *
     * Blocks of code stay as they are.
     */
    fun withLinks(note: String, markdown: String, has: (String) -> Boolean): String {
        var inFence = false
        return markdown.split('\n').joinToString("\n") { line ->
            val fence = FENCE.containsMatchIn(line)
            if (fence) inFence = !inFence
            if (fence || inFence) line else SPAN.replace(line) { linked(it, note, has) }
        }
    }

    private fun linked(span: MatchResult, note: String, has: (String) -> Boolean): String {
        val (_, code, bang, words, target, address) = span.destructured
        return when {
            code.isNotEmpty() -> named(note, code.trim(), has)?.let { "[${code.trim()}](/${encode(it, "%#?() ")})" }
            address.isNotEmpty() -> "[${address.removePrefix("mailto:")}](${encode(address, "()")})"
            bang.isNotEmpty() -> "[🖼 ${words.ifBlank { target.trim('<', '>').substringAfterLast('/') }}]($target)"
            else -> null
        } ?: span.value
    }

    /**
     * The file or folder that [code] names, from the note's folder or else from the repo's top; null
     * for any other code. A name alone, such as `README.md`, means the file beside the note, and a word
     * with neither a dot nor a slash is only a word.
     */
    private fun named(note: String, code: String, has: (String) -> Boolean): String? {
        val last = code.trimEnd('/').substringAfterLast('/')
        if (code.any { it in "[]<>\\" } || last.none { it.isLetterOrDigit() }) return null
        val hasSlash = '/' in code
        if (!hasSlash && '.' !in code) return null
        val places = listOfNotNull(folderOf(note), "".takeIf { hasSlash })
        return places.firstNotNullOfOrNull { from -> resolve(from, code)?.takeIf { it.isNotEmpty() && has(it) } }
    }

    /** What a link calls a heading, GitHub's way: "Dana's next steps" is `danas-next-steps`. */
    fun slug(heading: String): String =
        heading.trim().lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.replace(' ', '-')

    private fun folderOf(path: String): String = path.substringBeforeLast('/', "")

    /** [path] from the folder [from], without `.` and `..`; null when it climbs out of the repo. */
    private fun resolve(from: String, path: String): String? {
        val parts = from.split('/').filterTo(ArrayList()) { it.isNotEmpty() }
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull() ?: return null
                else -> parts += part
            }
        }
        return parts.joinToString("/")
    }

    /** `%20` and the like as the characters they stand for; any other `%` stays. */
    private fun decode(text: String): String = PERCENT.replace(text) { m ->
        String(ByteArray(m.value.length / 3) { m.value.substring(it * 3 + 1, it * 3 + 3).toInt(16).toByte() }, Charsets.UTF_8)
    }

    /**
     * [text] with the [signs] that would end or change a link written as `%28` and the like, which
     * [target] and browsers read back. (Angle brackets around it would do too, but the rich text view
     * reads a web address in them as no address at all.)
     */
    private fun encode(text: String, signs: String): String =
        text.map { if (it in signs) "%%%02X".format(it.code) else it.toString() }.joinToString("")
}
