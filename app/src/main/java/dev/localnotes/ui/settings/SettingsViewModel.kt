package dev.localnotes.ui.settings

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.localnotes.app
import dev.localnotes.system.AppUpdate
import dev.localnotes.system.Termux
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ConnectionsUi(
    val termuxState: Termux.State = Termux.State.MISSING,
    val checking: Boolean = false,
    val signedIn: Set<String> = emptySet(),
    val error: String = "",
)

sealed interface BackupDialogUi {
    data object Idle : BackupDialogUi
    data object Working : BackupDialogUi
    data object Done : BackupDialogUi
    data class Failed(val message: String) : BackupDialogUi
}

sealed interface UpdateCheckUi {
    data object Idle : UpdateCheckUi
    data object Checking : UpdateCheckUi
    data object UpToDate : UpdateCheckUi
    data class Available(val version: String) : UpdateCheckUi
    data class Failed(val message: String) : UpdateCheckUi
}

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.app

    private val _connections = MutableStateFlow(ConnectionsUi(termuxState = app.termux.state()))
    val connections: StateFlow<ConnectionsUi> = _connections

    private val _backingUp = MutableStateFlow(false)
    val backingUp: StateFlow<Boolean> = _backingUp

    private val _backupNotice = MutableStateFlow("")
    val backupNotice: StateFlow<String> = _backupNotice

    private val _hasBackupPassword = MutableStateFlow(app.settings.secrets.has(dev.localnotes.data.Secret.BACKUP_KEY))
    val hasBackupPassword: StateFlow<Boolean> = _hasBackupPassword

    private val _passwordDialog = MutableStateFlow<BackupDialogUi>(BackupDialogUi.Idle)
    val passwordDialog: StateFlow<BackupDialogUi> = _passwordDialog

    private val _restoreDialog = MutableStateFlow<BackupDialogUi>(BackupDialogUi.Idle)
    val restoreDialog: StateFlow<BackupDialogUi> = _restoreDialog

    private val _updateCheck = MutableStateFlow<UpdateCheckUi>(UpdateCheckUi.Idle)
    val updateCheck: StateFlow<UpdateCheckUi> = _updateCheck

    private var statusJob: Job? = null

    fun refreshConnections() {
        val state = app.termux.state()
        if (state != Termux.State.READY) {
            statusJob?.cancel()
            _connections.value = ConnectionsUi(termuxState = state)
            return
        }
        statusJob?.cancel()
        statusJob = viewModelScope.launch {
            _connections.value = _connections.value.copy(termuxState = state, checking = true, error = "")
            try {
                val signedIn = app.termux.text("status")
                    .lines()
                    .map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() }
                    .toSet()
                _connections.value = ConnectionsUi(termuxState = state, checking = false, signedIn = signedIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _connections.value = _connections.value.copy(
                    termuxState = state,
                    checking = false,
                    error = e.message ?: "Couldn't check Termux.",
                )
            }
        }
    }

    fun signIn(tool: String) {
        runCatching { app.termux.signIn(tool) }.onFailure { e ->
            _connections.value = _connections.value.copy(error = e.message ?: "Couldn't open Termux.")
        }
    }

    fun syncNow() {
        viewModelScope.launch { app.sync.syncAll() }
    }

    fun resetPasswordDialog() {
        _passwordDialog.value = BackupDialogUi.Idle
    }

    fun saveBackupPassword(password: String) {
        _passwordDialog.value = BackupDialogUi.Working
        viewModelScope.launch {
            try {
                app.backups.setPassword(password)
                _hasBackupPassword.value = true
                _passwordDialog.value = BackupDialogUi.Done
                _backupNotice.value = "Backup password saved."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _passwordDialog.value = BackupDialogUi.Failed(e.message ?: "Couldn't save password.")
            }
        }
    }

    fun backUpNow() {
        if (_backingUp.value) return
        _backingUp.value = true
        _backupNotice.value = ""
        viewModelScope.launch {
            try {
                app.backups.backUp()
                _backupNotice.value = "Backup saved."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Backups.backUp() records the error in AppSettings.backupProblem as well.
                _backupNotice.value = ""
            } finally {
                _backingUp.value = false
            }
        }
    }

    fun clearBackupNotice() {
        _backupNotice.value = ""
    }

    fun resetRestoreDialog() {
        _restoreDialog.value = BackupDialogUi.Idle
    }

    fun restoreBackup(uri: Uri, password: String) {
        _restoreDialog.value = BackupDialogUi.Working
        viewModelScope.launch {
            try {
                val res = app.backups.restore(uri, password)
                _restoreDialog.value = BackupDialogUi.Done
                _backupNotice.value = "${res.added} added, ${res.alreadyHere} already here"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _restoreDialog.value = BackupDialogUi.Failed(e.message ?: "Couldn't open that backup.")
            }
        }
    }

    fun checkForUpdates() {
        if (_updateCheck.value == UpdateCheckUi.Checking) return
        _updateCheck.value = UpdateCheckUi.Checking
        viewModelScope.launch {
            try {
                val release = withContext(Dispatchers.IO) { AppUpdate.check(app) }
                if (release != null) {
                    app.update.value = release
                    _updateCheck.value = UpdateCheckUi.Available(release.version)
                } else {
                    _updateCheck.value = UpdateCheckUi.UpToDate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _updateCheck.value = UpdateCheckUi.Failed(e.message ?: "Couldn't check for updates.")
            }
        }
    }
}
