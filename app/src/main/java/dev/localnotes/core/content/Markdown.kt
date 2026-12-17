package dev.localnotes.core.content

/**
 * A small Markdown reader covering what notes use: headings, lists, task items,
 * quotes, code blocks, rules, tables, and inline bold, italic, code and links.
 * The UI turns these blocks into styled text.
 */
sealed interface MdBlock {
    data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock
    data class Paragraph(val spans: List<MdSpan>) : MdBlock
    data class Bullet(val indent: Int, val spans: List<MdSpan>) : MdBlock
    data class Numbered(val indent: Int, val number: String, val spans: List<MdSpan>) : MdBlock
    data class Task(val indent: Int, val done: Boolean, val spans: List<MdSpan>) : MdBlock
    data class Quote(val spans: List<MdSpan>) : MdBlock
    data class Code(val text: String) : MdBlock
    data class Table(val header: List<List<MdSpan>>, val rows: List<List<List<MdSpan>>>) : MdBlock
    data object Rule : MdBlock
}

data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val url: String? = null,
)

object Markdown {
    private val heading = Regex("^(#{1,6})\\s+(.*)$")
    private val task = Regex("^(\\s*)[-*+]\\s+\\[([ xX])]\\s?(.*)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val numbered = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val tableSep = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    fun parse(text: String): List<MdBlock> {
        val lines = text.replace("\r\n", "\n").split("\n")
        val out = mutableListOf<MdBlock>()
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out += MdBlock.Paragraph(inline(para.toString().trim()))
            para.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            when {
                line.trimStart().startsWith("```") -> {
                    flush()
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                        code.appendLine(lines[i]); i++
                    }
                    out += MdBlock.Code(code.toString().trimEnd('\n'))
                }
                line.isBlank() -> flush()
                rule.matches(line) -> { flush(); out += MdBlock.Rule }
                heading.matches(line) -> {
                    flush()
                    val m = heading.matchEntire(line)!!
                    out += MdBlock.Heading(m.groupValues[1].length, inline(m.groupValues[2]))
                }
                line.trimStart().startsWith("|") && i + 1 < lines.size && tableSep.matches(lines[i + 1]) -> {
                    flush()
                    val header = cells(line)
                    i += 2
                    val rows = mutableListOf<List<List<MdSpan>>>()
                    while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                        rows += cells(lines[i]); i++
                    }
                    out += MdBlock.Table(header, rows)
                    continue
                }
                task.matches(line) -> {
                    flush()
                    val m = task.matchEntire(line)!!
                    out += MdBlock.Task(m.groupValues[1].length / 2, m.groupValues[2] != " ", inline(m.groupValues[3]))
                }
                bullet.matches(line) -> {
                    flush()
                    val m = bullet.matchEntire(line)!!
                    out += MdBlock.Bullet(m.groupValues[1].length / 2, inline(m.groupValues[2]))
                }
                numbered.matches(line) -> {
                    flush()
                    val m = numbered.matchEntire(line)!!
                    out += MdBlock.Numbered(m.groupValues[1].length / 2, m.groupValues[2], inline(m.groupValues[3]))
                }
                line.trimStart().startsWith(">") -> {
                    flush()
                    out += MdBlock.Quote(inline(line.trimStart().removePrefix(">").trim()))
                }
                else -> {
                    if (para.isNotEmpty()) para.append(if (line.endsWith("  ")) "\n" else " ")
                    para.append(line.trimEnd())
                }
            }
            i++
        }
        flush()
        return out
    }

    private fun cells(line: String): List<List<MdSpan>> =
        line.trim().removePrefix("|").removeSuffix("|")
            .split(Regex("(?<!\\\\)\\|")).map { inline(it.trim().replace("\\|", "|")) }

    /** Inline parser: **bold**, __bold__, *italic*, _italic_, ~~strike~~, `code`, [text](url). */
    fun inline(text: String): List<MdSpan> {
        val out = mutableListOf<MdSpan>()
        val buf = StringBuilder()
        var bold = false
        var italic = false
        var strike = false
        fun emit() {
            if (buf.isNotEmpty()) out += MdSpan(buf.toString(), bold, italic, strike = strike)
            buf.clear()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length -> { buf.append(text[i + 1]); i += 2; continue }
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i) {
                        emit(); out += MdSpan(text.substring(i + 1, end), code = true); i = end + 1; continue
                    }
                }
                c == '[' -> {
                    val close = text.indexOf("](", i)
                    val end = if (close > 0) text.indexOf(')', close) else -1
                    if (close > i && end > close) {
                        emit()
                        out += MdSpan(text.substring(i + 1, close), bold, italic, strike = strike, url = text.substring(close + 2, end))
                        i = end + 1; continue
                    }
                }
                text.startsWith("**", i) || text.startsWith("__", i) -> { emit(); bold = !bold; i += 2; continue }
                text.startsWith("~~", i) -> { emit(); strike = !strike; i += 2; continue }
                (c == '*' || c == '_') && isItalicMarker(text, i) -> { emit(); italic = !italic; i++; continue }
            }
            buf.append(c)
            i++
        }
        emit()
        return out
    }

    // A lone '_' inside a word (snake_case) is not emphasis.
    private fun isItalicMarker(text: String, i: Int): Boolean {
        if (text[i] == '*') return true
        val before = text.getOrNull(i - 1)
        val after = text.getOrNull(i + 1)
        return !(before?.isLetterOrDigit() == true && after?.isLetterOrDigit() == true)
    }

    /** Plain text with the markers removed, for previews and AI prompts. */
    fun plain(text: String): String = parse(text).joinToString("\n") { b ->
        when (b) {
            is MdBlock.Heading -> b.spans.text()
            is MdBlock.Paragraph -> b.spans.text()
            is MdBlock.Bullet -> "• " + b.spans.text()
            is MdBlock.Numbered -> "${b.number}. " + b.spans.text()
            is MdBlock.Task -> (if (b.done) "☑ " else "☐ ") + b.spans.text()
            is MdBlock.Quote -> b.spans.text()
            is MdBlock.Code -> b.text
            is MdBlock.Table -> (listOf(b.header) + b.rows).joinToString("\n") { r -> r.joinToString("  ") { it.text() } }
            MdBlock.Rule -> ""
        }
    }

    private fun List<MdSpan>.text() = joinToString("") { it.text }
}
