package dev.localnotes.core.ai

import org.json.JSONArray
import org.json.JSONObject

/** The AI reply format uses only objects, arrays, strings and null. */
internal class AiJson(private val source: String) {
    private var cursor = 0

    fun read(): JSONObject {
        require(source.length <= AiPrompts.MOST_BYTES)
        val result = value(0) as? JSONObject ?: error("Expected an object")
        require(peek() == null)
        return result
    }

    private fun peek(): Char? {
        while (source.getOrNull(cursor) in whitespace) cursor++
        return source.getOrNull(cursor)
    }

    private fun take(expected: Char): Boolean {
        if (peek() != expected) return false
        cursor++
        return true
    }

    private fun value(depth: Int): Any {
        require(depth <= 6)
        return when (peek()) {
            '{' -> obj(depth + 1)
            '[' -> array(depth + 1)
            '"' -> string()
            'n' -> JSONObject.NULL.also {
                require(source.startsWith("null", cursor))
                cursor += 4
            }
            else -> error("Invalid JSON value")
        }
    }

    private fun obj(depth: Int) = JSONObject().apply {
        check(take('{'))
        if (take('}')) return@apply
        do {
            val key = string()
            require(!has(key) && take(':'))
            put(key, value(depth))
        } while (take(','))
        require(take('}'))
    }

    private fun array(depth: Int) = JSONArray().apply {
        check(take('['))
        if (take(']')) return@apply
        do { put(value(depth)) } while (take(','))
        require(take(']'))
    }

    private fun string(): String {
        require(peek() == '"')
        val start = cursor++
        while (cursor < source.length) {
            when (val c = source[cursor++]) {
                '"' -> return JSONArray("[" + source.substring(start, cursor) + "]").getString(0)
                '\\' -> {
                    val escape = source.getOrNull(cursor++)
                    require(escape != null && escape in "\"\\/bfnrtu")
                    if (escape == 'u') repeat(4) {
                        val hex = source.getOrNull(cursor++)
                        require(hex != null && hex in "0123456789abcdefABCDEF")
                    }
                }
                else -> require(c >= ' ')
            }
        }
        error("Unclosed string")
    }

    private companion object {
        val whitespace = setOf(' ', '\r', '\n', '\t')
    }
}

internal fun JSONObject.fields(vararg names: String) {
    require(keys().asSequence().toSet() == names.toSet())
}

internal fun JSONObject.text(key: String, max: Int, blank: Boolean = false): String =
    (get(key) as? String ?: error("Expected text")).also {
        require(it.length <= max && (blank || it.isNotBlank()))
        require(it.none { c -> c.isISOControl() && c !in "\n\r\t" })
        require(Charsets.UTF_8.newEncoder().canEncode(it))
    }

internal fun JSONObject.strings(key: String, max: Int, size: Int): List<String> {
    val list = getJSONArray(key)
    require(list.length() <= max)
    return List(list.length()) { (list.get(it) as? String ?: error("Expected text")).also { s ->
        require(s.isNotBlank() && s.length <= size && Charsets.UTF_8.newEncoder().canEncode(s))
        require(s.none(Char::isISOControl))
    } }
}
