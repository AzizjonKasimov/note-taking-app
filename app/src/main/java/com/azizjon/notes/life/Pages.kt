package com.azizjon.notes.life

/**
 * Phone pages of the repo: self-contained HTML files, such as the cooking guides
 * (`cooking/guides/<dish>.html`, with an ingredient checklist, pictures, and timers). They open in
 * the guide viewer, never in the editor. The notes list shows the ones kept in a folder named
 * `guides`; other HTML files in the repo (resume sources, posters) need files of their own, so they
 * stay out of it.
 */
object Pages {
    /** The folder name whose HTML files the notes list shows. */
    const val FOLDER = "guides"

    private val SCRIPT = Regex("""<script\b[^>]*>.*?</script\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val STYLE = Regex("""<style\b[^>]*>.*?</style\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SVG = Regex("""<svg\b[^>]*>.*?</svg\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val HEAD = Regex("""<head\b[^>]*>.*?</head\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAG = Regex("""<[^>]*>""")
    private val SPACES = Regex("""\s+""")
    private val H1 = Regex("""<h1\b[^>]*>(.*?)</h1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TITLE = Regex("""<title\b[^>]*>(.*?)</title\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val LEAD = Regex("""<p\b[^>]*class\s*=\s*["'][^"']*\blead\b[^"']*["'][^>]*>(.*?)</p\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val PARAGRAPH = Regex("""<p\b[^>]*>(.*?)</p\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ENTITY = Regex("""&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z]+);""")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "middot" to "·", "rarr" to "→")

    /** True for a file the guide viewer opens: an HTML page. */
    fun isPage(path: String): Boolean =
        path.endsWith(".html", ignoreCase = true) || path.endsWith(".htm", ignoreCase = true)

    /** True for a page the notes list shows: an HTML file right inside a folder named `guides`. */
    fun isListed(path: String): Boolean =
        isPage(path) && path.substringBeforeLast('/', "").substringAfterLast('/') == FOLDER

    /** The page's first `<h1>`, else its `<title>`, else its file name. */
    fun title(path: String, html: String): String {
        val text = withoutCode(html)
        for (pattern in listOf(H1, TITLE)) {
            val found = pattern.find(text)?.groupValues?.get(1)?.let { plain(it) }
            if (!found.isNullOrEmpty()) return found
        }
        return path.substringAfterLast('/').substringBeforeLast('.')
    }

    /** The line under the page's heading (`<p class="lead">`), else its first paragraph. */
    fun preview(html: String, maxChars: Int = 160): String {
        val text = withoutCode(html)
        val found = (LEAD.find(text) ?: PARAGRAPH.find(text))?.groupValues?.get(1)?.let { plain(it) }.orEmpty()
        return if (found.length > maxChars) found.substring(0, maxChars).trimEnd() + "…" else found
    }

    /** The words a reader sees on the page, for search: no head, scripts, styles, or pictures. */
    fun text(html: String): String = plain(HEAD.replace(withoutCode(html), " "))

    private fun withoutCode(html: String): String =
        listOf(COMMENT, SCRIPT, STYLE, SVG).fold(html) { text, pattern -> pattern.replace(text, " ") }

    private fun plain(html: String): String = SPACES.replace(decode(TAG.replace(html, " ")), " ").trim()

    private fun decode(text: String): String = ENTITY.replace(text) { m ->
        val name = m.groupValues[1]
        val code = when {
            name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)
            name.startsWith("#") -> name.substring(1).toIntOrNull()
            else -> null
        }
        when {
            code != null && Character.isValidCodePoint(code) -> String(Character.toChars(code))
            else -> NAMED[name] ?: m.value
        }
    }
}
