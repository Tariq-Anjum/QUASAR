package dev.localnotes.core.sync

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Syncs notes into a Supabase table (for example the one OB1 reads), through the PostgREST API.
 * Table layout is in docs/SYNC.md:
 *   id text primary key, content text, rev text, updated_at timestamptz
 */
class SupabaseProvider(
    baseUrl: String,
    private val apiKey: String,
    private val table: String = "notes_sync",
    /** A signed-in user's JWT when row-level security is on; otherwise the API key is used. */
    private val accessToken: String? = null,
) : SyncProvider {
    private val base = baseUrl.trimEnd('/')
    override val key = "supabase:$base/$table"
    override val displayName = "OB1 (Supabase)"
    private val rest = "$base/rest/v1/$table"

    private fun headers(extra: Map<String, String> = emptyMap()) = mapOf(
        "apikey" to apiKey,
        "Authorization" to "Bearer ${accessToken ?: apiKey}",
    ) + extra

    override suspend fun list(): Map<String, String> {
        val out = mutableMapOf<String, String>()
        var offset = 0
        val page = 1000
        while (true) {
            val arr = JSONArray(Http.request("GET", "$rest?select=id,rev&order=id&limit=$page&offset=$offset", headers()))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out[o.getString("id")] = o.optString("rev")
            }
            if (arr.length() < page) break
            offset += page
        }
        return out
    }

    override suspend fun read(noteId: String): String {
        val arr = JSONArray(Http.request("GET", "$rest?select=content&id=eq.${URLEncoder.encode(noteId, "UTF-8")}", headers()))
        require(arr.length() == 1) { "Note $noteId not found" }
        return arr.getJSONObject(0).getString("content")
    }

    override suspend fun write(noteId: String, content: String, currentRev: String?): String {
        val rev = sha1(content)
        val row = JSONObject()
            .put("id", noteId)
            .put("content", content)
            .put("rev", rev)
            .put("updated_at", java.time.Instant.now().toString())
        Http.request(
            "POST", rest,
            headers(mapOf("Prefer" to "resolution=merge-duplicates,return=minimal")),
            JSONArray().put(row).toString(),
        )
        return rev
    }

    private fun sha1(s: String) =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
