package dev.localnotes.core.sync

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Syncs notes into one table of the user's own Supabase project, through its REST API.
 * [SETUP] makes that table. With row-level security on and no rules, only the secret key can reach it.
 */
class SupabaseProvider(
    baseUrl: String,
    private val apiKey: String,
    private val table: String = "notes_sync",
) : SyncProvider {
    init { require(baseUrl.startsWith("https://")) { "The Supabase address must start with https://" } }

    private val base = baseUrl.trimEnd('/')
    override val key = "supabase:$base/$table"
    override val displayName = "Supabase"
    private val rest = "$base/rest/v1/$table"

    private fun headers(extra: Map<String, String> = emptyMap()) = mapOf(
        "apikey" to apiKey,
        "User-Agent" to "QUASAR", // Supabase refuses secret keys from anything that looks like a browser
    ) + (if (apiKey.startsWith("eyJ")) mapOf("Authorization" to "Bearer $apiKey") else emptyMap()) + extra // only the older keys are sign-in tokens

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

    companion object {
        val SETUP = """
            create table if not exists notes_sync (
              id text primary key,
              content text,
              rev text,
              updated_at timestamptz default now()
            );
            alter table notes_sync enable row level security;
            revoke all on notes_sync from anon, authenticated;
            grant select, insert, update, delete on notes_sync to service_role;
        """.trimIndent()
    }
}
