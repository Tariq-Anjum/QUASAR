package dev.localnotes.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.localnotes.app
import dev.localnotes.ui.components.GlassDialog
import dev.localnotes.ui.theme.GlassTheme
import dev.localnotes.widget.QuickNoteWidget
import dev.localnotes.widget.WidgetPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

class VoiceCaptureActivity : ComponentActivity() {
    private var startedAt by mutableLongStateOf(0L)
    private var saving by mutableStateOf(false)
    private var problem by mutableStateOf<String?>(null)
    private var retryFile by mutableStateOf<File?>(null)
    private val level = MutableStateFlow(0f)
    private val recorder = Recorder()
    private var cancelled = false
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) record() else problem = "Allow the microphone to record a voice note."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WidgetPrefs.recordBoundsFromIntent(this, intent)
        setContent {
            val settings by app.settings.state.collectAsState()
            GlassTheme(settings) {
                val loudness by level.collectAsState()
                val model by app.transcriber.model.collectAsState()
                var seconds by remember { mutableLongStateOf(0L) }
                LaunchedEffect(startedAt, saving) {
                    while (startedAt > 0L && !saving) {
                        seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
                        delay(200)
                    }
                }
                GlassDialog(
                    onDismissRequest = { if (startedAt > 0L && problem == null) stop() else if (!saving && retryFile == null) finish() },
                    title = { Text("Voice note") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(problem ?: when {
                                saving -> "Saving recording…"
                                startedAt == 0L -> "Waiting for the microphone…"
                                else -> String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
                            })
                            if (startedAt > 0L && !saving && problem == null) {
                                LinearProgressIndicator(progress = { loudness }, modifier = Modifier.fillMaxWidth()
                                    .semantics { contentDescription = "Microphone level" })
                                if (app.transcriber.engineInstalled && model == null) Text("First use downloads the 78 MB speech file.")
                            }
                        }
                    },
                    confirmButton = {
                        val pending = retryFile
                        if (pending != null) TextButton(onClick = {
                            app.scope.launch(Dispatchers.Main) { save(pending) }
                        }, enabled = !saving) { Text("Try saving again") }
                        else TextButton(onClick = ::stop, enabled = startedAt > 0L && !saving && problem == null) {
                            Text("Stop and save")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { cancelled = true; recorder.stop(); retryFile?.delete(); finish() }, enabled = !saving) {
                            Text(if (retryFile != null) "Discard recording" else if (problem == null) "Cancel" else "Close")
                        }
                    },
                )
            }
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
        else microphone.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun stop() {
        if (saving) return
        saving = true
        recorder.stop()
    }

    private fun record() {
        startedAt = SystemClock.elapsedRealtime()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val file = File(audioDir(this), "${UUID.randomUUID()}.wav")
        val useSilence = app.settings.state.value.stopOnSilence
        // Outlives this window, so a call, the screen going off or a theme change cannot lose the recording.
        app.scope.launch(Dispatchers.Main) {
            var lastSound = SystemClock.elapsedRealtime()
            var heardSound = false
            try {
                recorder.record(file) { peak ->
                    level.value = peak
                    val now = SystemClock.elapsedRealtime()
                    if (peak >= 0.025f) {
                        lastSound = now
                        heardSound = true
                    }
                    if (useSilence && heardSound && now - lastSound >= 15_000L) {
                        runOnUiThread { if (!isFinishing && !saving) stop() }
                    }
                }
                if (cancelled) file.delete() else save(file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (file.length() > 44 && !cancelled) save(file)
                else {
                    file.delete()
                    saving = false
                    problem = "Couldn't record. Please try again."
                }
            }
        }
    }

    private suspend fun save(file: File) = withContext(NonCancellable) {
        saving = true
        problem = null
        if (file.length() <= 44) {
            file.delete()
            saving = false
            problem = "No audio was recorded. Please try again."
            return@withContext
        }
        val note = try {
            app.repo.saveRecording(intent.getStringExtra(VoiceProcessingService.EXTRA_NOTE), file.name)
        } catch (_: Exception) {
            retryFile = file
            saving = false
            problem = "The audio is here. Couldn't save the note. Try saving again."
            return@withContext
        }
        retryFile = null
        if (app.transcriber.engineInstalled) VoiceProcessingService.start(this@VoiceCaptureActivity, note.id)
        QuickNoteWidget.refresh(this@VoiceCaptureActivity)
        finish()
    }

    override fun onStop() {
        super.onStop()
        if (startedAt > 0L && !cancelled && problem == null) stop()
    }

    override fun onDestroy() {
        recorder.stop()
        super.onDestroy()
    }
}
