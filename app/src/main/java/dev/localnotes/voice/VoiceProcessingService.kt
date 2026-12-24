package dev.localnotes.voice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.localnotes.R
import dev.localnotes.app
import dev.localnotes.core.ai.SpeechText
import dev.localnotes.core.model.Note
import dev.localnotes.widget.QuickNoteWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

class VoiceProcessingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val queue = Channel<String>(Channel.UNLIMITED)
    private var latestStart = 0
    private var waiting = 0

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Voice notes", NotificationManager.IMPORTANCE_LOW))
        scope.launch {
            for (id in queue) {
                try {
                    status(id, process(id))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    status(id, "Audio saved. Couldn't write it down. Try again from the note.")
                }
                waiting--
                stopIfIdle()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        val id = intent?.getStringExtra(EXTRA_NOTE)
        if (id == null) {
            stopIfIdle()
            return START_NOT_STICKY
        }
        val notification = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_tile_quick_note)
            .setContentTitle("Writing down a voice note").setOngoing(true).build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        try {
            startForeground(NOTIFICATION, notification, type)
        } catch (_: IllegalStateException) {
            status(id, "Audio saved. Open the note to write it down.")
            stopIfIdle()
            return START_NOT_STICKY
        } catch (_: SecurityException) {
            status(id, "Audio saved. Open the note to write it down.")
            stopIfIdle()
            return START_NOT_STICKY
        }
        status(id, WRITING)
        waiting++
        queue.trySend(id)
        return START_REDELIVER_INTENT
    }

    /** A start that fails must not stop the note being written down. */
    private fun stopIfIdle() {
        if (waiting == 0) stopSelf(latestStart)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        states.value = emptyMap()
        stopSelf()
    }

    override fun onDestroy() {
        queue.close()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun process(id: String): String? {
        val snapshot = app.repo.get(id)?.takeUnless { it.deleted } ?: return null
        val audio = snapshot.audioFile ?: return null
        val settings = app.settings.state.value
        val speech = app.transcriber
        check(speech.engineInstalled)
        speech.downloadModel()
        val words = app.repo.speechWords(snapshot, settings.speechWords)
        val text = speech.transcribe(File(audioDir(this), audio), settings.speechLanguage, words)
        if (text.isBlank()) return "No speech was heard. Your recording is saved."
        app.repo.updateRecording(snapshot) { current -> writeTranscript(snapshot, current, text) }
        QuickNoteWidget.refresh(this)
        return null
    }

    companion object {
        const val EXTRA_NOTE = "voiceNoteId"
        const val WRITING = "Writing down what you said…"
        private const val CHANNEL = "voice_processing"
        private const val NOTIFICATION = 4103
        internal val states = MutableStateFlow<Map<String, String>>(emptyMap())

        private fun status(id: String, text: String?) = states.update { old ->
            if (text == null) old - id else old + (id to text)
        }

        internal fun start(context: Context, id: String) {
            try {
                status(id, WRITING)
                ContextCompat.startForegroundService(context,
                    Intent(context, VoiceProcessingService::class.java).putExtra(EXTRA_NOTE, id))
            } catch (_: IllegalStateException) {
                status(id, "Audio saved. Open the note to write it down.")
            } catch (_: SecurityException) {
                status(id, "Audio saved. Open the note to write it down.")
            }
        }
    }
}

internal fun Note.originalTranscript(): String =
    runCatching { JSONObject(data).optString("transcript") }.getOrDefault("")

private fun writeTranscript(snapshot: Note, current: Note, text: String): Note {
    val oldTranscript = snapshot.originalTranscript()
    val body = when {
        current.body == oldTranscript -> text
        current.body == snapshot.body && oldTranscript.isNotEmpty() && current.body.endsWith("\n\n$oldTranscript") ->
            current.body.removeSuffix(oldTranscript) + text
        current.body.endsWith(text) -> current.body
        else -> listOf(current.body.trimEnd(), text).filter(String::isNotEmpty).joinToString("\n\n")
    }
    val canName = current.title == snapshot.title && (current.title == SpeechText.FALLBACK_TITLE ||
        (oldTranscript.isNotBlank() && current.title == SpeechText.title(oldTranscript)))
    return current.copy(
        body = body,
        title = if (canName) SpeechText.title(text) else current.title,
        data = JSONObject().put("transcript", text).toString(),
    )
}
