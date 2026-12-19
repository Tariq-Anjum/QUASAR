package dev.localnotes.data

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import dev.localnotes.core.docs.DocError
import dev.localnotes.core.docs.DocText
import dev.localnotes.system.ResponseTooLarge
import dev.localnotes.system.Termux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.io.IOException

/** A document's words, ready to read, save as a note or ask about. */
data class Doc(val name: String, val text: String)

data class CloudFile(val path: String, val name: String, val folder: Boolean, val size: Long)

/**
 * Reads documents without changing them. Google Drive comes through Android's own file picker; OneDrive,
 * which hides its files from other apps, comes through rclone in Termux with a read-only sign-in.
 */
class Documents(private val context: Context, private val termux: Termux) {
    private val indexLock = Mutex()

    suspend fun open(uri: Uri): Doc = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var virtual = false
        val name = resolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val size = c.getColumnIndex(OpenableColumns.SIZE)
            if (size >= 0 && !c.isNull(size) && c.getLong(size) > MOST) throw DocError(TOO_BIG)
            val flags = c.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
            virtual = flags >= 0 && c.getInt(flags) and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT != 0
            c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(c::getString)
        } ?: "Document"
        val type = resolver.getType(uri).orEmpty()
        // Google Docs, Sheets and Slides are virtual documents. Request an exported copy.
        if (virtual || type.startsWith("application/vnd.google-apps.")) {
            val offered = resolver.getStreamTypes(uri, "*/*").orEmpty()
            val candidates = if (offered.isEmpty()) COPIES.filter { it.second == GOOGLE[type] } else COPIES.filter { it.first in offered }
            for ((mime, ending) in candidates) {
                val bytes = try {
                    resolver.openTypedAssetFileDescriptor(uri, mime, null)?.use { it.createInputStream().use(::limited) }
                } catch (_: java.io.FileNotFoundException) {
                    null
                } catch (e: ResponseTooLarge) {
                    throw e
                } catch (e: IOException) {
                    val message = if (mime.startsWith(OFFICE)) "This file is damaged." else "Couldn't read this file."
                    throw DocError(message).apply { initCause(e) }
                }
                if (bytes != null) return@withContext Doc(name, read("copy.$ending", bytes))
            }
            throw DocError("Google Drive couldn't share a readable copy of this file.")
        }
        val named = if (DocText.canRead(name)) name else "$name." + (ENDINGS[type] ?: if (type.startsWith("text/")) "txt" else "")
        if (!DocText.canRead(named)) throw DocError("QUASAR can't read this kind of file yet.")
        val bytes = resolver.openInputStream(uri)?.use(::limited) ?: throw DocError("Couldn't open this file.")
        Doc(name, read(named, bytes))
    }

    suspend fun openOneDrive(file: CloudFile): Doc {
        if (!DocText.canRead(file.name)) throw DocError("QUASAR can't read this kind of file yet.")
        if (file.size > MOST) throw DocError(TOO_BIG)
        val bytes = termux.run("get", file.path, "", 120, ::limited)
        return Doc(file.name, withContext(Dispatchers.IO) { read(file.name, bytes) })
    }

    suspend fun oneDriveFolder(path: String): List<CloudFile> = parse(termux.text("list", path), path)
        .sortedWith(compareByDescending<CloudFile> { it.folder }.thenBy { it.name.lowercase() })

    /** Every file name in OneDrive, fetched once a day and kept on the phone so searching is quick. */
    suspend fun oneDriveSearch(words: String): List<CloudFile> = withContext(Dispatchers.IO) {
        val saved = File(context.cacheDir, "onedrive-names.json")
        if (!saved.exists() || System.currentTimeMillis() - saved.lastModified() > DAY) {
            indexLock.withLock {
                if (!saved.exists() || System.currentTimeMillis() - saved.lastModified() > DAY) {
                    val json = termux.text("index", seconds = 300)
                    parse(json, "")
                    val part = File.createTempFile("onedrive-names", ".part", context.cacheDir)
                    try {
                        part.writeText(json)
                        if (!part.renameTo(saved)) throw DocError("Couldn't save the OneDrive list.")
                    } finally {
                        part.delete()
                    }
                }
            }
        }
        val wanted = words.trim().lowercase().split(Regex("\\s+"))
        parse(saved.readText(), "").filter { f -> wanted.all { it in f.path.lowercase() } }.sortedBy { it.name.lowercase() }.take(200)
    }

    private fun parse(json: String, parent: String): List<CloudFile> = try {
        val list = JSONArray(json.ifBlank { "[]" })
        (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            CloudFile(listOf(parent, o.getString("Path")).filter { it.isNotEmpty() }.joinToString("/"), o.getString("Name"), o.optBoolean("IsDir"), o.optLong("Size"))
        }
    } catch (_: org.json.JSONException) {
        throw DocError("OneDrive gave QUASAR a list it couldn't read.")
    }

    private fun read(name: String, bytes: ByteArray): String {
        val text = if (DocText.extension(name) == "pdf") pdf(bytes) else DocText.extract(name, bytes)
        return if (text.length <= MOST_TEXT) text else text.take(MOST_TEXT) + "\n\n(The rest is too long to show here.)"
    }

    private fun pdf(bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT < 35) throw DocError("Reading PDFs needs Android 15 or newer.")
        val file = File.createTempFile("doc", ".pdf", context.cacheDir)
        try {
            file.writeBytes(bytes)
            val out = StringBuilder()
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                for (i in 0 until pdf.pageCount) {
                    pdf.openPage(i).use { page -> page.textContents.forEach { out.append(it.text).append('\n') } }
                    if (out.length > MOST_TEXT) break
                }
            }
            return out.toString().trim().ifEmpty { throw DocError("This PDF is a picture of a page, so there is no text to read.") }
        } catch (_: SecurityException) {
            throw DocError("This PDF is locked with a password.")
        } catch (e: IOException) {
            throw DocError("This PDF is damaged.").apply { initCause(e) }
        } finally {
            file.delete()
        }
    }

    private fun limited(input: InputStream): ByteArray =
        input.readNBytes(MOST + 1).also { if (it.size > MOST) throw ResponseTooLarge(TOO_BIG) }

    private companion object {
        const val MOST = 40_000_000
        const val MOST_TEXT = DocText.MOST_TEXT // one note has to fit Android's 2 MB database window
        const val DAY = 24L * 60 * 60 * 1000
        const val TOO_BIG = "This file is bigger than 40 MB, too big to read here."
        const val OFFICE = "application/vnd.openxmlformats-officedocument."
        val ENDINGS = mapOf(
            "${OFFICE}wordprocessingml.document" to "docx", "${OFFICE}spreadsheetml.sheet" to "xlsx",
            "${OFFICE}presentationml.presentation" to "pptx", "application/pdf" to "pdf", "application/json" to "json",
        )
        val GOOGLE = mapOf("application/vnd.google-apps.document" to "docx",
            "application/vnd.google-apps.spreadsheet" to "xlsx", "application/vnd.google-apps.presentation" to "pptx")
        val COPIES = ENDINGS.entries.take(3).map { it.key to it.value } + ("application/pdf" to "pdf") + ("text/plain" to "txt")
    }
}
