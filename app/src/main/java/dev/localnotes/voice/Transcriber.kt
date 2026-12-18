package dev.localnotes.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Talks to whisper.cpp, compiled into the app, through a small native bridge. */
object WhisperBridge {
    /** False when the app was built without the speech engine (see scripts/get-whisper.sh). */
    val available: Boolean = runCatching { System.loadLibrary("whisper_jni"); true }.getOrDefault(false)

    @JvmStatic external fun initContext(modelPath: String): Long
    @JvmStatic external fun transcribe(context: Long, samples: FloatArray, language: String, threads: Int): ByteArray
    @JvmStatic external fun freeContext(context: Long)
}

/**
 * Turns voice recordings into text on the phone. Nothing is sent anywhere.
 * Uses the "tiny" Whisper model (about 75 MB), downloaded once on first use.
 */
class Transcriber(private val context: Context) {
    private val lock = Mutex()
    private var handle = 0L

    val modelFile: File get() = File(context.filesDir, "models/ggml-tiny.bin")
    val engineInstalled get() = WhisperBridge.available
    val modelReady get() = modelFile.exists() && modelFile.length() > 10_000_000

    /** Downloads the model. [onProgress] gets 0..1. */
    suspend fun downloadModel(onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val tmp = File(modelFile.parentFile, "ggml-tiny.bin.part")
        modelFile.parentFile!!.mkdirs()
        val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        try {
            if (conn.responseCode !in 200..299) error("Download failed (${conn.responseCode})")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: 77_700_000L
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var done = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n; onProgress((done.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
            if (!tmp.renameTo(modelFile)) error("Couldn't save the model")
        } finally { conn.disconnect() }
    }

    suspend fun transcribe(wav: File, language: String = "auto"): String = lock.withLock {
        withContext(Dispatchers.Default) {
            if (!engineInstalled) error("Speech-to-text isn't installed in this build.")
            if (!modelReady) error("Download the speech model first.")
            if (handle == 0L) handle = WhisperBridge.initContext(modelFile.absolutePath)
            if (handle == 0L) error("Couldn't load the speech model.")
            val samples = Recorder.readSamples(wav)
            if (samples.isEmpty()) return@withContext ""
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            WhisperBridge.transcribe(handle, samples, language, threads).toString(Charsets.UTF_8).trim()
        }
    }

    companion object {
        const val MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin"
    }
}

/** Where recordings live: the app's private storage, never synced. */
fun audioDir(context: Context) = File(context.filesDir, "audio").apply { mkdirs() }
