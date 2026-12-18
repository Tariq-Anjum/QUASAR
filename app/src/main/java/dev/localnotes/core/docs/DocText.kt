package dev.localnotes.core.docs

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

class DocError(message: String) : Exception(message)

/** Pulls the words out of text, Word, PowerPoint and Excel files. PDF needs Android and is handled by the app. */
object DocText {
    private val TEXT = setOf("txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml", "log", "ini", "html", "htm")
    private const val MOST_XML = 40_000_000

    fun canRead(name: String) = extension(name) in TEXT + setOf("docx", "pptx", "xlsx", "pdf")
    fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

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
        val found = linkedMapOf<String, ByteArray>()
        var left = MOST_XML
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!wanted(entry.name)) continue
                val out = java.io.ByteArrayOutputStream()
                val part = ByteArray(32 * 1024)
                while (true) {
                    val n = zip.read(part)
                    if (n < 0) break
                    left -= n
                    if (left < 0) throw DocError("This file is too big to read here.")
                    out.write(part, 0, n)
                }
                found[entry.name] = out.toByteArray()
            }
        }
        if (found.isEmpty()) throw DocError("This file is damaged or locked with a password.")
        return found
    }

    private fun parse(xml: ByteArray, handler: DefaultHandler) =
        SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().parse(ByteArrayInputStream(xml), handler)

    private abstract class Reader : DefaultHandler() {
        // Never follow a link out of the document.
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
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
        return sheets.mapIndexed { i, e ->
            (if (sheets.size > 1) "## Sheet ${i + 1}\n" else "") + rows(e.value, shared)
        }.joinToString("\n\n")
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
                        column = if (letters.isEmpty()) column + 1 else letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1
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
                    "row" -> if (row.isNotEmpty()) out.append((0..row.lastKey()).joinToString(" | ") { row[it].orEmpty() }).append('\n')
                }
            }
        })
        return out.toString()
    }
}
