package dev.localnotes.core.sync

import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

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
    suspend fun get(id: String): Note?
    /** Saves a note exactly as given, keeping its timestamps. */
    suspend fun putFromSync(note: Note)
    /** Runs [block] with no other write to the notes in between. */
    suspend fun <T> atomically(block: suspend () -> T): T
}

/** [hash] is the file's content at the last sync: cloud folders change a file's time without changing the file. */
data class SyncRecord(val rev: String, val syncedUpdatedAt: Long, val hash: String = "")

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

        // 1. Pull what changed on the remote.
        for ((id, rev) in remote) {
            val record = records[id]
            if (record != null && record.rev == rev) continue
            try {
                val text = provider.read(id)
                val hash = sha1(text)
                if (record != null && record.hash == hash) {
                    records[id] = record.copy(rev = rev)
                    state.put(provider.key, id, records.getValue(id))
                    continue
                }
                val doc = NoteFile.read(text)
                require(doc.note.id == id) { "The file belongs to another note" }
                local.atomically {
                    // Read the note only now: it may have been edited while the file was downloading.
                    val mine = local.get(id)
                    val localChanged = mine != null && (record == null || mine.updatedAt > record.syncedUpdatedAt)
                    local.ensureFolders(doc.folderPath)
                    if (mine == null || !localChanged || doc.note.updatedAt >= mine.updatedAt) {
                        if (mine != null && localChanged && !mine.deleted && mine.updatedAt != doc.note.updatedAt) {
                            local.putFromSync(mine.conflictCopy(clock())); conflicts++
                        }
                        local.putFromSync(doc.note)
                        pulled++
                        records[id] = SyncRecord(rev, doc.note.updatedAt, hash)
                        state.put(provider.key, id, records.getValue(id))
                    } else {
                        // Local is newer: keep it, save the remote version as a copy, push below.
                        if (!doc.note.deleted) { local.putFromSync(doc.note.conflictCopy(clock())); conflicts++ }
                        records[id] = SyncRecord(rev, record?.syncedUpdatedAt ?: 0L, hash)
                        // Saved now: if the upload fails, the next sync must not make the copy again.
                        state.put(provider.key, id, records.getValue(id))
                    }
                }
            } catch (e: CancellationException) {
                throw e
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
                val rec = SyncRecord(newRev, note.updatedAt, sha1(content))
                records[note.id] = rec
                state.put(provider.key, note.id, rec)
                pushed++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errors += "Couldn't upload \"${note.title.ifBlank { note.id }}\": ${e.message}"
            }
        }
        return SyncResult(provider.displayName, pulled, pushed, conflicts, errors)
    }
}

fun Note.conflictCopy(now: Long): Note = copy(
    id = UUID.randomUUID().toString(),
    title = title.ifBlank { "Untitled" } + " (conflict copy)",
    updatedAt = now,
)

internal fun sha1(s: String) =
    MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
