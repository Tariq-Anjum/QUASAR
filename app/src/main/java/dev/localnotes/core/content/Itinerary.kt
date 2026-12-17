package dev.localnotes.core.content

import org.json.JSONArray
import org.json.JSONObject

data class Stop(
    val date: String = "",   // yyyy-MM-dd
    val time: String = "",   // HH:mm
    val place: String = "",
    val notes: String = "",
)

data class Itinerary(val stops: List<Stop> = emptyList()) {
    /** Stops sorted by date then time; undated stops keep their order at the end. */
    fun sorted(): List<Stop> = stops.sortedWith(compareBy({ it.date.ifBlank { "9999" } }, { it.time.ifBlank { "99" } }))

    fun byDay(): Map<String, List<Stop>> = sorted().groupBy { it.date.ifBlank { "Unscheduled" } }

    fun toJson(): String = JSONObject().put("stops", JSONArray().apply {
        stops.forEach {
            put(JSONObject().put("date", it.date).put("time", it.time).put("place", it.place).put("notes", it.notes))
        }
    }).toString()

    fun toMarkdown(): String = buildString {
        byDay().forEach { (day, list) ->
            appendLine("## $day")
            list.forEach { s ->
                append("- ")
                if (s.time.isNotBlank()) append("**${s.time}** ")
                append(s.place)
                if (s.notes.isNotBlank()) append(": ${s.notes.replace("\n", " ")}")
                appendLine()
            }
            appendLine()
        }
    }.trimEnd()

    companion object {
        fun fromJson(json: String): Itinerary {
            if (json.isBlank()) return Itinerary()
            return runCatching {
                val arr = JSONObject(json).optJSONArray("stops") ?: JSONArray()
                Itinerary((0 until arr.length()).map { i ->
                    val s = arr.getJSONObject(i)
                    Stop(s.optString("date"), s.optString("time"), s.optString("place"), s.optString("notes"))
                })
            }.getOrDefault(Itinerary())
        }
    }
}

enum class Mood(val label: String) { GREAT("Great"), GOOD("Good"), OKAY("Okay"), LOW("Low"), BAD("Bad") }

object Diary {
    fun mood(data: String): Mood? = runCatching {
        Mood.valueOf(JSONObject(data).optString("mood"))
    }.getOrNull()

    fun withMood(data: String, mood: Mood?): String {
        val o = runCatching { JSONObject(data) }.getOrDefault(JSONObject())
        if (mood == null) o.remove("mood") else o.put("mood", mood.name)
        return if (o.length() == 0) "" else o.toString()
    }
}
