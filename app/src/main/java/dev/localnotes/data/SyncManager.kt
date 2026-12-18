package dev.localnotes.data

import android.content.Context
import android.net.Uri
import dev.localnotes.core.sync.GitHubProvider
import dev.localnotes.core.sync.SupabaseProvider
import dev.localnotes.core.sync.SyncEngine
import dev.localnotes.core.sync.SyncProvider
import dev.localnotes.core.sync.SyncResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Running : SyncStatus
    data class Done(val results: List<SyncResult>, val at: Long) : SyncStatus
}

/** Runs every sync place the user has set up, one after another. */
class SyncManager(
    private val context: Context,
    private val repo: NotesRepository,
    private val settings: SettingsStore,
    db: NotesDatabase,
) {
    private val engine = SyncEngine(repo, RoomSyncStateStore(db))
    private val lock = Mutex()
    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val status: StateFlow<SyncStatus> = _status

    fun configuredProviders(): List<SyncProvider> {
        val s = settings.state.value
        val secrets = settings.secrets
        val out = mutableListOf<SyncProvider>()
        val ghToken = secrets.get(Secret.GITHUB_TOKEN)
        if (s.githubOwner.isNotBlank() && s.githubRepo.isNotBlank() && ghToken.isNotBlank()) {
            out += GitHubProvider(s.githubOwner.trim(), s.githubRepo.trim(), s.githubBranch.ifBlank { "main" }, ghToken, s.githubFolder.ifBlank { "notes" })
        }
        val sbKey = secrets.get(Secret.SUPABASE_KEY)
        if (s.supabaseUrl.isNotBlank() && sbKey.isNotBlank()) {
            out += SupabaseProvider(s.supabaseUrl.trim().let { if ("://" in it) it else "https://$it" }, sbKey, s.supabaseTable.ifBlank { "notes_sync" })
        }
        if (s.folderUri.isNotBlank()) {
            out += FolderSyncProvider(context, Uri.parse(s.folderUri), s.folderLabel)
        }
        return out
    }

    suspend fun syncAll(): List<SyncResult> = lock.withLock {
        val providers = runCatching { configuredProviders() }.getOrElse { e ->
            _status.value = SyncStatus.Done(listOf(SyncResult("Supabase", errors = listOf(e.message.orEmpty()))), System.currentTimeMillis())
            return emptyList()
        }
        if (providers.isEmpty()) return emptyList()
        _status.value = SyncStatus.Running
        val results = providers.map { p ->
            runCatching { engine.sync(p) }.getOrElse { e ->
                SyncResult(p.displayName, errors = listOf(e.message ?: e.javaClass.simpleName))
            }
        }
        val now = System.currentTimeMillis()
        settings.update { it.copy(lastSync = now) }
        _status.value = SyncStatus.Done(results, now)
        results
    }
}
