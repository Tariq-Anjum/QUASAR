package dev.localnotes.core.sync

import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64

/**
 * Syncs notes as Markdown files in a GitHub repository, through the REST API with a
 * fine-grained personal access token (Contents: read and write, on that one repository).
 */
class GitHubProvider(
    private val owner: String,
    private val repo: String,
    private val branch: String,
    private val token: String,
    folder: String = "notes",
) : SyncProvider {
    override val key = "github:$owner/$repo/$branch"
    override val displayName = "GitHub"
    private val dir = folder.trim('/')
    private val api = "https://api.github.com/repos/$owner/$repo"

    private fun headers() = mapOf(
        "Authorization" to "Bearer $token",
        "Accept" to "application/vnd.github+json",
        "X-GitHub-Api-Version" to "2022-11-28",
    )

    private fun path(noteId: String) = "$dir/${NoteFile.fileName(noteId)}"
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    override suspend fun list(): Map<String, String> {
        val json = try {
            Http.request("GET", "$api/git/trees/${enc(branch)}?recursive=1", headers())
        } catch (e: HttpException) {
            if (e.code == 404 || e.code == 409) return emptyMap() // empty repo or missing branch
            throw e
        }
        val tree = JSONObject(json).optJSONArray("tree") ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        for (i in 0 until tree.length()) {
            val e = tree.getJSONObject(i)
            val p = e.optString("path")
            if (e.optString("type") == "blob" && p.startsWith("$dir/") && p.count { it == '/' } == dir.count { it == '/' } + 1) {
                NoteFile.idFromFileName(p)?.let { out[it] = e.getString("sha") }
            }
        }
        return out
    }

    override suspend fun read(noteId: String): String {
        val json = JSONObject(Http.request("GET", "$api/contents/${path(noteId)}?ref=${enc(branch)}", headers()))
        val b64 = json.getString("content").replace("\n", "")
        return String(Base64.getDecoder().decode(b64), Charsets.UTF_8)
    }

    override suspend fun write(noteId: String, content: String, currentRev: String?): String {
        val body = JSONObject()
            .put("message", "Update note $noteId")
            .put("content", Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8)))
            .put("branch", branch)
        if (currentRev != null) body.put("sha", currentRev)
        val res = JSONObject(Http.request("PUT", "$api/contents/${path(noteId)}", headers(), body.toString()))
        return res.getJSONObject("content").getString("sha")
    }
}
