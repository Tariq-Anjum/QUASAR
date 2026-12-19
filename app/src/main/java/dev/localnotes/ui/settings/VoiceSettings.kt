package dev.localnotes.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.localnotes.NotesApp
import dev.localnotes.ui.ai.AiPicker
import dev.localnotes.ui.components.Choice
import dev.localnotes.voice.SpeechModel
import dev.localnotes.voice.speechLanguages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun VoiceSettings(app: NotesApp) {
    val settings by app.settings.state.collectAsState()
    val active by app.transcriber.model.collectAsState()
    val download by app.transcriber.download.collectAsState()
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf(false) }

    if (app.transcriber.engineInstalled) {
        Text("Better is recommended: it is quick and uses your words below. Best is slower and ignores them.")
        SpeechModel.entries.forEach { model ->
            if (model == active) Text("In use: ${model.label}")
            else OutlinedButton(enabled = download == null, onClick = {
                problem = false
                scope.launch {
                    try {
                        app.transcriber.downloadModel(model)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        problem = true
                    }
                }
            }) { Text("Download ${model.label}") }
        }
        download?.let {
            Text("Getting ${it.model.label.substringBefore(" ·")}…")
            LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth())
        }
        if (problem) Text("The download didn't finish or pass its check. Tap Download to try again.")
    } else {
        Text("Speech-to-text isn't included in this app build. Recording still works.")
    }
    val language = speechLanguages.firstOrNull { it.first == settings.speechLanguage } ?: speechLanguages.first()
    AiPicker("Spoken language: ${language.second}", speechLanguages) { code ->
        app.settings.update { it.copy(speechLanguage = code) }
    }
    OutlinedTextField(settings.speechWords, { words ->
        if (words.length <= 2_000) app.settings.update { it.copy(speechWords = words) }
    }, label = { Text("My words") }, supportingText = { Text("Separate names and unusual words with commas or new lines.") },
        modifier = Modifier.fillMaxWidth())
    Choice("Stop after 15 seconds of silence", settings.stopOnSilence) {
        app.settings.update { it.copy(stopOnSilence = !it.stopOnSilence) }
    }
}
