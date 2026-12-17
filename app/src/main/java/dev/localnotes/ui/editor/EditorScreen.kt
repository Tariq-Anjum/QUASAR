package dev.localnotes.ui.editor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.localnotes.core.ai.AiAction
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.ui.home.FolderPickerDialog

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(onBack: () -> Unit, vm: EditorViewModel = viewModel()) {
    val note by vm.note.collectAsState()
    val folders by vm.folders.collectAsState()
    val ai by vm.ai.collectAsState()
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var aiMenu by remember { mutableStateOf(false) }
    var pickFolder by remember { mutableStateOf(false) }
    val n = note ?: return

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(n.type.label, style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    IconButton({ vm.setPinned(!n.pinned) }) {
                        Icon(if (n.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, if (n.pinned) "Unpin" else "Pin")
                    }
                    IconButton({ aiMenu = true }) { Icon(Icons.Outlined.AutoAwesome, "AI help") }
                    DropdownMenu(aiMenu, { aiMenu = false }) {
                        AiAction.entries.forEach { a -> DropdownMenuItem({ Text(a.label) }, { aiMenu = false; vm.runAi(a) }) }
                    }
                    IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Move to folder") }, { menu = false; pickFolder = true }, leadingIcon = { Icon(Icons.Outlined.Folder, null) })
                        DropdownMenuItem({ Text("Share") }, {
                            menu = false
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, n.title).putExtra(Intent.EXTRA_TEXT, listOf(n.title, n.body).filter { it.isNotBlank() }.joinToString("\n\n")), null))
                        }, leadingIcon = { Icon(Icons.Outlined.Share, null) })
                        DropdownMenuItem({ Text("Move to bin") }, { menu = false; vm.moveToTrash(onBack) }, leadingIcon = { Icon(Icons.Outlined.Delete, null) })
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            TextField(
                value = n.title, onValueChange = { t -> vm.update { it.copy(title = t) } },
                placeholder = { Text("Title") }, textStyle = MaterialTheme.typography.headlineSmall,
                colors = plainField(), modifier = Modifier.fillMaxWidth(),
            )
            when (n.type) {
                NoteType.TEXT -> PlainBody(n, vm)
                NoteType.MARKDOWN -> MarkdownEditor(n, vm)
                NoteType.CHECKLIST -> ChecklistEditor(n, vm, withDue = false)
                NoteType.TODO -> ChecklistEditor(n, vm, withDue = true)
                NoteType.DIARY -> DiaryEditor(n, vm)
                NoteType.BUDGET -> BudgetEditor(n, vm)
                NoteType.ITINERARY -> ItineraryEditor(n, vm)
                NoteType.VOICE -> VoiceEditor(n, vm)
            }
            TagRow(n, vm)
            folders.firstOrNull { it.id == n.folderId }?.let {
                AssistChip(onClick = { pickFolder = true }, label = { Text(it.name) }, leadingIcon = { Icon(Icons.Outlined.Folder, null) })
            }
            androidx.compose.foundation.layout.Spacer(Modifier.heightIn(min = 80.dp))
        }
    }

    if (pickFolder) FolderPickerDialog(folders, n.folderId, onDismiss = { pickFolder = false }, onPick = { vm.setFolder(it); pickFolder = false })

    when (val a = ai) {
        is AiState.Working -> AlertDialog({}, confirmButton = {}, title = { Text(a.action.label) },
            text = { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { CircularProgressIndicator(); Text("Thinking…") } })
        is AiState.Result -> AlertDialog(
            onDismissRequest = vm::dismissAi, title = { Text(a.action.label) },
            text = { Text(a.text, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ vm.applyAi(a) }) { Text(applyLabel(a.action)) } },
            dismissButton = { TextButton(vm::dismissAi) { Text("Close") } },
        )
        is AiState.Failed -> AlertDialog(vm::dismissAi, confirmButton = { TextButton(vm::dismissAi) { Text("OK") } },
            title = { Text("AI didn't work") }, text = { Text(a.message) })
        AiState.Idle -> Unit
    }
}

private fun applyLabel(a: AiAction) = when (a) {
    AiAction.SUMMARIZE -> "Add to note"
    AiAction.SUGGEST_TAGS -> "Add these tags"
    AiAction.EXTRACT_TODOS -> "Make a to-do list"
    AiAction.IMPROVE -> "Replace my text"
    AiAction.TITLE -> "Use this title"
}

@Composable
fun plainField() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
)

@Composable
private fun PlainBody(n: Note, vm: EditorViewModel, hint: String = "Start writing…") {
    TextField(
        value = n.body, onValueChange = { b -> vm.update { it.copy(body = b) } },
        placeholder = { Text(hint) }, colors = plainField(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagRow(n: Note, vm: EditorViewModel) {
    var adding by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val all by vm.allTags.collectAsState()
    FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        n.tags.forEach { t -> InputChip(selected = false, onClick = { vm.removeTag(t) }, label = { Text("#$t  ✕") }) }
        AssistChip(onClick = { adding = true }, label = { Text("+ Tag") })
    }
    if (adding) AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("Add a tag") },
        text = {
            Column {
                OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text("e.g. work") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.addTag(text); text = ""; adding = false }))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    all.filter { it !in n.tags && it.startsWith(text.trim().lowercase()) }.take(12).forEach { t ->
                        AssistChip(onClick = { vm.addTag(t); text = ""; adding = false }, label = { Text("#$t") })
                    }
                }
            }
        },
        confirmButton = { TextButton({ vm.addTag(text); text = ""; adding = false }) { Text("Add") } },
        dismissButton = { TextButton({ adding = false }) { Text("Cancel") } },
    )
}

@Composable
private fun VoiceEditor(n: Note, vm: EditorViewModel) {
    val ctx = LocalContext.current
    val v by vm.voice.collectAsState()
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startRecording() }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (v.recording) {
                androidx.compose.material3.Button(vm::stopRecording) { Text("■ Stop") }
                androidx.compose.material3.LinearProgressIndicator(progress = { v.level }, modifier = Modifier.weight(1f).padding(top = 18.dp))
            } else {
                androidx.compose.material3.Button({
                    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startRecording()
                    else askMic.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text(if (n.audioFile == null) "● Record" else "● Record more") }
                vm.recordingFile()?.let { f ->
                    androidx.compose.material3.OutlinedButton({
                        player?.release()
                        player = MediaPlayer().apply { setDataSource(f.absolutePath); prepare(); start(); setOnCompletionListener { it.release(); player = null } }
                    }) { Text("▶ Play") }
                }
            }
        }
        if (v.transcribing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { CircularProgressIndicator(Modifier.heightIn(max = 20.dp)); Text("Writing down what you said…") }
        v.downloading?.let { p ->
            Text("Downloading the speech model (about 75 MB)…")
            androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        }
        if (vm.engineInstalled && !vm.transcriberReady && v.downloading == null) {
            TextButton(vm::downloadModel) { Text("Download speech model (once, about 75 MB)") }
        }
        if (n.audioFile != null && vm.transcriberReady && !v.transcribing && !v.recording) {
            TextButton(vm::transcribe) { Text("Write it down again") }
        }
        v.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("Recordings stay on this phone. Only the written text syncs.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
    }
    PlainBody(n, vm, hint = "What you said shows up here. You can edit it.")
}
