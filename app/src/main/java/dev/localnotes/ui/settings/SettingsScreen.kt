package dev.localnotes.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.app.ActivityCompat
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.localnotes.app
import dev.localnotes.core.ai.AiVendor
import dev.localnotes.core.sync.SupabaseProvider
import dev.localnotes.data.AppSettings
import dev.localnotes.data.GlassMood
import dev.localnotes.data.Secret
import dev.localnotes.data.SyncStatus
import dev.localnotes.data.ThemeMode
import dev.localnotes.system.AppUpdate
import dev.localnotes.system.Termux
import dev.localnotes.ui.components.Choice
import dev.localnotes.ui.components.GlassDialog
import dev.localnotes.ui.components.RoundButton
import dev.localnotes.ui.components.glass
import dev.localnotes.ui.components.press
import dev.localnotes.ui.theme.LocalGlass
import dev.localnotes.ui.theme.sky
import java.text.DateFormat
import java.util.Date

private const val TERMUX_URL = "https://f-droid.org/packages/com.termux"
private const val TERMUX_SETUP = "curl -fsSL https://raw.githubusercontent.com/Tariq-Anjum/QUASAR/main/scripts/termux-setup.sh | bash"
private const val MIN_PASSWORD_LEN = 10

private val TOOLS = listOf(
    "claude" to "Claude",
    "chatgpt" to "ChatGPT",
    "gemini" to "Gemini",
    "onedrive" to "OneDrive",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, vm: SettingsViewModel = viewModel()) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current
    val app = ctx.app
    val s by app.settings.state.collectAsState()
    val status by app.sync.status.collectAsState()
    val connections by vm.connections.collectAsState()
    val backingUp by vm.backingUp.collectAsState()
    val backupNotice by vm.backupNotice.collectAsState()
    val hasPassword by vm.hasBackupPassword.collectAsState()
    val passwordDialogUi by vm.passwordDialog.collectAsState()
    val restoreDialogUi by vm.restoreDialog.collectAsState()
    val updateCheck by vm.updateCheck.collectAsState()

    var showPasswordDialog by rememberSaveable { mutableStateOf(false) }
    var restoreUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var termuxDeniedForever by rememberSaveable { mutableStateOf(false) }
    var termuxPermNote by rememberSaveable { mutableStateOf("") }
    var syncFolderError by rememberSaveable { mutableStateOf("") }
    var backupFolderError by rememberSaveable { mutableStateOf("") }
    var setupCopied by remember { mutableStateOf(false) }
    var supabaseCopied by remember { mutableStateOf(false) }

    fun upd(f: (AppSettings) -> AppSettings) = app.settings.update(f)

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refreshConnections()
    }

    val askTermuxPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            termuxDeniedForever = false
            termuxPermNote = ""
            vm.refreshConnections()
        } else {
            val canAskAgain = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, Termux.PERMISSION)
            } ?: false
            if (!canAskAgain) {
                termuxDeniedForever = true
                termuxPermNote = "Allow Termux permission in App info, then come back."
                openAppSettings(ctx)
            } else {
                termuxPermNote = "QUASAR needs this permission to talk to Termux."
            }
        }
    }

    fun keepFolder(uri: Uri, onPicked: (String) -> Unit): String =
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            onPicked(DocumentFile.fromTreeUri(ctx, uri)?.name ?: "Folder")
            ""
        } catch (_: SecurityException) {
            "QUASAR couldn't get access to that folder. Choose another folder."
        }

    val pickSyncFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            syncFolderError = keepFolder(uri) { label ->
                upd { it.copy(folderUri = uri.toString(), folderLabel = label) }
            }
        }
    }

    val pickBackupFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            backupFolderError = keepFolder(uri) { label ->
                vm.clearBackupNotice()
                upd {
                    it.copy(
                        backupUri = uri.toString(),
                        backupLabel = label,
                        backupProblem = "",
                        lastBackup = if (it.backupUri == uri.toString()) it.lastBackup else 0,
                    )
                }
            }
        }
    }

    val pickRestoreFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            vm.resetRestoreDialog()
            restoreUri = uri
        }
    }

    val edges = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    Box(Modifier.fillMaxSize().windowInsetsPadding(edges), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack)
                Text("Settings", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
            }

            Section("Look") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThemeMode.entries.forEach { m ->
                        val label = when (m) {
                            ThemeMode.SYSTEM -> "Match phone"
                            ThemeMode.LIGHT -> "Light"
                            ThemeMode.DARK -> "Dark"
                        }
                        Choice(label, s.theme == m) {
                            upd { it.copy(theme = m) }
                            dev.localnotes.widget.QuickNoteWidget.refresh(ctx)
                        }
                    }
                }
                GlassMood.entries.forEach { mood ->
                    val chosen = mood == s.mood
                    Row(
                        Modifier.fillMaxWidth().semantics { selected = chosen }.press({ upd { it.copy(mood = mood) } })
                            .padding(vertical = 6.dp),
                        Arrangement.spacedBy(14.dp),
                        Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(40.dp).background(Brush.linearGradient(sky(mood, LocalGlass.current.dark)), CircleShape))
                        Text(mood.label, Modifier.weight(1f))
                        if (chosen) Icon(Icons.Outlined.Check, null)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Solid look", Modifier.weight(1f))
                    Switch(s.solid, { value ->
                        upd { it.copy(solid = value) }
                        dev.localnotes.widget.QuickNoteWidget.refresh(ctx)
                    }, Modifier.semantics { contentDescription = "Solid look" })
                }
                Text(
                    if (LocalGlass.current.solid && !s.solid) "Your phone has turned on the solid look."
                    else "Also turns on with battery saver or high-contrast text.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalGlass.current.muted,
                )
            }

            Section("Home screen widget", "Matches your wallpaper picture like thick etched glass.") {
                val hasWp = remember(s) { dev.localnotes.widget.WidgetPrefs.hasWallpaper(ctx) }
                val wpStale = remember(s) { dev.localnotes.widget.WidgetPrefs.isWallpaperStale(ctx) }
                Text(
                    when {
                        wpStale -> "Your wallpaper changed. Pick the new picture to update the widget."
                        hasWp -> "Wallpaper picture is saved. Tap Line up on the widget if you move it."
                        else -> "No wallpaper picture picked yet. Using clear glass."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (wpStale) LocalGlass.current.danger else LocalGlass.current.muted,
                )
                OutlinedButton({
                    ctx.startActivity(Intent(ctx, dev.localnotes.widget.WidgetSetupActivity::class.java))
                }) {
                    Text(if (wpStale) "Pick new wallpaper" else if (hasWp) "Widget glass options" else "Choose wallpaper")
                }
            }

            Section("Connections", "Termux connects QUASAR to your AI tools and OneDrive.") {
                when (connections.termuxState) {
                    Termux.State.MISSING -> {
                        Text(
                            "Termux is not installed yet. QUASAR uses it to run your AI plans and read OneDrive.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, TERMUX_URL.toUri()))
                            }) { Text("Get Termux") }
                        }
                    }

                    Termux.State.NOT_ALLOWED -> {
                        Text("Allow QUASAR to run commands in Termux.", style = MaterialTheme.typography.bodySmall)
                        if (termuxPermNote.isNotBlank()) {
                            Text(termuxPermNote, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
                        }
                        Button({
                            if (termuxDeniedForever) openAppSettings(ctx)
                            else askTermuxPermission.launch(Termux.PERMISSION)
                        }) { Text("Allow") }
                    }

                    Termux.State.READY -> {
                        if (connections.checking) {
                            Text("Checking…", style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.muted)
                        }
                        if (connections.error.isNotBlank()) {
                            Text(connections.error, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
                        }
                        val signedIn = connections.signedIn
                        if (signedIn == null && !connections.checking && connections.error.isNotBlank()) {
                            Text("Couldn't check which tools are signed in.", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(vm::refreshConnections) { Text("Try again") }
                        }
                        TOOLS.forEach { (key, label) ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(label, Modifier.weight(1f))
                                if (signedIn != null) {
                                    if (key in signedIn) {
                                        Text("Signed in", style = MaterialTheme.typography.bodyMedium, color = LocalGlass.current.muted)
                                    } else {
                                        OutlinedButton({ vm.signIn(key) }) { Text("Sign in") }
                                    }
                                }
                            }
                        }
                    }
                }
                Text("To set up the tools, open Termux and run this line.", style = MaterialTheme.typography.bodySmall)
                SelectionContainer {
                    Text(
                        TERMUX_SETUP,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth()
                            .background(LocalGlass.current.low, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                    )
                }
                OutlinedButton({
                    copyText(ctx, "Termux setup command", TERMUX_SETUP)
                    setupCopied = true
                }) { Text(if (setupCopied) "Copied" else "Copy") }
            }

            Section("AI helper", "Uses your own plan, no keys. A note is sent only when you tap an AI button.") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AiVendor.entries.forEach { v -> Choice(v.label, s.aiVendor == v) { upd { it.copy(aiVendor = v) } } }
                }
            }

            Section("Encrypted backup", "Saves a password-locked copy of your notes and recordings. Google Drive works too.") {
                Text(
                    if (s.backupUri.isBlank()) "No folder picked" else "Backing up to: ${s.backupLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    if (hasPassword) "Password is set." else "No password set yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalGlass.current.muted,
                )
                if (backupFolderError.isNotEmpty()) Text(backupFolderError, color = LocalGlass.current.danger)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ pickBackupFolder.launch(null) }, enabled = !backingUp) {
                        Text(if (s.backupUri.isBlank()) "Choose a folder" else "Change folder")
                    }
                    OutlinedButton({
                        vm.resetPasswordDialog()
                        showPasswordDialog = true
                    }) {
                        Text(if (hasPassword) "Change password" else "Set password")
                    }
                }
                Text(
                    when {
                        backingUp -> "Backing up…"
                        s.backupProblem.isNotBlank() -> s.backupProblem
                        s.lastBackup > 0 -> "Last backup " + DateFormat.getDateTimeInstance().format(Date(s.lastBackup))
                        else -> "No backup yet"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (s.backupProblem.isNotBlank() && !backingUp) LocalGlass.current.danger else LocalGlass.current.muted,
                )
                if (backupNotice.isNotBlank()) {
                    Text(backupNotice, style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.backUpNow() },
                        enabled = s.backupUri.isNotBlank() && hasPassword && !backingUp,
                    ) { Text("Back up now") }
                    OutlinedButton({ pickRestoreFile.launch(arrayOf("*/*")) }) {
                        Text("Restore")
                    }
                }
            }

            Section("Sync", "Your notes always live on this phone. Turn on any of these to keep a copy elsewhere too.") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sync when the app opens", Modifier.weight(1f))
                    Switch(s.syncOnOpen, { v -> upd { it.copy(syncOnOpen = v) } }, Modifier.semantics { contentDescription = "Sync when the app opens" })
                }
                Text(
                    when (val st = status) {
                        SyncStatus.Idle -> if (s.lastSync > 0) "Last synced " + DateFormat.getDateTimeInstance().format(Date(s.lastSync)) else "Not synced yet"
                        SyncStatus.Running -> "Syncing…"
                        is SyncStatus.Done -> st.results.joinToString("\n") { r ->
                            if (r.errors.isEmpty()) "${r.provider}: ${r.pulled} in, ${r.pushed} out" + (if (r.conflicts > 0) ", ${r.conflicts} kept as copies" else "")
                            else "${r.provider}: ${r.errors.first()}"
                        }.ifBlank { "Nothing set up yet" }
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Button({ vm.syncNow() }) { Text("Sync now") }
            }

            Section("Phone folder", "Pick a folder on this phone. These copies are ordinary readable files.") {
                Text(if (s.folderUri.isBlank()) "No folder picked" else "Syncing to: ${s.folderLabel}")
                if (syncFolderError.isNotEmpty()) Text(syncFolderError, color = LocalGlass.current.danger)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ pickSyncFolder.launch(null) }) { Text(if (s.folderUri.isBlank()) "Pick a folder" else "Change folder") }
                    if (s.folderUri.isNotBlank()) TextButton({ upd { it.copy(folderUri = "", folderLabel = "") } }) { Text("Stop") }
                }
            }

            Section("GitHub", "Saves each note as a file in a GitHub repository. Use a private repository.") {
                OutlinedTextField(s.githubOwner, { v -> upd { it.copy(githubOwner = v.trim()) } }, label = { Text("Your GitHub user name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s.githubRepo, { v -> upd { it.copy(githubRepo = v.trim()) } }, label = { Text("Repository name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s.githubBranch, { v -> upd { it.copy(githubBranch = v.trim()) } }, label = { Text("Branch") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s.githubFolder, { v -> upd { it.copy(githubFolder = v.trim()) } }, label = { Text("Folder inside the repository") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                SecretField(Secret.GITHUB_TOKEN, "Access token")
            }

            Section("Supabase", "Paste your secret key from Settings > API Keys, in a project used only for QUASAR.") {
                OutlinedButton({
                    copyText(ctx, "Supabase setup SQL", SupabaseProvider.SETUP)
                    supabaseCopied = true
                }) { Text(if (supabaseCopied) "Setup text copied" else "Copy setup text") }
                OutlinedTextField(s.supabaseUrl, { v -> upd { it.copy(supabaseUrl = v.trim()) } }, label = { Text("Project address, like https://xyz.supabase.co") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s.supabaseTable, { v -> upd { it.copy(supabaseTable = v.trim()) } }, label = { Text("Table name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                SecretField(Secret.SUPABASE_KEY, "Secret key")
            }

            Section("Updates") {
                Text("Version ${AppUpdate.version(ctx)}", style = MaterialTheme.typography.bodyMedium)
                when (val u = updateCheck) {
                    UpdateCheckUi.Idle -> Unit
                    UpdateCheckUi.Checking -> Text("Checking for updates…", style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.muted)
                    UpdateCheckUi.UpToDate -> Text("You have the newest version.", style = MaterialTheme.typography.bodySmall)
                    is UpdateCheckUi.Available -> Text("Version ${u.version} is ready.", style = MaterialTheme.typography.bodySmall)
                    is UpdateCheckUi.Failed -> Text(u.message, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
                }
                OutlinedButton(
                    onClick = { vm.checkForUpdates() },
                    enabled = updateCheck != UpdateCheckUi.Checking,
                ) { Text("Check for updates") }
            }

            Section("Voice notes", "Speech is turned into text on this phone. Nothing is uploaded.") {
                val t = app.transcriber
                Text(
                    when {
                        !t.engineInstalled -> "Speech-to-text isn't included in this copy of the app. Recording still works."
                        t.modelReady -> "Speech model is ready."
                        else -> "Tap Download in a voice note to get the speech model (about 75 MB)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Text("QUASAR · free and open source · Apache 2.0", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
    }

    if (showPasswordDialog) {
        LaunchedEffect(passwordDialogUi) {
            if (passwordDialogUi == BackupDialogUi.Done) {
                showPasswordDialog = false
                vm.resetPasswordDialog()
            }
        }
        BackupPasswordDialog(
            hasExisting = hasPassword,
            ui = passwordDialogUi,
            onDismiss = {
                showPasswordDialog = false
                vm.resetPasswordDialog()
            },
            onSave = { pw -> vm.saveBackupPassword(pw) },
        )
    }

    restoreUri?.let { uri ->
        LaunchedEffect(restoreDialogUi) {
            if (restoreDialogUi == BackupDialogUi.Done) {
                restoreUri = null
                vm.resetRestoreDialog()
            }
        }
        RestorePasswordDialog(
            ui = restoreDialogUi,
            onDismiss = {
                restoreUri = null
                vm.resetRestoreDialog()
            },
            onRestore = { pw -> vm.restoreBackup(uri, pw) },
        )
    }
}

@Composable
private fun BackupPasswordDialog(
    hasExisting: Boolean,
    ui: BackupDialogUi,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    // Ephemeral only: passwords must never enter saved instance state.
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val busy = ui == BackupDialogUi.Working
    val tooShort = first.isNotEmpty() && first.length < MIN_PASSWORD_LEN
    val mismatch = second.isNotEmpty() && first != second
    val canSave = !busy && first.length >= MIN_PASSWORD_LEN && first == second

    GlassDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !busy,
            dismissOnClickOutside = !busy,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
        title = { Text(if (hasExisting) "Change backup password" else "Set backup password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Use at least $MIN_PASSWORD_LEN characters. A forgotten password cannot be recovered, and older backups keep their old password.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = first,
                    onValueChange = { first = it },
                    label = { Text("Password") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = second,
                    onValueChange = { second = it },
                    label = { Text("Type password again") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    tooShort -> Text("Use at least $MIN_PASSWORD_LEN characters.", style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
                    mismatch -> Text("Passwords do not match.", style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
                    ui is BackupDialogUi.Failed -> Text(ui.message, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
                    busy -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Saving password…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = canSave, onClick = { onSave(first) }) { Text("Save") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RestorePasswordDialog(
    ui: BackupDialogUi,
    onDismiss: () -> Unit,
    onRestore: (String) -> Unit,
) {
    // Ephemeral only: passwords must never enter saved instance state.
    var password by remember { mutableStateOf("") }
    val busy = ui == BackupDialogUi.Working

    GlassDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !busy,
            dismissOnClickOutside = !busy,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
        title = { Text("Restore backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Enter the password for this backup file.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (ui is BackupDialogUi.Failed) {
                    Text(ui.message, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
                } else if (busy) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Restoring…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy && password.isNotEmpty(), onClick = { onRestore(password) }) { Text("Restore") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Section(title: String, help: String? = null, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().glass(frosted = true)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            content()
        }
    }
}

/** A key or token box. What you type is saved encrypted; the box never shows it again. */
@Composable
private fun SecretField(secret: Secret, label: String) {
    val store = LocalContext.current.app.settings.secrets
    var saved by remember(secret) { mutableStateOf(store.has(secret)) }
    var text by remember(secret) { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(if (saved) "$label (saved)" else label) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.weight(1f),
        )
        if (text.isNotBlank()) TextButton({ store.set(secret, text); text = ""; saved = true }) { Text("Save") }
        else if (saved) TextButton({ store.set(secret, ""); saved = false }) { Text("Remove") }
    }
}

private fun copyText(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
