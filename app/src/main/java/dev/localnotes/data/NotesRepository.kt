package dev.localnotes.data

import androidx.room.withTransaction
import dev.localnotes.core.ai.AiChange
import dev.localnotes.core.ai.AiEdits
import dev.localnotes.core.ai.SpeechText
import dev.localnotes.core.ai.undo
import dev.localnotes.core.content.Budget
import dev.localnotes.core.content.Itinerary
import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.core.model.Tags
import dev.localnotes.core.sync.LocalNoteStore
import dev.localnotes.core.sync.SyncRecord
import dev.localnotes.core.sync.SyncStateStore
import dev.localnotes.core.sync.conflictCopy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** What the home list shows. */
sealed interface NoteFilter {
    data object All : NoteFilter
    data object Pinned : NoteFilter
    data class OfType(val type: NoteType) : NoteFilter
    data class InFolder(val folderId: String) : NoteFilter
    data class WithTag(val tag: String) : NoteFilter
    data object Trash : NoteFilter
}

class NotesRepository(private val db: NotesDatabase) : LocalNoteStore {
    private val notes = db.notes()
    private val folders = db.folders()

    fun observe(filter: NoteFilter, query: String): Flow<List<Note>> {
        val q = escapeLike(query.trim())
        val flow = when (filter) {
            NoteFilter.Trash -> notes.observeTrash()
            NoteFilter.All -> notes.observe(q, null, null, null, false)
            NoteFilter.Pinned -> notes.observe(q, null, null, null, true)
            is NoteFilter.OfType -> notes.observe(q, null, filter.type.key, null, false)
            is NoteFilter.InFolder -> notes.observe(q, filter.folderId, null, null, false)
            is NoteFilter.WithTag -> notes.observe(q, null, null, filter.tag, false)
        }
        return flow.map { list -> list.map { it.toModel() } }
    }

    fun observeNote(id: String): Flow<Note?> = notes.observeOne(id).map { it?.toModel() }

    fun observeTags(): Flow<List<String>> = notes.observeTagStrings().map { rows ->
        rows.flatMap { Tags.decode(it) }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
    }

    fun observeFolders(): Flow<List<Folder>> = folders.observeAll().map { l -> l.map { it.toModel() } }

    override suspend fun get(id: String): Note? = notes.get(id)?.toModel()

    suspend fun create(type: NoteType, folderId: String? = null, title: String = "", body: String = "", tags: List<String> = emptyList(), pinned: Boolean = false): Note {
        val note = Note(type = type, folderId = folderId, title = title, body = body, tags = tags, pinned = pinned)
        notes.put(note.toEntity())
        return note
    }

    /**
     * Saves an edit and returns it with its new time. Structured types also refresh their readable
     * Markdown copy in the body. If sync changed the note since [note] was loaded, that version is kept as a copy.
     */
    suspend fun save(note: Note): Note {
        val withBody = when (note.type) {
            NoteType.BUDGET -> note.copy(body = Budget.fromJson(note.data).toMarkdown())
            NoteType.ITINERARY -> note.copy(body = Itinerary.fromJson(note.data).toMarkdown())
            else -> note
        }
        return db.withTransaction {
            val now = System.currentTimeMillis()
            val stored = get(note.id)
            if (stored != null && !stored.deleted && stored.updatedAt != note.updatedAt && stored.copy(updatedAt = note.updatedAt) != withBody) {
                notes.put(stored.conflictCopy(now).toEntity())
            }
            withBody.copy(updatedAt = now).also { notes.put(it.toEntity()) }
        }
    }

    suspend fun moveToTrash(id: String) = touch(id) { it.copy(deleted = true) }
    suspend fun restore(id: String) = touch(id) { it.copy(deleted = false) }
    suspend fun setPinned(id: String, pinned: Boolean) = touch(id) { it.copy(pinned = pinned) }
    suspend fun moveToFolder(id: String, folderId: String?) = touch(id) { it.copy(folderId = folderId) }
    suspend fun deleteForever(ids: List<String>) = db.withTransaction {
        ids.chunked(500).forEach { notes.wipeSynced(it, System.currentTimeMillis()); notes.deleteUnsynced(it) }
    }
    suspend fun emptyTrashOlderThan(cutoff: Long) = deleteForever(notes.oldTrash(cutoff))
    suspend fun audioFiles(): Set<String> = notes.audioFiles().toSet()

    private suspend fun touch(id: String, change: (Note) -> Note) = db.withTransaction {
        get(id)?.let { notes.put(change(it).copy(updatedAt = System.currentTimeMillis()).toEntity()) }
    }

    suspend fun createFolder(name: String, parentId: String?): Folder =
        Folder(name = name.trim(), parentId = parentId).also { folders.put(it.toEntity()) }

    suspend fun allFolders(): List<Folder> = folders.all().map { it.toModel() }

    suspend fun renameFolder(id: String, name: String) {
        folders.get(id)?.let { folders.put(it.copy(name = name.trim())) }
    }

    /** Deleting a folder keeps its notes: they move to "no folder", and sub-folders move up a level. */
    suspend fun deleteFolder(id: String) {
        val f = folders.get(id) ?: return
        notes.clearFolder(id, System.currentTimeMillis())
        folders.reparent(id, f.parentId)
        folders.delete(id)
    }

    suspend fun speechWords(note: Note, custom: String): String {
        val titles = notes.recentTitles()
        val names = allFolders().map { it.name }
        val tags = observeTags().first()
        val path = folderPath(note.folderId).map { it.name }
        return SpeechText.prompt(sequenceOf(custom.splitToSequence(',', '\n'), note.tags.asSequence(),
            path.asSequence(), names.asSequence(), tags.asSequence(), titles.asSequence()).flatten())
    }

    suspend fun saveRecording(noteId: String?, audio: String): Note = db.withTransaction {
        val previous = noteId?.let { get(it) }?.takeIf { !it.deleted && it.type == NoteType.VOICE }
        val note = previous ?: Note(type = NoteType.VOICE)
        note.copy(
            title = note.title.ifBlank { SpeechText.FALLBACK_TITLE },
            audioFile = audio,
            updatedAt = maxOf(System.currentTimeMillis(), note.updatedAt + 1),
        ).also { notes.put(it.toEntity()) }
    }

    suspend fun updateRecording(snapshot: Note, transcript: (Note) -> Note) = db.withTransaction {
        val current = get(snapshot.id)
        if (current != null && !current.deleted && current.audioFile == snapshot.audioFile) {
            val updated = transcript(current)
            if (updated != current) {
                notes.put(updated.copy(updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1)).toEntity())
            }
        }
    }

    suspend fun aiScope(noteId: String?, folderId: String?): Pair<List<Note>, List<Folder>> = db.withTransaction {
        val allFolders = allFolders()
        val scope = allNotesIncludingDeleted().filter {
            !it.deleted && (noteId == null || it.id == noteId) && (folderId == null || it.folderId == folderId)
        }
        scope.sortedByDescending { it.updatedAt } to allFolders
    }

    suspend fun applyAi(changes: List<AiChange>, sent: List<Note>, knownFolders: List<Folder>): AiEdits = db.withTransaction {
        val edits = AiEdits.plan(changes, sent.associateBy { it.id }, allNotesIncludingDeleted().associateBy { it.id },
            knownFolders.associateBy { it.id }, allFolders().associateBy { it.id }, System.currentTimeMillis())
        edits.folders.forEach { folders.put(it.toEntity()) }
        edits.notes.forEach { notes.put(it.after.toEntity()) }
        edits
    }

    suspend fun undoAi(edits: AiEdits): Int = db.withTransaction {
        var skipped = 0
        val now = System.currentTimeMillis()
        val remaining = allFolders().associateBy { it.id }.toMutableMap()
        edits.notes.forEach { edit ->
            val restored = edit.undo(get(edit.after.id), now)
            if (restored == null || (restored.folderId != null && restored.folderId !in remaining)) skipped++
            else notes.put(restored.toEntity())
        }
        val occupied = allNotesIncludingDeleted().mapNotNull { it.folderId }.toSet()
        edits.folders.asReversed().forEach { folder ->
            if (remaining[folder.id] == folder && folder.id !in occupied && remaining.values.none { it.parentId == folder.id }) {
                folders.delete(folder.id)
                remaining.remove(folder.id)
            } else skipped++
        }
        skipped
    }

    // ---- LocalNoteStore (sync) ----
    override suspend fun <T> atomically(block: suspend () -> T): T = db.withTransaction { block() }
    override suspend fun allNotesIncludingDeleted(): List<Note> = notes.all().map { it.toModel() }

    override suspend fun folderPath(folderId: String?): List<Folder> {
        val out = mutableListOf<Folder>()
        var id = folderId
        val seen = mutableSetOf<String>()
        while (id != null && seen.add(id)) {
            val f = folders.get(id) ?: break
            out.add(0, f.toModel())
            id = f.parentId
        }
        return out
    }

    override suspend fun ensureFolders(path: List<Folder>) {
        path.forEach { folders.putIfAbsent(it.toEntity()) }
    }

    override suspend fun putFromSync(note: Note) {
        // Keep the local recording link; audio files stay on the phone.
        val existing = notes.get(note.id)
        notes.put(note.copy(audioFile = existing?.audioFile ?: note.audioFile).toEntity())
    }

    suspend fun putFromBackup(note: Note) = notes.put(note.toEntity())

    private fun escapeLike(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    suspend fun notesWithDueDate(): List<Note> = notes.withDueDate().map { it.toModel() }

    fun observeNotesWithDueDate(): Flow<List<Note>> =
        notes.observeWithDueDate().map { list -> list.map { it.toModel() } }
}

class RoomSyncStateStore(private val db: NotesDatabase) : SyncStateStore {
    override suspend fun get(provider: String): Map<String, SyncRecord> =
        db.syncState().forProvider(provider).associate { it.noteId to SyncRecord(it.rev, it.syncedUpdatedAt, it.hash) }

    override suspend fun put(provider: String, noteId: String, record: SyncRecord) =
        db.syncState().put(SyncStateEntity(provider, noteId, record.rev, record.syncedUpdatedAt, record.hash))
}
