package dev.localnotes.core.sync

import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import java.util.UUID

/** A place notes sync to. Each note is one file, addressed by note id; [rev] is the remote version tag. */
interface SyncProvider {
    /** Stable key, used to keep sync state per provider. */
    val key: String
    val displayName: String

    /** Note id to current remote revision, for every note file on the remote. */
    suspend fun list(): Map<String, String>
    suspend fun read(noteId: String): String
    /** Writes a note file and returns the new revision. [currentRev] is the remote revision being replaced, if any. */
    suspend fun write(noteId: String, content: String, currentRev: String?): String
}

/** What the engine needs from the local database. */
interface LocalNoteStore {
    suspend fun allNotesIncludingDeleted(): List<Note>
    suspend fun folderPath(folderId: String?): List<Folder>
    suspend fun ensureFolders(path: List<Folder>)
    /** Saves a note exactly as given, keeping its timestamps. */
    suspend fun putFromSync(note: Note)
}

data class SyncRecord(val rev: String, val syncedUpdatedAt: Long)

interface SyncStateStore {
    suspend fun get(provider: String): Map<String, SyncRecord>
    suspend fun put(provider: String, noteId: String, record: SyncRecord)
}

data class SyncResult(
    val provider: String,
    val pulled: Int = 0,
    val pushed: Int = 0,
    val conflicts: Int = 0,
    val errors: List<String> = emptyList(),
)

/**
 * Two-way sync, last edit wins. When both sides changed since the last sync, the older version
 * is kept as a separate "conflict copy" note so nothing is lost.
 */
class SyncEngine(
    private val local: LocalNoteStore,
    private val state: SyncStateStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun sync(provider: SyncProvider): SyncResult {
        val errors = mutableListOf<String>()
        var pulled = 0
        var pushed = 0
        var conflicts = 0

        val remote = provider.list()
        val records = state.get(provider.key).toMutableMap()
        val localById = local.allNotesIncludingDeleted().associateBy { it.id }

        // 1. Pull what changed on the remote.
        for ((id, rev) in remote) {
            val record = records[id]
            if (record != null && record.rev == rev) continue
            try {
                val doc = NoteFile.read(provider.read(id))
                val mine = localById[id]
                val localChanged = mine != null && (record == null || mine.updatedAt > record.syncedUpdatedAt)
                when {
                    mine == null || !localChanged || doc.note.updatedAt >= mine.updatedAt -> {
                        if (mine != null && localChanged && mine.updatedAt != doc.note.updatedAt) {
                            local.putFromSync(conflictCopy(mine)); conflicts++
                        }
                        local.ensureFolders(doc.folderPath)
                        local.putFromSync(doc.note)
                        pulled++
                        records[id] = SyncRecord(rev, doc.note.updatedAt)
                        state.put(provider.key, id, records.getValue(id))
                    }
                    else -> {
                        // Local is newer: keep it, save the remote version as a copy, push below.
                        local.ensureFolders(doc.folderPath)
                        local.putFromSync(conflictCopy(doc.note)); conflicts++
                        records[id] = SyncRecord(rev, record?.syncedUpdatedAt ?: 0L)
                    }
                }
            } catch (e: Exception) {
                errors += "Couldn't read $id: ${e.message}"
            }
        }

        // 2. Push what changed here (including conflict copies made above).
        for (note in local.allNotesIncludingDeleted()) {
            val record = records[note.id]
            if (record != null && note.updatedAt <= record.syncedUpdatedAt && remote.containsKey(note.id)) continue
            if (record == null && note.deleted) continue // never synced, nothing to tell the remote
            try {
                val content = NoteFile.write(NoteDocument(note, local.folderPath(note.folderId)))
                val newRev = provider.write(note.id, content, remote[note.id])
                val rec = SyncRecord(newRev, note.updatedAt)
                records[note.id] = rec
                state.put(provider.key, note.id, rec)
                pushed++
            } catch (e: Exception) {
                errors += "Couldn't upload \"${note.title.ifBlank { note.id }}\": ${e.message}"
            }
        }
        return SyncResult(provider.displayName, pulled, pushed, conflicts, errors)
    }

    private fun conflictCopy(note: Note): Note = note.copy(
        id = UUID.randomUUID().toString(),
        title = note.title.ifBlank { "Untitled" } + " (conflict copy)",
        updatedAt = clock(),
    )
}
