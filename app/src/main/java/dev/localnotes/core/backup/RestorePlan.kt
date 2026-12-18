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
    suspend fun toSave(
        saved: Note,
        now: Long,
        recordingHash: String? = null,
        localRecording: suspend (Note) -> String? = { null },
        local: suspend (String) -> Note?,
    ): Note? {
        val here = local(saved.id) ?: return saved
        val same = plain(here) == plain(saved)
        val hereRecording = if (recordingHash == null) null else localRecording(here)
        val audioMatches = recordingHash == null || hereRecording == recordingHash
        if (here.deleted && ((same && audioMatches) || here.isBlank)) return saved.copy(updatedAt = now)
        if (same && audioMatches) return null
        if (same && hereRecording == null) return saved.copy(updatedAt = now)

        val id = copyId(saved, recordingHash)
        val copy = local(id)
        val expected = saved.copy(id = id, title = "${saved.title.ifBlank { saved.type.label }} (from backup)", updatedAt = now)
        if (copy == null) return expected
        if (plain(copy) != plain(expected)) throw BackupError("A note from this backup has already been changed here.")
        if (recordingHash != null && localRecording(copy) == null) return copy.copy(updatedAt = now)
        if (recordingHash != null && localRecording(copy) != recordingHash) throw BackupError("A recording from this backup has already been changed here.")
        return if (copy.deleted) expected else null
    }

    /** The note as its file tells it, without the things that differ between two equal notes. */
    private fun plain(n: Note) = NoteFile.read(NoteFile.write(NoteDocument(n, emptyList()))).note
        .copy(folderId = n.folderId, updatedAt = 0, deleted = false, audioFile = null)

    private fun copyId(n: Note, recordingHash: String?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val identity = NoteFile.write(NoteDocument(n.copy(updatedAt = 0), emptyList()))
        val hash = digest.digest("$recordingHash\n${n.folderId}\n$identity".toByteArray())
        return ByteBuffer.wrap(hash).run { UUID(getLong(), getLong()) }.toString()
    }
}
