package com.azizjon.notes.life

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The GitHub API calls the app makes: when it connects, who the token is and which repos it
 * reaches; before People saves its files, whether the repo is still private.
 */
object GitHubAccess {

    data class Account(val login: String, val name: String, val noReplyEmail: String)

    data class RepoRef(val fullName: String, val cloneUrl: String, val private: Boolean)

    class TokenRejected : IOException("GitHub did not accept this token.")

    fun account(token: String): Account {
        val json = JSONObject(get("https://api.github.com/user", token))
        val login = json.getString("login")
        val name = json.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: login
        return Account(login, name, "${json.getLong("id")}+$login@users.noreply.github.com")
    }

    /**
     * The repos the token can open. A fine-grained token also reads every public repo, so the one
     * private repo it was made for is the pick when there is exactly one.
     */
    fun repos(token: String): List<RepoRef> {
        val array = JSONArray(get("https://api.github.com/user/repos?per_page=100&sort=updated", token))
        return (0 until array.length()).map { i ->
            val repo = array.getJSONObject(i)
            RepoRef(repo.getString("full_name"), repo.getString("clone_url"), repo.optBoolean("private"))
        }
    }

    /** Whether the repo "owner/name" is private, as GitHub says now. */
    fun isPrivate(token: String, fullName: String): Boolean =
        JSONObject(get("https://api.github.com/repos/$fullName", token)).optBoolean("private", false)

    /** The repo to clone when the user named none: the only private one, or the only one. */
    fun pick(repos: List<RepoRef>): RepoRef? =
        repos.filter { it.private }.singleOrNull() ?: repos.singleOrNull()

    /** "owner/name" or a GitHub URL -> the HTTPS clone URL; anything else is used as given. */
    fun cloneUrl(repo: String): String {
        val trimmed = repo.trim().removeSuffix("/")
        return when {
            Regex("""^[\w.-]+/[\w.-]+$""").matches(trimmed) -> "https://github.com/${trimmed.removeSuffix(".git")}.git"
            trimmed.startsWith("https://github.com/") && !trimmed.endsWith(".git") -> "$trimmed.git"
            else -> trimmed
        }
    }

    /** "https://github.com/owner/name.git" -> "owner/name". */
    fun repoName(url: String): String =
        url.removeSuffix("/").removeSuffix(".git").split('/').takeLast(2).joinToString("/")

    private fun get(url: String, token: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("User-Agent", "Butler-Android")
            val code = connection.responseCode
            if (code == 401 || code == 403) throw TokenRejected()
            if (code !in 200..299) throw IOException("GitHub answered $code for $url")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
