package dev.localnotes.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import dev.localnotes.app
import dev.localnotes.core.ai.AiVendor
import dev.localnotes.data.GlassMood
import dev.localnotes.data.Secret
import dev.localnotes.data.SyncStatus
import dev.localnotes.data.ThemeMode
import dev.localnotes.ui.components.*
import dev.localnotes.ui.theme.*
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val s by app.settings.state.collectAsState()
    val status by app.sync.status.collectAsState()
    val scope = rememberCoroutineScope()
    fun upd(f: (dev.localnotes.data.AppSettings) -> dev.localnotes.data.AppSettings) = app.settings.update(f)

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val label = DocumentFile.fromTreeUri(ctx, uri)?.name ?: "Folder"
            upd { it.copy(folderUri = uri.toString(), folderLabel = label) }
        }
    }

    val edges = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    Box(Modifier.fillMaxSize().wallpaper().windowInsetsPadding(edges), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack)
                Text("Settings", style = MaterialTheme.typography.headlineLarge)
            }
            Section("Look") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThemeMode.entries.forEach { m ->
                        val label = when (m) { ThemeMode.SYSTEM -> "Match phone"; ThemeMode.LIGHT -> "Light"; ThemeMode.DARK -> "Dark" }
                        Choice(label, s.theme == m) { upd { it.copy(theme = m) } }
                    }
                }
                GlassMood.entries.forEach { mood ->
                    val chosen = mood == s.mood
                    Row(Modifier.fillMaxWidth().semantics { selected = chosen }.press({ upd { it.copy(mood = mood) } })
                        .padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).background(Brush.linearGradient(sky(mood, LocalGlass.current.dark)), CircleShape))
                        Text(mood.label, Modifier.weight(1f))
                        if (chosen) Icon(Icons.Outlined.Check, null)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Solid look", Modifier.weight(1f))
                    Switch(s.solid, { value -> upd { it.copy(solid = value) } }, Modifier.semantics { contentDescription = "Solid look" })
                }
                Text(if (LocalGlass.current.solid && !s.solid) "Your phone has turned on the solid look."
                    else "Also turns on with battery saver or high-contrast text.", style = MaterialTheme.typography.bodySmall,
                    color = LocalGlass.current.muted)
            }

            Section("Sync", "Your notes always live on this phone. Turn on any of these to keep a copy elsewhere too.") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sync when the app opens", Modifier.weight(1f))
                    Switch(s.syncOnOpen, { v -> upd { it.copy(syncOnOpen = v) } }, Modifier.semantics { contentDescription = "Sync when the app opens" })
                }
                Text(when (val st = status) {
                    SyncStatus.Idle -> if (s.lastSync > 0) "Last synced " + DateFormat.getDateTimeInstance().format(Date(s.lastSync)) else "Not synced yet"
                    SyncStatus.Running -> "Syncing…"
                    is SyncStatus.Done -> st.results.joinToString("\n") { r ->
                        if (r.errors.isEmpty()) "${r.provider}: ${r.pulled} in, ${r.pushed} out" + (if (r.conflicts > 0) ", ${r.conflicts} kept as copies" else "")
                        else "${r.provider}: ${r.errors.first()}"
                    }.ifBlank { "Nothing set up yet" }
                }, style = MaterialTheme.typography.bodySmall)
                Button({ scope.launch { app.sync.syncAll() } }) { Text("Sync now") }
            }

            Section("Google Drive or a phone folder",
                "Pick a folder. Available folders depend on your phone. Each note is saved there as its own file.") {
                Text(if (s.folderUri.isBlank()) "No folder picked" else "Syncing to: ${s.folderLabel}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ pickFolder.launch(null) }) { Text(if (s.folderUri.isBlank()) "Pick a folder" else "Change folder") }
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

            Section("OB1 (Supabase)", "Sends a copy of each note to your own Supabase database. The project's docs/SYNC.md shows the one table to create.") {
                OutlinedTextField(s.supabaseUrl, { v -> upd { it.copy(supabaseUrl = v.trim()) } }, label = { Text("Project address, like https://xyz.supabase.co") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s.supabaseTable, { v -> upd { it.copy(supabaseTable = v.trim()) } }, label = { Text("Table name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                SecretField(Secret.SUPABASE_KEY, "Key")
            }

            Section("AI helper", "Optional. Paste a key from the company you want to use. It stays locked on this phone. Notes are only sent when you tap an AI button.") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiVendor.entries.forEach { v -> Choice(v.label, s.aiVendor == v) { upd { it.copy(aiVendor = v) } } }
                }
                SecretField(Secret.forVendor(s.aiVendor), "${s.aiVendor.label} key")
                OutlinedTextField(s.model(s.aiVendor), { v ->
                    upd { when (s.aiVendor) { AiVendor.OPENAI -> it.copy(openAiModel = v.trim()); AiVendor.GEMINI -> it.copy(geminiModel = v.trim()); AiVendor.CLAUDE -> it.copy(claudeModel = v.trim()) } }
                }, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(when (s.aiVendor) {
                    AiVendor.OPENAI -> "Get a key at platform.openai.com. A ChatGPT Plus plan doesn't include one."
                    AiVendor.GEMINI -> "Get a free key at aistudio.google.com."
                    AiVendor.CLAUDE -> "Get a key at console.anthropic.com. A Claude Pro plan doesn't include one."
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }

            Section("Voice notes", "Speech is turned into text on this phone. Nothing is uploaded.") {
                val t = app.transcriber
                Text(when {
                    !t.engineInstalled -> "Speech-to-text isn't included in this copy of the app. Recording still works."
                    t.modelReady -> "Speech model is ready."
                    else -> "Tap Download in a voice note to get the speech model (about 75 MB)."
                }, style = MaterialTheme.typography.bodySmall)
            }

            Text("QUASAR · free and open source · Apache 2.0", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun Section(title: String, help: String? = null, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().glass()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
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
        OutlinedTextField(text, { text = it }, label = { Text(if (saved) "$label (saved)" else label) }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.weight(1f))
        if (text.isNotBlank()) TextButton({ store.set(secret, text); text = ""; saved = true }) { Text("Save") }
        else if (saved) TextButton({ store.set(secret, ""); saved = false }) { Text("Remove") }
    }
}
