package dev.localnotes.core.ai

import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note

data class AiNoteEdit(val before: Note?, val after: Note)
data class AiEdits(val notes: List<AiNoteEdit>, val folders: List<Folder>, val skipped: Int) {
    companion object {
        fun plan(
            changes: List<AiChange>,
            sent: Map<String, Note>,
            current: Map<String, Note>,
            knownFolders: Map<String, Folder>,
            currentFolders: Map<String, Folder>,
            now: Long,
        ): AiEdits {
            val planner = EditPlanner(sent, current, knownFolders, currentFolders, now)
            var skipped = 0
            for (change in changes) if (!planner.apply(change)) skipped++
            return AiEdits(planner.edits(), planner.addedFolders.values.toList(), skipped)
        }
    }
}

private class EditPlanner(
    val sent: Map<String, Note>,
    val current: Map<String, Note>,
    val knownFolders: Map<String, Folder>,
    val currentFolders: Map<String, Folder>,
    val now: Long,
) {
    private val pending = linkedMapOf<String, Note>()
    val addedFolders = linkedMapOf<String, Folder>()

    private fun sameNote(id: String) = sent[id]?.let { !it.deleted && it == current[id] } == true

    private fun sameFolder(id: String?) =
        id == null || id in addedFolders || (id in knownFolders && knownFolders[id] == currentFolders[id])

    private fun edit(id: String, change: (Note) -> Note): Boolean {
        if (!sameNote(id)) return false
        val note = pending[id] ?: current.getValue(id)
        pending[id] = change(note)
        return true
    }

    fun apply(change: AiChange): Boolean = when (change) {
        is AiChange.Rename -> edit(change.id) { it.copy(title = change.title) }
        is AiChange.Move -> sameFolder(change.folderId) && edit(change.id) { it.copy(folderId = change.folderId) }
        is AiChange.Tag -> edit(change.id) { it.copy(tags = change.tags) }
        is AiChange.Edit -> edit(change.id) { it.copy(body = change.body) }
        is AiChange.Bin -> edit(change.id) { it.copy(deleted = true) }
        is AiChange.AddFolder -> addFolder(change.folder)
        is AiChange.AddNote -> addNote(change.note, change.sources)
    }

    private fun addFolder(folder: Folder): Boolean {
        if (!sameFolder(folder.parentId) || folder.id in currentFolders) return false
        addedFolders[folder.id] = folder.copy(createdAt = now)
        return true
    }

    private fun addNote(note: Note, sources: List<String>): Boolean {
        if (!sameFolder(note.folderId) || !sources.all(::sameNote) || note.id in current) return false
        pending[note.id] = note.copy(createdAt = now, updatedAt = now)
        return true
    }

    fun edits(): List<AiNoteEdit> = pending.values.mapNotNull { after ->
        val before = current[after.id]
        if (before == after) null else AiNoteEdit(before, after.copy(updatedAt = maxOf(now, (before?.updatedAt ?: 0) + 1)))
    }
}

/** Keep every original field. A fresh edit time makes undo sync to the other copies. */
fun AiNoteEdit.undo(current: Note?, now: Long): Note? {
    if (current != after) return null
    val original = before ?: after.copy(deleted = true, folderId = null)
    return original.copy(updatedAt = maxOf(now, after.updatedAt + 1))
}
