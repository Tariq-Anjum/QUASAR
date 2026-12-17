package dev.localnotes.core.content

/** Checklists and to-dos are stored as Markdown task lists, so they read well anywhere they sync. */
data class ChecklistItem(val text: String, val done: Boolean = false)

object Checklist {
    private val itemRegex = Regex("^\\s*[-*+]\\s+\\[([ xX])]\\s?(.*)$")

    fun parse(body: String): List<ChecklistItem> =
        body.lines().mapNotNull { line ->
            itemRegex.matchEntire(line)?.let { m ->
                ChecklistItem(text = m.groupValues[2], done = m.groupValues[1] != " ")
            } ?: line.takeIf { it.isNotBlank() }?.let { ChecklistItem(it.trim().removePrefix("- ").trim()) }
        }

    fun serialize(items: List<ChecklistItem>): String =
        items.joinToString("\n") { "- [${if (it.done) "x" else " "}] ${it.text}" }

    fun progress(items: List<ChecklistItem>): Pair<Int, Int> = items.count { it.done } to items.size
}
