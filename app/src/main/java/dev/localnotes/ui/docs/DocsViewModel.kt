package dev.localnotes.ui.docs

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.localnotes.app
import dev.localnotes.core.ai.AiPrompts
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
    val searching: StateFlow<Boolean> = handle.getStateFlow(KEY_SEARCHING, false)
    val question: StateFlow<String> = handle.getStateFlow(KEY_QUESTION, "")

    private val _oneDrive = MutableStateFlow<OneDriveUi>(OneDriveUi.Loading)
    val oneDrive: StateFlow<OneDriveUi> = _oneDrive

    private val _docUi = MutableStateFlow<DocLoadUi>(DocLoadUi.Closed)
    val docUi: StateFlow<DocLoadUi> = _docUi

    private val _aiUi = MutableStateFlow<DocAiUi>(DocAiUi.Idle)
    val aiUi: StateFlow<DocAiUi> = _aiUi

    private var oneDriveJob: Job? = null
    private var docJob: Job? = null
    private var aiJob: Job? = null

    init {
        refreshOneDrive()
    }

    fun refreshOneDrive() {
        if (searching.value && query.value.isNotBlank()) searchOneDrive()
        else loadFolder(path.value)
    }

    fun openFolder(folderPath: String) {
        handle[KEY_PATH] = folderPath
        handle[KEY_SEARCHING] = false
        loadFolder(folderPath)
    }

    fun goUp(): Boolean {
        if (searching.value) {
            handle[KEY_SEARCHING] = false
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
        val q = query.value.trim()
        if (q.isBlank()) {
            handle[KEY_SEARCHING] = false
            loadFolder(path.value)
            return
        }
        handle[KEY_SEARCHING] = true
        oneDriveJob?.cancel()
        oneDriveJob = viewModelScope.launch {
            _oneDrive.value = OneDriveUi.Loading
            try {
                val results = app.documents.oneDriveSearch(q)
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
        docJob?.cancel()
        aiJob?.cancel()
        _aiUi.value = DocAiUi.Idle
        docJob = viewModelScope.launch {
            _docUi.value = DocLoadUi.Loading("Opening file…")
            try {
                val doc = app.documents.open(uri)
                val chunks = withContext(Dispatchers.Default) { chunkText(doc.text) }
                _docUi.value = DocLoadUi.Open(doc, chunks)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _docUi.value = DocLoadUi.Failed(e.message ?: "Couldn't open this file.", goToSettings = false)
            }
        }
    }

    fun openOneDrive(file: CloudFile) {
        docJob?.cancel()
        aiJob?.cancel()
        _aiUi.value = DocAiUi.Idle
        docJob = viewModelScope.launch {
            _docUi.value = DocLoadUi.Loading("Opening ${file.name}…")
            try {
                val doc = app.documents.openOneDrive(file)
                val chunks = withContext(Dispatchers.Default) { chunkText(doc.text) }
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
        aiJob?.cancel()
        _aiUi.value = DocAiUi.Idle
        _docUi.value = DocLoadUi.Closed
    }

    fun updateQuestion(text: String) {
        handle[KEY_QUESTION] = text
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
    }

    fun saveAsNote(title: String, body: String, onSaved: (String) -> Unit) {
        viewModelScope.launch {
            val note = app.repo.create(NoteType.TEXT, title = title, body = body)
            onSaved(note.id)
        }
    }

    private fun needsSettings(error: Throwable): Boolean =
        error is SignInNeeded || app.termux.state() != Termux.State.READY

    private companion object {
        const val KEY_PATH = "path"
        const val KEY_QUERY = "query"
        const val KEY_SEARCHING = "searching"
        const val KEY_QUESTION = "question"
    }
}

/** Splits long document text on line boundaries so LazyColumn lays out only visible slices. */
internal fun chunkText(text: String, maxChunkChars: Int = 1400): List<String> {
    if (text.isEmpty()) return emptyList()
    val chunks = mutableListOf<String>()
    val buf = StringBuilder()
    for (line in text.split('\n')) {
        if (buf.isNotEmpty() && buf.length + line.length + 1 > maxChunkChars) {
            chunks += buf.toString()
            buf.clear()
        }
        if (buf.isNotEmpty()) buf.append('\n')
        if (line.length <= maxChunkChars) {
            buf.append(line)
        } else {
            var i = 0
            while (i < line.length) {
                val end = minOf(i + maxChunkChars, line.length)
                if (buf.isNotEmpty()) {
                    chunks += buf.toString()
                    buf.clear()
                }
                chunks += line.substring(i, end)
                i = end
            }
        }
    }
    if (buf.isNotEmpty()) chunks += buf.toString()
    return chunks
}
