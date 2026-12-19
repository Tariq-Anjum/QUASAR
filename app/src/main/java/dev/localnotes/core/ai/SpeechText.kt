package dev.localnotes.core.ai

object SpeechText {
    const val PROMPT_BYTES = 600
    const val FALLBACK_TITLE = "Voice note"

    fun prompt(words: Sequence<String>): String {
        val result = mutableListOf<String>()
        var remaining = PROMPT_BYTES
        for (word in words) {
            val entry = word.replace(Regex("[\\p{Cc}\\s]+"), " ").trim()
            if (entry.isEmpty() || result.any { it.equals(entry, ignoreCase = true) }) continue
            val bytes = entry.toByteArray().size
            if (bytes > 120 || bytes + 2 > remaining) continue
            remaining -= bytes + 2
            result += entry
            if (remaining <= 3) break
        }
        return result.joinToString(", ")
    }

    fun hasWords(transcript: String): Boolean = nonSpeech.replace(transcript, "").any(Char::isLetterOrDigit)

    fun title(transcript: String): String {
        val spoken = transcript.replace(nonSpeech, " ").trim()
        val sentence = spoken.split(sentenceEnd).firstNotNullOfOrNull { line ->
            val words = line.trim().split(spaces).dropWhile { it.trim { c -> !c.isLetterOrDigit() }.lowercase() in fillers }
            words.takeIf { items -> items.any { word -> word.any(Char::isLetterOrDigit) } }
        } ?: return FALLBACK_TITLE
        val result = sentence.take(8).joinToString(" ").trim { !it.isLetterOrDigit() }
        return AiPrompts.fit(result, 72).let {
            if (it == result) it else it.substringBeforeLast(' ', it).trimEnd()
        }.replaceFirstChar { it.titlecase() }.ifBlank { FALLBACK_TITLE }
    }

    private val spaces = Regex("\\s+")
    private val sentenceEnd = Regex("[.!?。！？।]+\\s*|[\\r\\n]+")
    private val nonSpeech = Regex("\\[[^]\\r\\n]*]|\\([^()\\r\\n]*\\)|[♪♫]+")
    private val fillers = setOf("", "um", "uh", "erm", "hmm", "ah", "okay", "ok", "so", "well")
}
