package dev.localnotes.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.localnotes.core.sync.NoteFile
import dev.localnotes.core.sync.SyncProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Syncs to any folder picked with Android's file picker. Google Drive, Dropbox and OneDrive
 * all show up in that picker when their apps are installed, so this one provider covers them.
 * Each note is one Markdown file; the file's last-changed time is its revision.
 * A file without a time gets a new revision every time, so it is always read and compared.
 */
class FolderSyncProvider(
    private val context: Context,
    private val treeUri: Uri,
    label: String,
) : SyncProvider {
    override val key = "folder:$treeUri"
    override val displayName = label.ifBlank { "Folder" }
    private val resolver get() = context.contentResolver

    private data class Entry(val documentId: String, val name: String, val modified: Long?)

    private fun treeDocId() = DocumentsContract.getTreeDocumentId(treeUri)

    private fun children(): List<Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId())
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = mutableListOf<Entry>()
        resolver.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) out += Entry(c.getString(0), c.getString(1) ?: "", if (c.isNull(2)) null else c.getLong(2))
        }
        return out
    }

    private var cache: Map<String, Entry> = emptyMap()

    override suspend fun list(): Map<String, String> = withContext(Dispatchers.IO) {
        cache = children().mapNotNull { e -> NoteFile.idFromFileName(e.name)?.let { it to e } }.toMap()
        cache.mapValues { rev(it.value.modified) }
    }

    override suspend fun read(noteId: String): String = withContext(Dispatchers.IO) {
        val e = cache[noteId] ?: error("No file for $noteId")
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, e.documentId)
        resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
    }

    override suspend fun write(noteId: String, content: String, currentRev: String?): String = withContext(Dispatchers.IO) {
        val existing = cache[noteId]
        val uri = if (existing != null) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, existing.documentId)
        } else {
            val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId())
            DocumentsContract.createDocument(resolver, parent, "text/markdown", NoteFile.fileName(noteId))
                ?: error("Couldn't create a file in ${displayName}")
        }
        resolver.openOutputStream(uri, "wt")!!.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        // Read back the new modified time so the next sync sees no change.
        val cols = arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val modified = resolver.query(uri, cols, null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
        val docId = DocumentsContract.getDocumentId(uri)
        cache = cache + (noteId to Entry(docId, NoteFile.fileName(noteId), modified))
        rev(modified)
    }

    private fun rev(modified: Long?) = modified?.toString() ?: "unknown-${System.nanoTime()}"
}
