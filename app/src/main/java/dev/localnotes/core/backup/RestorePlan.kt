package dev.localnotes.core.backup

import dev.localnotes.core.model.Note
import dev.localnotes.core.sync.NoteDocument
import dev.localnotes.core.sync.NoteFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

/** Decides what restoring one note does. It never overwrites something different, and doing it twice changes nothing. */
object RestorePlan {
    /** The note to save, or null when it is already here. [local] looks up a note on this phone. */
    suspend fun toSave(saved: Note, now: Long, local: suspend (String) -> Note?): Note? {
        val here = local(saved.id) ?: return saved
        val same = plain(here) == plain(saved)
        return when {
            // Deleted since: bring it back as a fresh change, so sync doesn't delete it again.
            here.deleted && (same || here.isBlank) -> saved.copy(updatedAt = now)
            same -> null
            else -> {
                val id = copyId(saved)
                if (local(id) != null) null
                else saved.copy(id = id, title = "${saved.title.ifBlank { saved.type.label }} (from backup)", updatedAt = now)
            }
        }
    }

    /** The note as its file tells it, without the things that differ between two equal notes. */
    private fun plain(n: Note) = NoteFile.read(NoteFile.write(NoteDocument(n, emptyList()))).note
        .copy(folderId = n.folderId, updatedAt = 0, deleted = false, audioFile = null)

    private fun copyId(n: Note): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(NoteFile.write(NoteDocument(n, emptyList())).toByteArray())
        return ByteBuffer.wrap(hash).run { UUID(getLong(), getLong()) }.toString()
    }
}
