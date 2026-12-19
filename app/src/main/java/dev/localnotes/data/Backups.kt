package dev.localnotes.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Base64
import dev.localnotes.core.backup.BackupError
import dev.localnotes.core.backup.BackupFile
import dev.localnotes.core.backup.BackupKey
import dev.localnotes.core.backup.RestorePlan
import dev.localnotes.core.model.Folder
import dev.localnotes.core.sync.NoteDocument
import dev.localnotes.core.sync.NoteFile
import dev.localnotes.voice.audioDir
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class RestoreResult(val added: Int, val alreadyHere: Int)

class Backups(private val context: Context, private val repo: NotesRepository, private val settings: SettingsStore) {
    private val lock = Mutex()
    private val copies = context.getSharedPreferences("backup_copies", Context.MODE_PRIVATE)

    val ready get() = settings.state.value.backupUri.isNotBlank() && settings.secrets.has(Secret.BACKUP_KEY)

    suspend fun setPassword(password: String) = lock.withLock {
        if (password.isBlank()) throw BackupError("Enter a backup password first.")
        withContext(Dispatchers.IO) {
            val key = BackupFile.newKey(password)
            val stored = key.salt + key.bytes
            try {
                settings.secrets.set(Secret.BACKUP_KEY, Base64.encodeToString(stored, Base64.NO_WRAP))
            } finally {
                key.bytes.fill(0)
                stored.fill(0)
            }
            settings.update { it.copy(lastBackup = 0) }
        }
    }

    /** While opening the app, back up at most once a day. */
    suspend fun daily() {
        try {
            lock.withLock {
                if (ready && System.currentTimeMillis() - settings.state.value.lastBackup >= DAY) save()
            }
        } catch (_: BackupError) {
            // save() leaves the reason in Settings.
        }
    }

    suspend fun backUp() = lock.withLock { save() }

    private suspend fun save() = withContext(Dispatchers.IO) {
        try {
            val target = settings.state.value.backupUri
            val started = System.currentTimeMillis()
            write(target)
            settings.update {
                if (it.backupUri == target) it.copy(lastBackup = started, backupProblem = "") else it
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val why = when (e) {
                is SecurityException -> "QUASAR may no longer use that folder. Pick it again."
                is BackupError -> e.message.orEmpty()
                else -> "Couldn't save the backup. Check the folder and available space."
            }
            settings.update { it.copy(backupProblem = why) }
            throw BackupError(why).apply { initCause(e) }
        }
    }

    private suspend fun write(target: String) {
        if (target.isBlank()) throw BackupError("Pick a backup folder first.")
        val stored = Base64.decode(settings.secrets.get(Secret.BACKUP_KEY), Base64.NO_WRAP)
        if (stored.size != 48) throw BackupError("Set a backup password first.")
        val key = BackupKey(stored.copyOf(16), stored.copyOfRange(16, 48))
        stored.fill(0)
        val file = File.createTempFile("backup", null, context.cacheDir)
        try {
            file.outputStream().buffered().use { out ->
                ZipOutputStream(BackupFile.encrypt(key, out).buffered()).use { pack(it) }
            }
            file.inputStream().buffered().use { BackupFile.decrypt(key, it).copyTo(OutputStream.nullOutputStream()) }
            val name = "QUASAR ${LocalDateTime.now().format(STAMP)} ${UUID.randomUUID()}"
            send(file, Uri.parse(target), name)
        } finally {
            key.bytes.fill(0)
            file.delete()
        }
    }

    private suspend fun pack(zip: ZipOutputStream) {
        val (notes, folders) = repo.atomically {
            repo.allNotesIncludingDeleted().filterNot { it.deleted }.map { NoteDocument(it, repo.folderPath(it.folderId)) } to repo.allFolders()
        }
        zip.putNextEntry(ZipEntry(FOLDERS))
        val rows = JSONArray()
        for (folder in folders) {
            rows.put(JSONObject().put("id", folder.id).put("name", folder.name)
                .put("parent", folder.parentId ?: JSONObject.NULL).put("created", folder.createdAt))
        }
        zip.write(rows.toString().toByteArray())
        for (doc in notes) {
            val note = doc.note
            zip.putNextEntry(ZipEntry("notes/${NoteFile.fileName(note.id)}"))
            zip.write(NoteFile.write(doc).toByteArray())
            val sound = recording(note.audioFile)?.takeIf { it.isFile } ?: continue
            zip.putNextEntry(ZipEntry("audio/${note.id}.wav"))
            sound.inputStream().use { it.copyTo(zip) }
        }
    }

    private fun send(file: File, tree: Uri, name: String) {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val part = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", "$name.part")
            ?: throw BackupError("Couldn't save in that folder.")
        val finished = try {
            resolver.openOutputStream(part, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw BackupError("Couldn't save in that folder.")
            val expected = file.inputStream().use { hash(it) }
            val written = resolver.openInputStream(part)?.use { hash(it, file.length()) }
            if (expected != written) throw BackupError("The saved copy is incomplete. Try again.")
            DocumentsContract.renameDocument(resolver, part, "$name.quasar")
                ?: throw BackupError("This folder couldn't finish saving the backup. Try another folder.")
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, part) }
            throw e
        }

        // A provider can reuse a document ID, so also match the file's original random header.
        val records = JSONObject(copies.getString(tree.toString(), "{}") ?: "{}")
        val id = DocumentsContract.getDocumentId(finished)
        val stamp = file.inputStream().use { mark(it) }
        records.put(id, JSONObject().put("started", System.currentTimeMillis()).put("mark", stamp))
        val history = records.keys().asSequence().sortedByDescending { records.getJSONObject(it).getLong("started") }.toList()
        for (old in history.drop(KEEP)) {
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, old)
            val saved = records.getJSONObject(old).getString("mark")
            val removed = try {
                val actual = resolver.openInputStream(uri)?.use { mark(it) }
                actual != saved || DocumentsContract.deleteDocument(resolver, uri)
            } catch (_: FileNotFoundException) {
                true
            } catch (_: Exception) {
                false
            }
            if (removed) records.remove(old)
        }
        copies.edit().putString(tree.toString(), records.toString()).apply()
    }

    private fun mark(input: InputStream) = Base64.encodeToString(input.readNBytes(BackupFile.HEADER_BYTES), Base64.NO_WRAP)

    /** Reads and checks the whole file before changing anything here. */
    suspend fun restore(uri: Uri, password: String): RestoreResult = lock.withLock {
        withContext(Dispatchers.IO) {
            val sounds = File(context.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
            try {
                val archive = read(uri, password, sounds)
                apply(archive, sounds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupError) {
                throw e
            } catch (e: Exception) {
                throw BackupError("Couldn't restore this backup. Check the file and available space.").apply { initCause(e) }
            } finally {
                sounds.deleteRecursively()
            }
        }
    }

    private data class Archive(val notes: List<NoteDocument>, val folders: Collection<Folder>)

    private fun read(uri: Uri, password: String, sounds: File): Archive {
        val docs = linkedMapOf<String, NoteDocument>()
        val entries = mutableSetOf<String>()
        var folders: List<Folder>? = null
        val input = context.contentResolver.openInputStream(uri) ?: throw BackupError("Couldn't open that file.")
        input.buffered().use {
            BackupFile.decrypt(password, it).use { plain ->
                ZipInputStream(KeepOpen(plain)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (!entries.add(entry.name)) damaged()
                        val sound = SOUND.matchEntire(entry.name)
                        when {
                            sound != null -> File(sounds, sound.groupValues[1]).outputStream().use { out ->
                                RestorePlan.copyAudio(zip, out)
                            }
                            entry.name == FOLDERS -> folders = readFolders(readText(zip, 8_000_000))
                            entry.name.startsWith("notes/") -> {
                                val doc = NoteFile.read(readText(zip, 2_000_000))
                                val id = NoteFile.idFromFileName(entry.name) ?: damaged()
                                if (id != doc.note.id || entry.name != "notes/${NoteFile.fileName(id)}" || doc.note.deleted) damaged()
                                docs[id] = doc
                            }
                            else -> damaged()
                        }
                    }
                }
                // ZipInputStream stops before the end of the file. Authenticate all remaining pieces too.
                plain.copyTo(OutputStream.nullOutputStream())
            }
        }
        if (entries.isEmpty() || sounds.listFiles().orEmpty().any { it.nameWithoutExtension !in docs }) damaged()
        val folderList = folders
        val allFolders = (folderList ?: docs.values.flatMap { it.folderPath }.distinctBy { it.id }).associateBy { it.id }
        if (folderList != null && allFolders.size != folderList.size) damaged()
        RestorePlan.checkFolders(allFolders)
        if (docs.values.any { it.note.folderId != null && it.note.folderId !in allFolders }) damaged()
        return Archive(docs.values.toList(), allFolders.values)
    }

    private fun readFolders(text: String): List<Folder> {
        val rows = JSONArray(text)
        return (0 until rows.length()).map {
            val row = rows.getJSONObject(it)
            Folder(row.getString("id"), row.getString("name"), if (row.isNull("parent")) null else row.getString("parent"), row.getLong("created"))
        }
    }

    private suspend fun apply(archive: Archive, sounds: File): RestoreResult = withContext(NonCancellable) {
        val made = mutableListOf<File>()
        var added = 0
        val now = System.currentTimeMillis()
        try {
            repo.atomically {
                repo.ensureFolders(archive.folders.toList())
                for (doc in archive.notes) {
                    val sound = File(sounds, "${doc.note.id}.wav").takeIf { it.isFile }
                    val digest = sound?.inputStream()?.use { hash(it) }
                    val note = RestorePlan.toSave(doc.note, now, digest, { n ->
                        recording(n.audioFile)?.takeIf { it.isFile }?.inputStream()?.use { hash(it) }
                    }, repo::get) ?: continue
                    val place = sound?.let {
                        File(audioDir(context), "${UUID.randomUUID()}.wav").also { target ->
                            made += target
                            it.copyTo(target)
                        }
                    }
                    val audio = place?.name ?: repo.get(note.id)?.audioFile
                    repo.putFromBackup(note.copy(audioFile = audio))
                    added++
                }
            }
        } catch (e: Exception) {
            made.forEach { it.delete() }
            throw e
        }
        RestoreResult(added, archive.notes.size - added)
    }

    private fun recording(name: String?) = name?.takeIf { File(it).name == it }?.let { File(audioDir(context), it) }

    private fun hash(input: InputStream, max: Long = Long.MAX_VALUE): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(65536)
        var count = 0L
        while (true) {
            val read = input.read(bytes)
            if (read < 0) break
            count += read
            if (count > max) damaged()
            digest.update(bytes, 0, read)
        }
        return Base64.encodeToString(digest.digest(), Base64.NO_WRAP)
    }

    private fun readText(input: InputStream, limit: Int): String {
        val bytes = input.readNBytes(limit + 1)
        if (bytes.size > limit) damaged()
        return bytes.toString(Charsets.UTF_8)
    }

    private fun damaged(): Nothing = throw BackupError("This backup is damaged.")

    private class KeepOpen(input: InputStream) : FilterInputStream(input) { override fun close() = Unit }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
        const val KEEP = 7
        const val FOLDERS = "folders.json"
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss")
        val SOUND = Regex("audio/([0-9a-fA-F-]{8,64}\\.wav)")
    }
}
