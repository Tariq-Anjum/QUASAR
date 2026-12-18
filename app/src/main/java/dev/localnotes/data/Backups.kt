package dev.localnotes.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Base64
import dev.localnotes.core.backup.BackupError
import dev.localnotes.core.backup.BackupFile
import dev.localnotes.core.backup.BackupKey
import dev.localnotes.core.backup.RestorePlan
import dev.localnotes.core.sync.NoteDocument
import dev.localnotes.core.sync.NoteFile
import dev.localnotes.voice.audioDir
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class RestoreResult(val added: Int, val alreadyHere: Int)

/**
 * Password-locked backups of every note, folder and recording (not the bin). The file is locked on this phone
 * before Google Drive or any other place sees it, so it is unreadable on the way there and once it is there.
 */
class Backups(private val context: Context, private val repo: NotesRepository, private val settings: SettingsStore) {
    private val lock = Mutex()

    val ready get() = settings.state.value.backupUri.isNotBlank() && settings.secrets.has(Secret.BACKUP_KEY)

    suspend fun setPassword(password: String) = withContext(Dispatchers.Default) {
        val key = BackupFile.newKey(password)
        settings.secrets.set(Secret.BACKUP_KEY, Base64.encodeToString(key.salt + key.bytes, Base64.NO_WRAP))
    }

    /** Once a day at most, and only when something changed. Problems are remembered for the settings page. */
    suspend fun daily() {
        if (!ready || System.currentTimeMillis() - settings.state.value.lastBackup < DAY) return
        val changed = repo.allNotesIncludingDeleted().maxOfOrNull { it.updatedAt } ?: return
        if (changed > settings.state.value.lastBackup) runCatching { backUp() }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun backUp() = lock.withLock {
        try {
            val started = System.currentTimeMillis() // an edit made meanwhile goes into the next one
            withContext(Dispatchers.IO) { write() }
            settings.update { it.copy(lastBackup = started, backupProblem = "") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val why = if (e is SecurityException) "QUASAR may no longer use that folder. Pick it again." else e.message ?: "Something went wrong."
            settings.update { it.copy(backupProblem = why) }
            throw BackupError(why)
        }
    }

    private suspend fun write() {
        val stored = Base64.decode(settings.secrets.get(Secret.BACKUP_KEY), Base64.NO_WRAP)
        if (stored.size != 48) throw BackupError("Set a backup password first.")
        val key = BackupKey(stored.copyOf(16), stored.copyOfRange(16, 48))
        val file = File.createTempFile("backup", null, context.cacheDir)
        try {
            val started = LocalDateTime.now()
            BackupFile.encrypt(key, file.outputStream().buffered()).use { sealed ->
                ZipOutputStream(sealed.buffered()).use { pack(it) }
            }
            // Open it once before trusting it: a backup that can't be opened is worse than none.
            file.inputStream().buffered().use { input -> ZipInputStream(BackupFile.decrypt(key, input)).use { z -> while (z.nextEntry != null) z.copyTo(Nowhere) } }
            send(file, "QUASAR ${started.format(STAMP)}$ENDING")
        } finally {
            file.delete()
        }
    }

    private suspend fun pack(zip: ZipOutputStream) {
        for (note in repo.allNotesIncludingDeleted().filter { !it.deleted }) {
            zip.putNextEntry(ZipEntry("notes/${NoteFile.fileName(note.id)}"))
            zip.write(NoteFile.write(NoteDocument(note, repo.folderPath(note.folderId))).toByteArray())
            val sound = note.audioFile?.let { File(audioDir(context), it) }?.takeIf { it.exists() } ?: continue
            zip.putNextEntry(ZipEntry("audio/${note.id}.wav"))
            sound.inputStream().use { it.copyTo(zip) }
        }
    }

    private fun send(file: File, name: String) {
        val resolver = context.contentResolver
        val tree = Uri.parse(settings.state.value.backupUri)
        val folder = DocumentsContract.getTreeDocumentId(tree)
        val target = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, folder), "application/octet-stream", name)
            ?: throw BackupError("Couldn't save in that folder.")
        resolver.openOutputStream(target, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: throw BackupError("Couldn't save in that folder.")

        // Keep the newest seven. Only files with our own name pattern are ever removed.
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val ours = mutableListOf<Pair<String, String>>()
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)?.use { c ->
            while (c.moveToNext()) if (OURS.matches(c.getString(1).orEmpty())) ours += c.getString(1) to c.getString(0)
        }
        ours.sortedByDescending { it.first }.drop(KEEP).forEach { (_, id) ->
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
        }
    }

    /** Reads and checks the whole file before changing anything here. */
    suspend fun restore(uri: Uri, password: String): RestoreResult = lock.withLock {
        withContext(Dispatchers.IO) {
            val sounds = File(context.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
            try {
                val docs = mutableListOf<NoteDocument>()
                context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
                    val plain = BackupFile.decrypt(password, input)
                    val zip = ZipInputStream(KeepOpen(plain))
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val sound = SOUND.matchEntire(entry.name)
                        if (sound != null) File(sounds, sound.groupValues[1]).outputStream().use { zip.copyTo(it) }
                        else if (entry.name.startsWith("notes/")) docs += NoteFile.read(zip.readBytes().toString(Charsets.UTF_8))
                    }
                    plain.copyTo(Nowhere) // to the very end, so a cut-off file is noticed
                } ?: throw BackupError("Couldn't open that file.")
                apply(docs, sounds)
            } finally {
                sounds.deleteRecursively()
            }
        }
    }

    private suspend fun apply(docs: List<NoteDocument>, sounds: File): RestoreResult {
        var added = 0
        val now = System.currentTimeMillis()
        for (doc in docs) {
            repo.atomically {
                val note = RestorePlan.toSave(doc.note, now, repo::get) ?: return@atomically
                val sound = File(sounds, "${doc.note.id}.wav").takeIf { it.exists() }
                val place = File(audioDir(context), "${note.id}.wav")
                if (sound != null) sound.copyTo(place, overwrite = true)
                repo.ensureFolders(doc.folderPath)
                repo.putFromSync(if (sound != null) note.copy(audioFile = place.name) else note)
                added++
            }
        }
        return RestoreResult(added, docs.size - added)
    }

    private object Nowhere : java.io.OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    private class KeepOpen(input: InputStream) : FilterInputStream(input) { override fun close() = Unit }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
        const val KEEP = 7
        const val ENDING = ".quasar"
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss")
        val OURS = Regex("QUASAR \\d{4}-\\d{2}-\\d{2} \\d{6}\\.quasar")
        val SOUND = Regex("audio/([0-9a-fA-F-]{8,64}\\.wav)")
    }
}
