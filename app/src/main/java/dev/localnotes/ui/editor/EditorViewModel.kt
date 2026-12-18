package dev.localnotes.ui.editor

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.localnotes.app
import dev.localnotes.core.ai.AiAction
import dev.localnotes.core.ai.AiPrompts
import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.core.model.Tags
import dev.localnotes.voice.Recorder
import dev.localnotes.voice.audioDir
import dev.localnotes.widget.QuickNoteWidget
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

sealed interface AiState {
    data object Idle : AiState
    data class Working(val action: AiAction) : AiState
    data class Result(val action: AiAction, val text: String) : AiState
    data class Failed(val message: String) : AiState
}

data class VoiceState(
    val recording: Boolean = false,
    val level: Float = 0f,
    val transcribing: Boolean = false,
    val downloading: Float? = null,
    val message: String? = null,
)

class EditorViewModel(application: Application, handle: SavedStateHandle) : AndroidViewModel(application) {
    private val app = application.app
    private val repo = app.repo
    val noteId: String = checkNotNull(handle["id"])

    private val _note = MutableStateFlow<Note?>(null)
    val note: StateFlow<Note?> = _note
    val folders: StateFlow<List<Folder>> = repo.observeFolders().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allTags: StateFlow<List<String>> = repo.observeTags().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val ai = MutableStateFlow<AiState>(AiState.Idle)
    val voice = MutableStateFlow(VoiceState())
    val settings = app.settings.state

    private var saveJob: Job? = null
    private var dirty = false
    private val saving = Mutex()
    private val recorder = Recorder()

    init {
        // Follows the database, so a change from sync shows up here unless there are unsaved edits.
        viewModelScope.launch {
            repo.observeNote(noteId).collect { stored -> saving.withLock { if (!dirty && stored != null) _note.value = repo.get(noteId) } }
        }
    }

    /** Every edit goes through here. Saving happens half a second after typing stops. */
    fun update(change: (Note) -> Note) {
        val current = _note.value ?: return
        _note.value = change(current)
        dirty = true
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(500); flush() }
    }

    // Not cancellable: the next keystroke cancels saveJob, and the new time must still reach _note.
    private suspend fun flush() = withContext(NonCancellable) {
        saving.withLock {
            val n = _note.value
            if (n == null || !dirty) return@withLock
            dirty = false
            val saved = repo.save(n)
            _note.value = _note.value?.copy(updatedAt = saved.updatedAt)
        }
    }

    fun setPinned(p: Boolean) = update { it.copy(pinned = p) }
    fun setFolder(id: String?) = update { it.copy(folderId = id) }
    fun addTag(raw: String) {
        val t = Tags.normalize(raw); if (t.isBlank()) return
        update { if (t in it.tags) it else it.copy(tags = it.tags + t) }
    }
    fun removeTag(t: String) = update { it.copy(tags = it.tags - t) }

    fun moveToTrash(done: () -> Unit) = viewModelScope.launch {
        flush(); repo.moveToTrash(noteId); QuickNoteWidget.refresh(getApplication()); done()
    }

    // ---- AI ----
    fun runAi(action: AiAction) {
        val n = _note.value ?: return
        ai.value = AiState.Working(action)
        viewModelScope.launch {
            ai.value = runCatching { app.runAi(action, n.title, n.body) }
                .fold({ AiState.Result(action, it) }, { AiState.Failed(it.message ?: "Something went wrong") })
        }
    }

    /** Puts an AI answer into the note in the way that fits the action. */
    fun applyAi(result: AiState.Result) {
        when (result.action) {
            AiAction.TITLE -> update { it.copy(title = result.text.lines().first().trim().trim('"')) }
            AiAction.SUGGEST_TAGS -> AiPrompts.parseTags(result.text).forEach(::addTag)
            AiAction.IMPROVE -> update { it.copy(body = result.text) }
            AiAction.SUMMARIZE -> update { it.copy(body = it.body.trimEnd() + "\n\n**Summary**\n" + result.text) }
            AiAction.EXTRACT_TODOS -> if (!result.text.trim().equals("NONE", true)) viewModelScope.launch {
                val n = _note.value ?: return@launch
                repo.create(NoteType.TODO, folderId = n.folderId, title = "To-dos from ${n.title.ifBlank { "a note" }}", body = result.text.trim(), tags = n.tags)
            }
        }
        ai.value = AiState.Idle
    }

    fun dismissAi() { ai.value = AiState.Idle }

    // ---- Voice ----
    private fun audioFile(): File = File(audioDir(getApplication()), "$noteId.wav")

    fun startRecording() {
        if (recorder.isRecording) return
        voice.value = voice.value.copy(recording = true, message = null)
        viewModelScope.launch {
            runCatching { recorder.record(audioFile()) { lvl -> voice.value = voice.value.copy(level = lvl) } }
                .onFailure { voice.value = voice.value.copy(message = "Couldn't record: ${it.message}") }
            voice.value = voice.value.copy(recording = false, level = 0f)
            update { it.copy(audioFile = audioFile().name) }
            transcribe()
        }
    }

    fun stopRecording() = recorder.stop()

    fun downloadModel() {
        voice.value = voice.value.copy(downloading = 0f, message = null)
        viewModelScope.launch {
            runCatching { app.transcriber.downloadModel { p -> voice.value = voice.value.copy(downloading = p) } }
                .onFailure { voice.value = voice.value.copy(message = "Download failed: ${it.message}") }
            voice.value = voice.value.copy(downloading = null)
            if (app.transcriber.modelReady && _note.value?.audioFile != null) transcribe()
        }
    }

    fun transcribe() {
        val t = app.transcriber
        if (!t.engineInstalled) { voice.value = voice.value.copy(message = "Recorded. Speech-to-text isn't included in this copy of the app."); return }
        if (!t.modelReady) { voice.value = voice.value.copy(message = "Recorded. Download the speech model once to turn it into text."); return }
        val file = audioFile(); if (!file.exists()) return
        voice.value = voice.value.copy(transcribing = true, message = null)
        viewModelScope.launch {
            runCatching { t.transcribe(file) }
                .onSuccess { text -> if (text.isNotBlank()) update { if (text in it.body) it else it.copy(body = (it.body.trimEnd() + "\n" + text).trim()) } }
                .onFailure { voice.value = voice.value.copy(message = it.message) }
            voice.value = voice.value.copy(transcribing = false)
        }
    }

    fun recordingFile(): File? = _note.value?.audioFile?.let { File(audioDir(getApplication()), it) }?.takeIf { it.exists() }
    val transcriberReady get() = app.transcriber.engineInstalled && app.transcriber.modelReady
    val engineInstalled get() = app.transcriber.engineInstalled

    override fun onCleared() {
        recorder.stop()
        // Save the last edit, and drop notes that were opened and left empty.
        runBlocking(NonCancellable) {
            withContext(NonCancellable) {
                saveJob?.cancel()
                flush()
                val n = repo.get(noteId)
                if (n != null && !n.deleted && n.isBlank) repo.deleteForever(listOf(noteId))
            }
        }
        QuickNoteWidget.refresh(getApplication())
    }
}
