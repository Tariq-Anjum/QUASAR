package dev.localnotes.ui.editor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.localnotes.core.ai.AiAction
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.ui.components.*
import dev.localnotes.ui.home.FolderPickerDialog
import dev.localnotes.ui.theme.*

@Composable
fun EditorScreen(onBack: () -> Unit, onDeleted: (String) -> Unit, vm: EditorViewModel = viewModel()) {
    val note by vm.note.collectAsState()
    val folders by vm.folders.collectAsState()
    val ai by vm.ai.collectAsState()
    val ctx = LocalContext.current
    var aiMenu by remember { mutableStateOf(false) }
    var pickFolder by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val n = note ?: return
    val layer = rememberLayerBackdrop()

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(layer).wallpaper(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.safeDrawingPadding().padding(bottom = 78.dp).widthIn(max = 720.dp).fillMaxSize()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack)
                    Text(n.type.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    RoundButton(if (n.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        if (n.pinned) "Unpin" else "Pin", n.pinned) { vm.setPinned(!n.pinned) }
                }
                TextField(
                    value = n.title, onValueChange = { t -> vm.update { it.copy(title = t) } },
                    placeholder = { Text("Title", style = MaterialTheme.typography.headlineLarge) },
                    textStyle = MaterialTheme.typography.headlineLarge, colors = plainField(),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Title" },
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
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    folders.firstOrNull { it.id == n.folderId }?.let {
                        AssistChip(onClick = { pickFolder = true }, label = { Text(it.name) }, leadingIcon = { Icon(Icons.Outlined.Folder, null) })
                    }
                    n.tags.forEach { t ->
                        InputChip(selected = false, onClick = { vm.removeTag(t) }, label = { Text("#$t") },
                            trailingIcon = { Icon(Icons.Outlined.Close, "Remove tag $t") })
                    }
                }
            }
        }
        Row(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(8.dp)
            .widthIn(max = 440.dp).fillMaxWidth().glass(Bar, layer).padding(6.dp)
            .horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.SpaceEvenly) {
            Box {
                IconButton({ aiMenu = true }) { Icon(Icons.Outlined.AutoAwesome, "AI help") }
                DropdownMenu(aiMenu, { aiMenu = false }, shape = Tile) {
                    AiAction.entries.forEach { a -> DropdownMenuItem({ Text(a.label) }, { aiMenu = false; vm.runAi(a) }) }
                }
            }
            IconButton({ adding = true }) { Icon(Icons.Outlined.Tag, "Add a tag") }
            IconButton({ pickFolder = true }) { Icon(Icons.Outlined.Folder, "Move to folder") }
            IconButton({
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, n.title).putExtra(Intent.EXTRA_TEXT,
                        listOf(n.title, n.body).filter { it.isNotBlank() }.joinToString("\n\n")), null))
            }) { Icon(Icons.Outlined.Share, "Share") }
            IconButton({ vm.moveToTrash { onDeleted(n.id) } }) { Icon(Icons.Outlined.Delete, "Move to bin") }
        }
    }
    if (adding) TagDialog(n, vm) { adding = false }
    if (pickFolder) FolderPickerDialog(folders, n.folderId, onDismiss = { pickFolder = false }, onPick = { vm.setFolder(it); pickFolder = false })

    when (val a = ai) {
        is AiState.Working -> GlassDialog({}, confirmButton = {}, title = { Text(a.action.label) },
            text = { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { CircularProgressIndicator(); Text("Thinking…") } })
        is AiState.Result -> GlassDialog(
            onDismissRequest = vm::dismissAi, title = { Text(a.action.label) },
            text = { Text(a.text) },
            confirmButton = { TextButton({ vm.applyAi(a) }) { Text(applyLabel(a.action)) } },
            dismissButton = { TextButton(vm::dismissAi) { Text("Close") } },
        )
        is AiState.Failed -> GlassDialog(vm::dismissAi, confirmButton = { TextButton(vm::dismissAi) { Text("OK") } },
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
private fun PlainBody(n: Note, vm: EditorViewModel, hint: String = "Start writing…") {
    TextField(
        value = n.body, onValueChange = { b -> vm.update { it.copy(body = b) } },
        placeholder = { Text(hint) }, colors = plainField(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagDialog(n: Note, vm: EditorViewModel, close: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val all by vm.allTags.collectAsState()
    GlassDialog(
        onDismissRequest = close,
        title = { Text("Add a tag") },
        text = {
            Column {
                OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text("e.g. work") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.addTag(text); close() }))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    all.filter { it !in n.tags && it.startsWith(text.trim().lowercase()) }.take(12).forEach { t ->
                        AssistChip(onClick = { vm.addTag(t); close() }, label = { Text("#$t") })
                    }
                }
            }
        },
        confirmButton = { TextButton({ vm.addTag(text); close() }) { Text("Add") } },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@Composable
private fun VoiceEditor(n: Note, vm: EditorViewModel) {
    val ctx = LocalContext.current
    val v by vm.voice.collectAsState()
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startRecording() }
    var replace by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { player?.release() } }
    fun record() {
        player?.release()
        player = null
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            vm.startRecording()
        else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    if (replace) GlassDialog(
        onDismissRequest = { replace = false },
        title = { Text("Replace recording?") },
        text = { Text("The old audio will be lost. Your written text will stay.") },
        confirmButton = { TextButton({ replace = false; record() }) { Text("Replace") } },
        dismissButton = { TextButton({ replace = false }) { Text("Cancel") } },
    )
    Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (v.recording) {
            Button(vm::stopRecording) { Text("Stop recording") }
            LinearProgressIndicator(progress = { v.level }, modifier = Modifier.fillMaxWidth().height(14.dp)
                .semantics { contentDescription = "Microphone level" })
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ if (n.audioFile != null) replace = true else record() }, enabled = !v.transcribing) {
                Icon(Icons.Outlined.Mic, null)
                Text(if (n.audioFile == null) "Record" else "Record again")
            }
            vm.recordingFile()?.let { f ->
                OutlinedButton({
                    player?.release()
                    player = MediaPlayer.create(ctx, android.net.Uri.fromFile(f))?.apply {
                        setOnCompletionListener { it.release(); player = null }
                        start()
                    }
                }) { Text("Play") }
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
