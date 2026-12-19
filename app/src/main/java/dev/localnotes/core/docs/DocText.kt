package dev.localnotes.core.docs

import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

class DocError(message: String) : Exception(message)

/** Pulls the words out of text, Word, PowerPoint and Excel files. PDF needs Android and is handled by the app. */
object DocText {
    private val TEXT = setOf("txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml", "log", "ini", "html", "htm")
    private const val MOST_XML = 20_000_000
    const val MOST_TEXT = 400_000
    private const val MOST_INFLATED = 80_000_000

    fun canRead(name: String) = extension(name) in TEXT + setOf("docx", "pptx", "xlsx", "pdf")
    fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    /** Keep the reader's layout slices small without losing any text. */
    internal fun readerChunks(text: String): List<String> = buildList {
        var start = 0
        while (start < text.length) {
            val limit = minOf(text.length, start + 1400)
            val end = if (limit == text.length) limit else {
                val lineEnd = text.substring(start, limit).lastIndexOf('\n')
                when {
                    lineEnd >= 0 -> start + lineEnd + 1
                    text[limit - 1].isHighSurrogate() && text[limit].isLowSurrogate() -> limit - 1
                    else -> limit
                }
            }
            add(text.substring(start, end))
            start = end
        }
    }

    fun extract(name: String, bytes: ByteArray): String = when (extension(name)) {
        in TEXT -> decode(bytes)
        "docx" -> parts(bytes) { it == "word/document.xml" }.values.joinToString("\n") { paragraphs(it) }
        "pptx" -> parts(bytes) { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }.entries
            .sortedBy { number(it.key) }
            .mapIndexed { i, e -> "## Slide ${i + 1}\n${paragraphs(e.value).trim()}" }.joinToString("\n\n")
        "xlsx" -> sheets(bytes)
        else -> throw DocError("QUASAR can't read this kind of file yet.")
    }.replace("\r\n", "\n").trim().ifEmpty { throw DocError("There is no text in this file.") }

    private fun decode(bytes: ByteArray): String = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, Charsets.UTF_16)
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, Charsets.UTF_16)
        else -> String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private fun number(path: String) = path.filter { it.isDigit() }.toIntOrNull() ?: 0

    private fun parts(bytes: ByteArray, wanted: (String) -> Boolean): Map<String, ByteArray> {
        if (!hasZipEnd(bytes)) throw DocError("This file is damaged.")
        val found = linkedMapOf<String, ByteArray>()
        var inflated = 0L
        var kept = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                val part = ByteArray(32 * 1024)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val out = if (wanted(entry.name)) ByteArrayOutputStream() else null
                    while (true) {
                        val n = zip.read(part)
                        if (n < 0) break
                        inflated += n
                        if (out != null) kept += n
                        if (inflated > MOST_INFLATED || kept > MOST_XML) throw DocError("This file is too big to read here.")
                        out?.write(part, 0, n)
                    }
                    if (out != null && found.put(entry.name, out.toByteArray()) != null) {
                        throw DocError("This file is damaged.")
                    }
                }
            }
        } catch (_: IOException) {
            throw DocError("This file is damaged.")
        } catch (_: IllegalArgumentException) {
            throw DocError("This file is damaged.")
        }
        if (found.isEmpty()) throw DocError("This file is damaged.")
        return found
    }

    private fun hasZipEnd(bytes: ByteArray): Boolean {
        for (i in bytes.size - 22 downTo maxOf(0, bytes.size - 65_557)) {
            if (bytes[i] != 0x50.toByte() || bytes[i + 1] != 0x4b.toByte() ||
                bytes[i + 2] != 5.toByte() || bytes[i + 3] != 6.toByte()) continue
            val comment = (bytes[i + 20].toInt() and 255) + ((bytes[i + 21].toInt() and 255) shl 8)
            if (i + 22 + comment == bytes.size) return true
        }
        return false
    }

    private fun parse(xml: ByteArray, handler: Reader) {
        try {
            val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
            parser.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
            parser.parse(ByteArrayInputStream(xml), handler)
        } catch (_: SAXException) {
            throw DocError("This file is damaged.")
        } catch (_: IOException) {
            throw DocError("This file is damaged.")
        }
    }

    private abstract class Reader : DefaultHandler2() {
        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            throw SAXException("Office files must not contain a document type.")
        }
    }

    /** Word and PowerPoint both keep words in "t", paragraphs in "p". */
    private fun paragraphs(xml: ByteArray): String {
        val out = StringBuilder()
        parse(xml, object : Reader() {
            var inText = false
            override fun startElement(uri: String, local: String, q: String, a: Attributes) {
                when (local) {
                    "t" -> inText = true
                    "tab" -> if (out.isNotEmpty() && out.last() != '\n') out.append('\t')
                    "br" -> out.append('\n')
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { if (inText) out.appendRange(ch, start, start + length) }
            override fun endElement(uri: String, local: String, q: String) {
                when (local) { "t" -> inText = false; "p" -> out.append('\n') }
            }
        })
        return out.toString()
    }

    private fun sheets(bytes: ByteArray): String {
        val files = parts(bytes) { it == "xl/sharedStrings.xml" || it.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
        val shared = files["xl/sharedStrings.xml"]?.let(::sharedStrings).orEmpty()
        val sheets = files.filterKeys { it.startsWith("xl/worksheets/") }.entries.sortedBy { number(it.key) }
        return buildString {
            for ((i, entry) in sheets.withIndex()) {
                if (isNotEmpty()) append("\n\n")
                if (sheets.size > 1) append("## Sheet ${i + 1}\n")
                append(rows(entry.value, shared))
                if (length > MOST_TEXT) break
            }
        }
    }

    private fun sharedStrings(xml: ByteArray): List<String> {
        val out = mutableListOf<String>()
        parse(xml, object : Reader() {
            val text = StringBuilder()
            var inText = false
            override fun startElement(uri: String, local: String, q: String, a: Attributes) {
                if (local == "si") text.clear()
                if (local == "t") inText = true
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { if (inText) text.appendRange(ch, start, start + length) }
            override fun endElement(uri: String, local: String, q: String) {
                if (local == "t") inText = false
                if (local == "si") out += text.toString()
            }
        })
        return out
    }

    private fun rows(xml: ByteArray, shared: List<String>): String {
        val out = StringBuilder()
        parse(xml, object : Reader() {
            val value = StringBuilder()
            val row = sortedMapOf<Int, String>()
            var type = ""
            var column = 0
            var inValue = false
            override fun startElement(uri: String, local: String, q: String, a: Attributes) {
                when (local) {
                    "row" -> { row.clear(); column = -1 }
                    "c" -> {
                        type = a.getValue("t").orEmpty()
                        val letters = a.getValue("r").orEmpty().takeWhile { it in 'A'..'Z' }
                        column = when {
                            letters.isEmpty() -> column + 1
                            letters.length > 3 -> 200
                            else -> letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1
                        }
                        value.clear()
                    }
                    "v", "t" -> inValue = true
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { if (inValue) value.appendRange(ch, start, start + length) }
            override fun endElement(uri: String, local: String, q: String) {
                when (local) {
                    "v", "t" -> inValue = false
                    "c" -> if (value.isNotEmpty() && column < 200) {
                        row[column] = if (type == "s") value.toString().toIntOrNull()?.let(shared::getOrNull).orEmpty() else value.toString()
                    }
                    "row" -> if (row.isNotEmpty() && out.length <= MOST_TEXT) {
                        for (i in 0..row.lastKey()) {
                            if (i > 0) out.append(" | ")
                            val cell = row[i].orEmpty()
                            out.append(cell, 0, minOf(cell.length, (MOST_TEXT + 1 - out.length).coerceAtLeast(0)))
                            if (out.length > MOST_TEXT) break
                        }
                        out.append('\n')
                    }
                }
            }
        })
        return out.toString()
    }
}
