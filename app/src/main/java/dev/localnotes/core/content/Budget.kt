package dev.localnotes.core.content

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

enum class EntryKind { INCOME, EXPENSE }

data class BudgetEntry(
    val label: String = "",
    val amount: String = "",
    val kind: EntryKind = EntryKind.EXPENSE,
    val category: String = "",
) {
    val amountValue: BigDecimal get() = amount.trim().replace(",", "").toBigDecimalOrNull() ?: BigDecimal.ZERO
}

data class Budget(val currency: String = "INR", val entries: List<BudgetEntry> = emptyList()) {
    val income: BigDecimal get() = entries.filter { it.kind == EntryKind.INCOME }.sumOf { it.amountValue }
    val expenses: BigDecimal get() = entries.filter { it.kind == EntryKind.EXPENSE }.sumOf { it.amountValue }
    val balance: BigDecimal get() = income - expenses

    fun byCategory(): Map<String, BigDecimal> =
        entries.filter { it.kind == EntryKind.EXPENSE }
            .groupBy { it.category.ifBlank { "Other" } }
            .mapValues { (_, list) -> list.sumOf { it.amountValue } }

    fun toJson(): String = JSONObject()
        .put("currency", currency)
        .put("entries", JSONArray().apply {
            entries.forEach {
                put(JSONObject().put("label", it.label).put("amount", it.amount)
                    .put("kind", it.kind.name.lowercase()).put("category", it.category))
            }
        }).toString()

    /** Readable Markdown table, kept in the note body so search and synced files show the figures. */
    fun toMarkdown(): String = buildString {
        appendLine("| Item | Category | Type | Amount ($currency) |")
        appendLine("|---|---|---|---:|")
        entries.forEach {
            appendLine("| ${it.label.cell()} | ${it.category.cell()} | ${it.kind.name.lowercase()} | ${it.amountValue.toPlainString()} |")
        }
        appendLine()
        appendLine("**Income:** ${income.toPlainString()}  ")
        appendLine("**Expenses:** ${expenses.toPlainString()}  ")
        append("**Balance:** ${balance.toPlainString()}")
    }

    companion object {
        fun fromJson(json: String): Budget {
            if (json.isBlank()) return Budget()
            return runCatching {
                val o = JSONObject(json)
                val arr = o.optJSONArray("entries") ?: JSONArray()
                Budget(
                    currency = o.optString("currency", "INR"),
                    entries = (0 until arr.length()).map { i ->
                        val e = arr.getJSONObject(i)
                        BudgetEntry(
                            label = e.optString("label"),
                            amount = e.optString("amount"),
                            kind = if (e.optString("kind") == "income") EntryKind.INCOME else EntryKind.EXPENSE,
                            category = e.optString("category"),
                        )
                    },
                )
            }.getOrDefault(Budget())
        }
    }
}

internal fun String.cell() = replace("|", "\\|").replace("\n", " ")
