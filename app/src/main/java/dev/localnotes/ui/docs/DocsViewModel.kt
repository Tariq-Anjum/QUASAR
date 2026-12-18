package dev.localnotes.ui.docs

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.localnotes.app
import dev.localnotes.core.ai.AiPrompts
import dev.localnotes.core.docs.DocText
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.CloudFile
import dev.localnotes.data.Doc
import dev.localnotes.system.SignInNeeded
import dev.localnotes.system.Termux
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface OneDriveUi {
    data object Loading : OneDriveUi
    data class Ready(val files: List<CloudFile>) : OneDriveUi
    data class Failed(val message: String, val goToSettings: Boolean) : OneDriveUi
}

sealed interface DocLoadUi {
    data object Closed : DocLoadUi
    data class Loading(val label: String) : DocLoadUi
    data class Open(val doc: Doc, val chunks: List<String>) : DocLoadUi
    data class Failed(val message: String, val goToSettings: Boolean) : DocLoadUi
}

sealed interface DocAiUi {
    data object Idle : DocAiUi
    data class Working(val title: String) : DocAiUi
    data class Result(val title: String, val answer: String, val partial: Boolean) : DocAiUi
    data class Failed(val message: String, val goToSettings: Boolean) : DocAiUi
}

class DocsViewModel(application: Application, private val handle: SavedStateHandle) : AndroidViewModel(application) {
    private val app = application.app

    val path: StateFlow<String> = handle.getStateFlow(KEY_PATH, "")
    val query: StateFlow<String> = handle.getStateFlow(KEY_QUERY, "")
    val searchWords: StateFlow<String> = handle.getStateFlow(KEY_SEARCH_WORDS, "")
    private val _question = MutableStateFlow("")
    val question: StateFlow<String> = _question

    private val _oneDrive = MutableStateFlow<OneDriveUi>(OneDriveUi.Loading)
    val oneDrive: StateFlow<OneDriveUi> = _oneDrive

    private val _docUi = MutableStateFlow<DocLoadUi>(DocLoadUi.Closed)
    val docUi: StateFlow<DocLoadUi> = _docUi

    private val _aiUi = MutableStateFlow<DocAiUi>(DocAiUi.Idle)
    val aiUi: StateFlow<DocAiUi> = _aiUi

    private val _savingNote = MutableStateFlow(false)
    val savingNote: StateFlow<Boolean> = _savingNote

    private val _saveError = MutableStateFlow("")
    val saveError: StateFlow<String> = _saveError

    private var oneDriveJob: Job? = null
    private var docJob: Job? = null
    private var aiJob: Job? = null

    init {
        refreshOneDrive()
    }

    fun refreshOneDrive() {
        val words = searchWords.value
        if (words.isBlank()) loadFolder(path.value) else loadSearch(words)
    }

    fun openFolder(folderPath: String) {
        handle[KEY_PATH] = folderPath
        handle[KEY_SEARCH_WORDS] = ""
        loadFolder(folderPath)
    }

    fun goUp(): Boolean {
        if (searchWords.value.isNotEmpty()) {
            handle[KEY_SEARCH_WORDS] = ""
            loadFolder(path.value)
            return true
        }
        val current = path.value
        if (current.isNotEmpty()) {
            val parent = current.substringBeforeLast('/', "")
            openFolder(parent)
            return true
        }
        return false
    }

    fun updateQuery(text: String) {
        handle[KEY_QUERY] = text
    }

    fun searchOneDrive() {
        handle[KEY_SEARCH_WORDS] = query.value.trim()
        refreshOneDrive()
    }

    private fun loadSearch(words: String) {
        oneDriveJob?.cancel()
        oneDriveJob = viewModelScope.launch {
            _oneDrive.value = OneDriveUi.Loading
            try {
                val results = app.documents.oneDriveSearch(words)
                _oneDrive.value = OneDriveUi.Ready(results)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _oneDrive.value = OneDriveUi.Failed(
                    message = e.message ?: "Couldn't search OneDrive.",
                    goToSettings = needsSettings(e),
                )
            }
        }
    }

    private fun loadFolder(folderPath: String) {
        oneDriveJob?.cancel()
        oneDriveJob = viewModelScope.launch {
            _oneDrive.value = OneDriveUi.Loading
            try {
                val files = app.documents.oneDriveFolder(folderPath)
                _oneDrive.value = OneDriveUi.Ready(files)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _oneDrive.value = OneDriveUi.Failed(
                    message = e.message ?: "Couldn't open OneDrive.",
                    goToSettings = needsSettings(e),
                )
            }
        }
    }

    fun openLocal(uri: Uri) {
        closeDoc()
        docJob = viewModelScope.launch {
            _docUi.value = DocLoadUi.Loading("Opening file…")
            try {
                val doc = app.documents.open(uri)
                val chunks = withContext(Dispatchers.Default) { DocText.readerChunks(doc.text) }
                _docUi.value = DocLoadUi.Open(doc, chunks)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _docUi.value = DocLoadUi.Failed(e.message ?: "Couldn't open this file.", goToSettings = false)
            }
        }
    }

    fun openOneDrive(file: CloudFile) {
        closeDoc()
        docJob = viewModelScope.launch {
            _docUi.value = DocLoadUi.Loading("Opening ${file.name}…")
            try {
                val doc = app.documents.openOneDrive(file)
                val chunks = withContext(Dispatchers.Default) { DocText.readerChunks(doc.text) }
                _docUi.value = DocLoadUi.Open(doc, chunks)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _docUi.value = DocLoadUi.Failed(
                    message = e.message ?: "Couldn't open this file.",
                    goToSettings = needsSettings(e),
                )
            }
        }
    }

    fun closeDoc() {
        docJob?.cancel()
        dismissAi()
        _question.value = ""
        _docUi.value = DocLoadUi.Closed
    }

    fun updateQuestion(text: String) {
        _question.value = text
    }

    fun summarise() {
        val doc = (_docUi.value as? DocLoadUi.Open)?.doc ?: return
        runDocumentAi(
            title = "Summary",
            task = "Summarize this document in 5 to 8 clear bullet points.",
            text = doc.text,
        )
    }

    fun ask() {
        val doc = (_docUi.value as? DocLoadUi.Open)?.doc ?: return
        val q = question.value.trim()
        if (q.isEmpty()) return
        runDocumentAi(title = "Answer", task = q, text = doc.text)
    }

    private fun runDocumentAi(title: String, task: String, text: String) {
        aiJob?.cancel()
        _saveError.value = ""
        aiJob = viewModelScope.launch {
            _aiUi.value = DocAiUi.Working(title)
            try {
                val fit = AiPrompts.fit(text)
                val partial = fit.length < text.length
                val answer = app.askAi(AiPrompts.full(task, fit))
                _aiUi.value = DocAiUi.Result(title, answer, partial)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiUi.value = DocAiUi.Failed(
                    message = e.message ?: "AI didn't answer.",
                    goToSettings = needsSettings(e),
                )
            }
        }
    }

    fun dismissAi() {
        aiJob?.cancel()
        _aiUi.value = DocAiUi.Idle
        _saveError.value = ""
    }

    fun saveAsNote(title: String, body: String, onSaved: (String) -> Unit) {
        if (_savingNote.value) return
        val doc = _docUi.value
        val ai = _aiUi.value
        _savingNote.value = true
        _saveError.value = ""
        viewModelScope.launch {
            try {
                val note = app.repo.create(NoteType.TEXT, title = title, body = body)
                if (_docUi.value === doc && _aiUi.value === ai) onSaved(note.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (_docUi.value === doc && _aiUi.value === ai) _saveError.value = "Couldn't save this note."
            } finally {
                _savingNote.value = false
            }
        }
    }

    private fun needsSettings(error: Throwable): Boolean =
        error is SignInNeeded || app.termux.state() != Termux.State.READY

    private companion object {
        const val KEY_PATH = "path"
        const val KEY_QUERY = "query"
        const val KEY_SEARCH_WORDS = "searchWords"
    }
}
