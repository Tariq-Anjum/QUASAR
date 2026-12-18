package dev.localnotes.data

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import dev.localnotes.core.docs.DocError
import dev.localnotes.core.docs.DocText
import dev.localnotes.system.Termux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.InputStream

/** A document's words, ready to read, save as a note or ask about. */
data class Doc(val name: String, val text: String)

data class CloudFile(val path: String, val name: String, val folder: Boolean, val size: Long)

/**
 * Reads documents without changing them. Google Drive comes through Android's own file picker; OneDrive,
 * which hides its files from other apps, comes through rclone in Termux with a read-only sign-in.
 */
class Documents(private val context: Context, private val termux: Termux) {

    suspend fun open(uri: Uri): Doc = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "Document"
        val type = resolver.getType(uri).orEmpty()
        // Google's own Docs, Sheets and Slides aren't files: Drive hands over an Office copy instead.
        if (type.startsWith("application/vnd.google-apps")) {
            val offered = resolver.getStreamTypes(uri, "*/*").orEmpty()
            val (mime, ending) = COPIES.firstOrNull { it.first in offered } ?: throw DocError("Google Drive can't share this kind of file.")
            val bytes = resolver.openTypedAssetFileDescriptor(uri, mime, null)?.use { it.createInputStream().use(::limited) }
                ?: throw DocError("Couldn't open this file.")
            return@withContext Doc(name, read("copy.$ending", bytes))
        }
        val bytes = resolver.openInputStream(uri)?.use(::limited) ?: throw DocError("Couldn't open this file.")
        val named = if (DocText.canRead(name)) name else "$name." + (ENDINGS[type] ?: if (type.startsWith("text/")) "txt" else "")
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
        if (!saved.exists() || System.currentTimeMillis() - saved.lastModified() > 24 * 60 * 60 * 1000) {
            val part = File(context.cacheDir, "onedrive-names.part")
            termux.run("index", "", "", 300) { input -> part.outputStream().use { input.copyTo(it) } }
            part.renameTo(saved)
        }
        val wanted = words.trim().lowercase().split(Regex("\\s+"))
        parse(saved.readText(), "").filter { f -> wanted.all { it in f.path.lowercase() } }.sortedBy { it.name.lowercase() }.take(200)
    }

    private fun parse(json: String, parent: String): List<CloudFile> {
        val list = JSONArray(json.ifBlank { "[]" })
        return (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            CloudFile(listOf(parent, o.getString("Path")).filter { it.isNotEmpty() }.joinToString("/"), o.getString("Name"), o.optBoolean("IsDir"), o.optLong("Size"))
        }
    }

    private fun read(name: String, bytes: ByteArray): String {
        val text = if (DocText.extension(name) == "pdf") pdf(bytes) else try {
            DocText.extract(name, bytes)
        } catch (_: org.xml.sax.SAXException) {
            throw DocError("This file is damaged.")
        }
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
        } catch (e: java.io.IOException) {
            throw DocError("This PDF is damaged.").apply { initCause(e) }
        } finally {
            file.delete()
        }
    }

    private fun limited(input: InputStream): ByteArray =
        input.readNBytes(MOST + 1).also { if (it.size > MOST) throw DocError(TOO_BIG) }

    private companion object {
        const val MOST = 40_000_000
        const val MOST_TEXT = 400_000 // one note has to fit Android's 2 MB database window
        const val TOO_BIG = "This file is bigger than 40 MB, too big to read here."
        const val OFFICE = "application/vnd.openxmlformats-officedocument."
        val ENDINGS = mapOf(
            "${OFFICE}wordprocessingml.document" to "docx", "${OFFICE}spreadsheetml.sheet" to "xlsx",
            "${OFFICE}presentationml.presentation" to "pptx", "application/pdf" to "pdf", "application/json" to "json",
        )
        val COPIES = ENDINGS.entries.take(3).map { it.key to it.value } + ("application/pdf" to "pdf") + ("text/plain" to "txt")
    }
}
