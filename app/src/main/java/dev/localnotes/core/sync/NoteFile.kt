package dev.localnotes.core.sync

import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * One note as a Markdown file with a front-matter header. Header values are JSON literals,
 * which are also valid YAML, so the files open cleanly in Obsidian, GitHub and editors.
 * The folder is stored as its full path of {id, name} pairs so any device can rebuild it.
 */
data class NoteDocument(val note: Note, val folderPath: List<Folder>)

object NoteFile {
    private const val FENCE = "---"

    fun fileName(noteId: String) = "$noteId.md"

    fun idFromFileName(name: String): String? =
        name.substringAfterLast('/').takeIf { it.endsWith(".md") }?.removeSuffix(".md")
            ?.takeIf { it.matches(Regex("[0-9a-fA-F-]{8,64}")) }

    fun write(doc: NoteDocument): String {
        val n = doc.note
        val header = linkedMapOf<String, Any?>(
            "id" to n.id,
            "type" to n.type.key,
            "title" to n.title,
            "tags" to JSONArray(n.tags),
            "pinned" to n.pinned,
            "folders" to JSONArray().apply {
                doc.folderPath.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) }
            },
            "due" to (n.dueAt ?: JSONObject.NULL),
            "created" to n.createdAt,
            "updated" to n.updatedAt,
            "deleted" to n.deleted,
            "data" to (runCatching { JSONTokener(n.data).nextValue() }.getOrNull()
                ?.takeIf { it is JSONObject || it is JSONArray } ?: JSONObject.NULL),
        )
        return buildString {
            appendLine(FENCE)
            header.forEach { (k, v) -> appendLine("$k: ${literal(v)}") }
            appendLine(FENCE)
            append(n.body)
        }
    }

    private fun literal(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is String -> JSONObject.quote(v)
        else -> v.toString()
    }

    fun read(text: String): NoteDocument {
        val normalized = text.replace("\r\n", "\n")
        require(normalized.startsWith("$FENCE\n")) { "Missing front matter" }
        val end = normalized.indexOf("\n$FENCE\n", 3).let { if (it < 0) normalized.indexOf("\n$FENCE", 3) else it }
        require(end > 0) { "Unterminated front matter" }
        val headerText = normalized.substring(4, end)
        val body = normalized.substring(minOf(normalized.length, end + FENCE.length + 2))
        val h = mutableMapOf<String, Any?>()
        headerText.lines().filter { it.contains(':') }.forEach { line ->
            val key = line.substringBefore(':').trim()
            val raw = line.substringAfter(':').trim()
            h[key] = runCatching { JSONTokener(raw).nextValue() }.getOrElse { raw }
        }
        fun str(k: String) = (h[k] as? String).orEmpty()
        fun long(k: String) = (h[k] as? Number)?.toLong()
        val folders = (h["folders"] as? JSONArray)?.let { arr ->
            var parent: String? = null
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Folder(id = o.getString("id"), name = o.getString("name"), parentId = parent).also { parent = it.id }
            }
        }.orEmpty()
        val tags = (h["tags"] as? JSONArray)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val data = when (val d = h["data"]) {
            is JSONObject, is JSONArray -> d.toString()
            else -> ""
        }
        val created = long("created") ?: System.currentTimeMillis()
        val note = Note(
            id = str("id").ifBlank { error("Missing id") },
            type = NoteType.fromKey(str("type")),
            title = str("title"),
            body = body,
            data = data,
            folderId = folders.lastOrNull()?.id,
            tags = tags,
            pinned = h["pinned"] == true,
            dueAt = long("due"),
            createdAt = created,
            updatedAt = long("updated") ?: created,
            deleted = h["deleted"] == true,
        )
        return NoteDocument(note, folders)
    }
}
