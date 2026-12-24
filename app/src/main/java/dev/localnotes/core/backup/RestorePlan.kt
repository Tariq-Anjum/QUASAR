package dev.localnotes.core.backup

import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.sync.NoteDocument
import dev.localnotes.core.sync.NoteFile
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

/** Decides what restoring one note does. It never overwrites something different, and doing it twice changes nothing. */
object RestorePlan {
    // 4 GiB is the most a WAV file can hold, so no real recording can block a restore.
    internal fun copyAudio(input: InputStream, output: OutputStream, limit: Long = 4L * 1024 * 1024 * 1024) {
        val buffer = ByteArray(64 * 1024)
        var remaining = limit
        while (true) {
            val size = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining + 1).toInt())
            if (size < 0) return
            if (size > remaining) throw BackupError("A recording in this backup is too large to restore.")
            output.write(buffer, 0, size)
            remaining -= size
        }
    }

    internal fun checkFolders(folders: Map<String, Folder>) {
        val checked = mutableSetOf<String>()
        for (start in folders.keys) {
            val path = mutableSetOf<String>()
            var id: String? = start
            while (id != null && id !in checked) {
                val folder = folders[id] ?: throw BackupError("This backup is damaged.")
                if (!path.add(id)) throw BackupError("This backup is damaged.")
                id = folder.parentId
            }
            checked.addAll(path)
        }
    }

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

        // A copy that was changed after an earlier restore stays as it is; the next free one is used.
        var attempt = 0
        while (true) {
            val id = copyId(saved, recordingHash, attempt++)
            val expected = saved.copy(id = id, title = "${saved.title.ifBlank { saved.type.label }} (from backup)", updatedAt = now)
            val copy = local(id) ?: return expected
            if (copy.deleted && copy.isBlank) return expected
            if (plain(copy) != plain(expected)) continue
            val recording = if (recordingHash == null) null else localRecording(copy)
            if (recording != null && recording != recordingHash) continue
            return if (copy.deleted || recording != recordingHash) expected else null
        }
    }

    /** The note as its file tells it, without the things that differ between two equal notes. */
    private fun plain(n: Note) = NoteFile.read(NoteFile.write(NoteDocument(n, emptyList()))).note
        .copy(folderId = n.folderId, updatedAt = 0, deleted = false, audioFile = null)

    private fun copyId(n: Note, recordingHash: String?, attempt: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val identity = NoteFile.write(NoteDocument(n.copy(updatedAt = 0), emptyList()))
        val hash = digest.digest("$recordingHash\n${n.folderId}\n$identity${if (attempt == 0) "" else "\n$attempt"}".toByteArray())
        return ByteBuffer.wrap(hash).run { UUID(getLong(), getLong()) }.toString()
    }
}
