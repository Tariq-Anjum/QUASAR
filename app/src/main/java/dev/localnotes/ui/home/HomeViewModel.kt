package dev.localnotes.ui.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.localnotes.app
import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.NoteFilter
import dev.localnotes.data.SyncStatus
import dev.localnotes.widget.QuickNoteWidget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.app
    private val repo = app.repo

    val filter = MutableStateFlow<NoteFilter>(NoteFilter.All)
    val query = MutableStateFlow("")

    val notes: StateFlow<List<Note>> = combine(filter, query.debounce(150)) { f, q -> f to q }
        .flatMapLatest { (f, q) -> repo.observe(f, q) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folders: StateFlow<List<Folder>> = repo.observeFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val tags: StateFlow<List<String>> = repo.observeTags()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val syncStatus: StateFlow<SyncStatus> = app.sync.status
    val settings = app.settings.state

    val deleted = Channel<String>(Channel.BUFFERED)

    private var syncedOnOpen = false
    fun syncOnOpenOnce() {
        if (syncedOnOpen) return
        syncedOnOpen = true
        if (settings.value.syncOnOpen) syncNow()
    }

    fun syncNow() { viewModelScope.launch { app.sync.syncAll() } }

    /** Makes a new note and returns its id so the editor can open it. */
    suspend fun newNote(type: NoteType, body: String = ""): String {
        val f = filter.value
        val folderId = (f as? NoteFilter.InFolder)?.folderId
        val tags = (f as? NoteFilter.WithTag)?.let { listOf(it.tag) } ?: emptyList()
        return repo.create(type, folderId = folderId, body = body, tags = tags).id
    }

    fun trash(id: String) = viewModelScope.launch { repo.moveToTrash(id); refreshWidget(); deleted.send(id) }
    fun restore(id: String) = viewModelScope.launch { repo.restore(id); refreshWidget() }
    fun deleteForever(id: String) = viewModelScope.launch { repo.deleteForever(listOf(id)) }
    fun togglePin(note: Note) = viewModelScope.launch { repo.setPinned(note.id, !note.pinned); refreshWidget() }
    fun move(id: String, folderId: String?) = viewModelScope.launch { repo.moveToFolder(id, folderId) }

    fun createFolder(name: String, parentId: String?) = viewModelScope.launch { repo.createFolder(name.trim(), parentId) }
    fun renameFolder(id: String, name: String) = viewModelScope.launch { repo.renameFolder(id, name.trim()) }
    fun deleteFolder(id: String) = viewModelScope.launch {
        repo.deleteFolder(id)
        if ((filter.value as? NoteFilter.InFolder)?.folderId == id) filter.value = NoteFilter.All
    }

    fun emptyTrash() = viewModelScope.launch { repo.deleteForever(notes.value.filter { it.deleted }.map { it.id }) }

    private fun refreshWidget() = QuickNoteWidget.refresh(getApplication())
}
