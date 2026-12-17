package dev.localnotes.core.ai

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import dev.localnotes.core.sync.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * AI runs through each company's API with the user's own API key. Consumer subscriptions
 * (ChatGPT Plus, Google AI Pro, Claude Pro) don't give apps API access, so keys come from
 * platform.openai.com, aistudio.google.com and console.anthropic.com.
 */
enum class AiVendor(val label: String, val defaultModel: String) {
    OPENAI("OpenAI (ChatGPT)", "gpt-4o-mini"),
    GEMINI("Google Gemini", "gemini-2.5-flash"),
    CLAUDE("Anthropic Claude", "claude-sonnet-5-5"),
}

class AiException(message: String) : Exception(message)

interface AiProvider {
    val vendor: AiVendor
    suspend fun complete(system: String, prompt: String): String
}

fun aiProvider(vendor: AiVendor, apiKey: String, model: String): AiProvider {
    if (apiKey.isBlank()) throw AiException("Add a ${vendor.label} API key in Settings first.")
    val m = model.ifBlank { vendor.defaultModel }
    return when (vendor) {
        AiVendor.OPENAI -> OpenAiProvider(apiKey, m)
        AiVendor.GEMINI -> GeminiProvider(apiKey, m)
        AiVendor.CLAUDE -> ClaudeProvider(apiKey, m)
    }
}

class OpenAiProvider(private val apiKey: String, private val model: String) : AiProvider {
    override val vendor = AiVendor.OPENAI
    override suspend fun complete(system: String, prompt: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", prompt)))
        val res = JSONObject(Http.request(
            "POST", "https://api.openai.com/v1/chat/completions",
            mapOf("Authorization" to "Bearer $apiKey"), body.toString(),
        ))
        return res.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content").trim()
    }
}

class GeminiProvider(private val apiKey: String, private val model: String) : AiProvider {
    override val vendor = AiVendor.GEMINI
    override suspend fun complete(system: String, prompt: String): String {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(model, "UTF-8")}:generateContent"
        val res = JSONObject(Http.request("POST", url, mapOf("x-goog-api-key" to apiKey), body.toString()))
        val candidates = res.optJSONArray("candidates") ?: throw AiException("Gemini returned no answer.")
        val parts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        return (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }.trim()
    }
}

/** Claude through the official Anthropic Java SDK, with server-side fallback if a request is declined. */
class ClaudeProvider(private val apiKey: String, private val model: String) : AiProvider {
    override val vendor = AiVendor.CLAUDE
    override suspend fun complete(system: String, prompt: String): String = withContext(Dispatchers.IO) {
        val client = AnthropicOkHttpClient.builder().apiKey(apiKey).build()
        try {
            val params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .system(system)
                .addUserMessage(prompt)
                .fallbacksDefault()
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .build()
            val message = client.beta().messages().create(params)
            if (message.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
                throw AiException("Claude declined this request.")
            }
            message.content().mapNotNull { block -> block.text().orElse(null)?.text() }.joinToString("").trim()
        } finally {
            client.close()
        }
    }
}

/** The note actions offered in the editor's AI menu. */
enum class AiAction(val label: String) {
    SUMMARIZE("Summarize"),
    SUGGEST_TAGS("Suggest tags"),
    EXTRACT_TODOS("Pull out to-dos"),
    IMPROVE("Tidy up the writing"),
    TITLE("Suggest a title"),
}

object AiPrompts {
    const val SYSTEM = "You help organize personal notes. Answer with the result only, no preamble."

    fun forAction(action: AiAction, title: String, text: String): String {
        val note = "Title: $title\n\n$text"
        return when (action) {
            AiAction.SUMMARIZE -> "Summarize this note in 3 to 5 short bullet points.\n\n$note"
            AiAction.SUGGEST_TAGS -> "Suggest up to 5 short lowercase tags for this note, comma separated, nothing else.\n\n$note"
            AiAction.EXTRACT_TODOS -> "List every action item in this note as a Markdown task list (- [ ] item). If there are none, answer NONE.\n\n$note"
            AiAction.IMPROVE -> "Fix grammar and make this note clearer. Keep its meaning, language and Markdown formatting.\n\n$note"
            AiAction.TITLE -> "Suggest one short title (under 8 words) for this note. Answer with the title only.\n\n$note"
        }
    }

    fun parseTags(answer: String): List<String> =
        answer.split(',', '\n').map { it.trim().trimStart('#', '-', ' ').lowercase() }.filter { it.isNotBlank() }.take(5)
}
