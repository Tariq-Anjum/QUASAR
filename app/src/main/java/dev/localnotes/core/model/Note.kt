package dev.localnotes.core.model

import java.util.UUID

/** Every kind of note shares one record; type-specific content lives in [body] and [data]. */
enum class NoteType(val key: String, val label: String) {
    TEXT("text", "Note"),
    MARKDOWN("markdown", "Markdown"),
    CHECKLIST("checklist", "Checklist"),
    TODO("todo", "To-do"),
    DIARY("diary", "Diary"),
    BUDGET("budget", "Budget"),
    ITINERARY("itinerary", "Itinerary"),
    VOICE("voice", "Voice note");

    companion object {
        fun fromKey(key: String): NoteType = entries.firstOrNull { it.key == key } ?: TEXT
    }
}

data class Note(
    val id: String = UUID.randomUUID().toString(),
    val type: NoteType = NoteType.TEXT,
    val title: String = "",
    val body: String = "",
    /** JSON for structured types (budget, itinerary, diary mood). Empty for the rest. */
    val data: String = "",
    val folderId: String? = null,
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
    val dueAt: Long? = null,
    /** File name of the recording, inside the app's private audio folder. */
    val audioFile: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    /** Soft delete: kept as a tombstone so the deletion syncs, and so it can be restored. */
    val deleted: Boolean = false,
) {
    val isBlank: Boolean
        get() = title.isBlank() && body.isBlank() && data.isBlank() && audioFile == null
}

data class Folder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val parentId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

object Tags {
    /** Lower-case, trimmed, no commas or '#'. */
    fun normalize(raw: String): String =
        raw.trim().trimStart('#').replace(",", " ").trim().lowercase().replace(Regex("\\s+"), "-")

    fun encode(tags: List<String>): String =
        if (tags.isEmpty()) "" else tags.joinToString(",", prefix = ",", postfix = ",")

    fun decode(raw: String): List<String> = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}
