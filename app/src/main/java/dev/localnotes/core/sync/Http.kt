package dev.localnotes.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpException(val code: Int, message: String) : IOException(message)

/** Minimal blocking HTTP helper, run on the IO dispatcher. Keeps the app free of extra HTTP libraries. */
object Http {
    suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        followRedirects: Boolean = true,
    ): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = followRedirects
            connectTimeout = 15_000
            readTimeout = 60_000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                if (!headers.keys.any { it.equals("Content-Type", true) }) {
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = if (followRedirects) "HTTP $code: ${text.take(300)}" else "Supabase couldn't sync the notes (HTTP $code)."
                throw HttpException(code, detail)
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}
