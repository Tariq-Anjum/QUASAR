package dev.localnotes.voice

import android.content.Context
import dev.localnotes.core.ai.SpeechText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.abs

object WhisperBridge {
    val available: Boolean = runCatching { System.loadLibrary("whisper_jni"); true }.getOrDefault(false)

    @JvmStatic external fun initContext(modelPath: String): Long
    @JvmStatic external fun transcribe(context: Long, samples: FloatArray, language: String, prompt: ByteArray, threads: Int): ByteArray?
    @JvmStatic external fun freeContext(context: Long)
}

data class SpeechDownload(val model: SpeechModel, val progress: Float)

class Transcriber(context: Context) {
    private val lock = Mutex()
    private val installLock = Mutex()
    private val directory = File(context.filesDir, "models")
    private val prefs = context.getSharedPreferences("voice_model", Context.MODE_PRIVATE)
    private val _model = MutableStateFlow(SpeechModel.entries.firstOrNull { it.name == prefs.getString("active", null) && ready(it) }
        ?: SpeechModel.TINY.takeIf(::ready))
    val model = _model.asStateFlow()
    private val _download = MutableStateFlow<SpeechDownload?>(null)
    val download = _download.asStateFlow()
    val engineInstalled get() = WhisperBridge.available

    private fun file(model: SpeechModel) = File(directory, model.fileName)
    private fun ready(model: SpeechModel) = file(model).length() == model.bytes

    suspend fun downloadModel(choice: SpeechModel? = null) = installLock.withLock {
        if (choice == null && model.value != null) return@withLock
        val selected = choice ?: SpeechModel.TINY
        withContext(Dispatchers.IO) {
            check(engineInstalled) { "Speech-to-text isn't included in this app build." }
            if (model.value == selected) return@withContext
            _download.value = SpeechDownload(selected, 0f)
            try {
                install(selected)
            } finally {
                _download.value = null
            }
        }
    }

    private suspend fun install(selected: SpeechModel) {
        directory.mkdirs()
        val temporary = File(directory, selected.fileName + ".part")
        try {
            val target = file(selected)
            val newFile = !ready(selected)
            val candidate = if (newFile) temporary else target
            if (newFile) fetch(selected, temporary)
            require(candidate.length() == selected.bytes && checksum(candidate) == selected.sha256) {
                if (!newFile) target.delete()
                "The speech file did not pass its check. Download it again."
            }
            lock.withLock {
                val context = WhisperBridge.initContext(candidate.absolutePath)
                check(context != 0L) { "This phone couldn't open the speech file." }
                WhisperBridge.freeContext(context)
                if (newFile) check(temporary.renameTo(target)) { "Couldn't save the speech file." }
                check(prefs.edit().putString("active", selected.name).commit()) { "Couldn't save your speech choice." }
                _model.value = selected
            }
        } finally {
            temporary.delete()
        }
    }

    private suspend fun fetch(selected: SpeechModel, temporary: File) {
        val connection = URL("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/${selected.fileName}")
            .openConnection() as HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 30_000
        try {
            check(connection.responseCode == 200) { "Couldn't download the speech file. Try again." }
            connection.inputStream.use { input ->
                temporary.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val length = input.read(buffer)
                        if (length < 0) break
                        total += length
                        check(total <= selected.bytes) { "The downloaded file is too large. Try again." }
                        out.write(buffer, 0, length)
                        _download.value = SpeechDownload(selected, total.toFloat() / selected.bytes)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun checksum(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val size = stream.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun transcribe(wav: File, language: String, prompt: String): String = lock.withLock {
        withContext(Dispatchers.IO) {
            val selected = model.value ?: error("Download a speech model first.")
            val handle = WhisperBridge.initContext(file(selected).absolutePath)
            check(handle != 0L) { "Couldn't open the speech model. Pick another in Settings." }
            try {
                val text = transcribeFile(handle, wav, language, prompt)
                if (text.isNotBlank() && download.value == null) {
                    SpeechModel.entries.filter { it != selected }.forEach { file(it).delete() }
                }
                text
            } finally {
                WhisperBridge.freeContext(handle)
            }
        }
    }

    private suspend fun transcribeFile(handle: Long, wav: File, language: String, prompt: String): String {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        // In our test hint words made Best skip a sentence, and Better make fewer mistakes (docs/VOICE.md).
        val words = if (model.value == SpeechModel.TURBO) ByteArray(0) else prompt.toByteArray(Charsets.UTF_8)
        val parts = mutableListOf<String>()
        Recorder.readChunks(wav) { samples ->
            currentCoroutineContext().ensureActive()
            if (samples.any { abs(it) >= 0.002f }) {
                val bytes = WhisperBridge.transcribe(handle, samples, language, words, threads)
                    ?: error("Couldn't write down this recording. Try again from the note.")
                val text = bytes.toString(Charsets.UTF_8).trim()
                if (SpeechText.hasWords(text)) parts += text
            }
        }
        return parts.joinToString("\n")
    }
}

fun audioDir(context: Context) = File(context.filesDir, "audio").apply { mkdirs() }
