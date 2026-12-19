package dev.localnotes.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.localnotes.app
import dev.localnotes.core.ai.AiChange
import dev.localnotes.core.ai.AiEdits
import dev.localnotes.core.ai.AiProposal
import dev.localnotes.core.ai.AiTasks
import dev.localnotes.core.ai.AiVendor
import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.widget.QuickNoteWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AiTaskScreen(folderId: String?, onBack: () -> Unit) {
    AiTaskPanel(folderId, null, onBack)
}

@Composable
internal fun AiTaskPanel(folderId: String?, noteId: String?, onBack: () -> Unit) {
    val app = LocalContext.current.app
    val settings by app.settings.state.collectAsState()
    val coroutine = rememberCoroutineScope()
    var instruction by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf(folderId) }
    var vendor by rememberSaveable { mutableStateOf(settings.aiVendor) }
    var snapshot by remember { mutableStateOf<Pair<List<Note>, List<Folder>>?>(null) }
    var review by remember { mutableStateOf<AiReview?>(null) }
    var picked by remember { mutableStateOf(emptySet<Int>()) }
    var undo by remember { mutableStateOf<AiEdits?>(null) }
    var busy by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(folder, noteId) { snapshot = app.repo.aiScope(noteId, folder) }
    fun run(label: String, block: suspend () -> Unit) {
        busy = label
        message = ""
        coroutine.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong. Try again."
            } finally {
                busy = ""
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onBack) { Text("Back") }
                Text("Ask AI", style = MaterialTheme.typography.titleLarge)
            }
            val scope = snapshot
            if (scope != null) {
                val (notes, folders) = scope
                val scopeName = if (folder == null) "All notes" else folders.firstOrNull { it.id == folder }?.name
                if (noteId == null) {
                    AiPicker(scopeName ?: "Folder unavailable",
                        listOf(null to "All notes") + folders.map { it.id to it.name }, busy.isEmpty()) {
                        if (folder != it) {
                            snapshot = null
                            folder = it
                        }
                    }
                }
                AiPicker(vendor.label, AiVendor.entries.map { it to it.label }, busy.isEmpty()) { vendor = it }
                OutlinedTextField(instruction, { if (it.length <= 4_000) instruction = it },
                    label = { Text("Ask or tell the AI") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                    enabled = busy.isEmpty())
                Text("${count(notes.size, "note")} will be sent to ${vendor.label}. Folder names are included. Large requests may use batches or shorter excerpts.")
                Button(enabled = busy.isEmpty() && instruction.isNotBlank() && scopeName != null && (noteId == null || notes.isNotEmpty()), onClick = {
                    val request = instruction
                    val chosen = vendor
                    review = null
                    picked = emptySet()
                    run("Waiting for ${chosen.label}…") {
                        val batches = withContext(Dispatchers.Default) { AiTasks.batches(request, notes, folders) }
                        val responses = batches.mapIndexed { index, batch ->
                            busy = "Asking ${chosen.label} (${index + 1} of ${batches.size})…"
                            val answer = app.askAi(batch.prompt, chosen)
                            withContext(Dispatchers.Default) { AiTasks.parse(answer, batch.notes, folders, batch.excerpts) }
                        }
                        review = AiReview(responses, notes, folders)
                    }
                }) { Text("Send") }
            }
            if (busy.isNotEmpty()) Text(busy)
            if (message.isNotEmpty()) Text(message)
            undo?.let { edits ->
                OutlinedButton(enabled = busy.isEmpty(), onClick = {
                    run("Undoing…") {
                        val skipped = app.repo.undoAi(edits)
                        QuickNoteWidget.refresh(app)
                        undo = null
                        message = if (skipped == 0) "Changes undone." else "Undone. $skipped items had changed and were skipped."
                        snapshot = app.repo.aiScope(noteId, folder)
                    }
                }) { Text("Undo") }
            }
            review?.let { result ->
                Proposal(result, picked, busy.isEmpty(), { picked = it }, { index ->
                    picked = if (index in picked) picked - index else picked + index
                }) {
                    run("Applying changes…") {
                        val changes = result.changes.filterIndexed { index, _ -> index in picked }
                        val edits = app.repo.applyAi(changes, result.notes, result.folders)
                        QuickNoteWidget.refresh(app)
                        if (edits.notes.isNotEmpty() || edits.folders.isNotEmpty()) undo = edits
                        review = null
                        picked = emptySet()
                        message = "${count(edits.notes.size, "note")} changed. ${count(edits.folders.size, "folder")} created." +
                            if (edits.skipped > 0) " ${edits.skipped} changes skipped because a note or folder changed or was unavailable." else ""
                        snapshot = app.repo.aiScope(noteId, folder)
                    }
                }
            }
        }
    }
}

private class AiReview(val proposals: List<AiProposal>, val notes: List<Note>, val folders: List<Folder>) {
    val changes = proposals.flatMap { it.changes }
    private val noteNames = notes.associate { it.id to it.title.ifBlank { "Untitled note (${it.id.take(8)})" } }
    private val folderNames = (folders + changes.filterIsInstance<AiChange.AddFolder>().map { it.folder })
        .associate { it.id to it.name }

    private fun folder(id: String?) = id?.let(folderNames::get) ?: "No folder"

    fun describe(change: AiChange): String = when (change) {
        is AiChange.Rename -> "Rename “${noteNames[change.id]}” to “${change.title}”"
        is AiChange.Move -> "Move “${noteNames[change.id]}” to ${folder(change.folderId)}"
        is AiChange.Tag -> "Set tags on “${noteNames[change.id]}”\n${change.tags.joinToString(", ").ifEmpty { "Clear all tags" }}"
        is AiChange.Edit -> "Replace text in “${noteNames[change.id]}”\n${change.body.ifEmpty { "(Empty text)" }}"
        is AiChange.Bin -> "Move “${noteNames[change.id]}” to Bin"
        is AiChange.AddFolder -> "Create folder “${change.folder.name}” in ${folder(change.folder.parentId)}"
        is AiChange.AddNote -> {
            val action = if (change.sources.isEmpty()) "Create note" else
                "Merge ${change.sources.joinToString { "“${noteNames[it]}”" }} into a new note"
            "$action “${change.note.title}” in ${folder(change.note.folderId)}\n${change.note.body}"
        }
    }
}

@Composable
private fun Proposal(review: AiReview, picked: Set<Int>, enabled: Boolean, pick: (Set<Int>) -> Unit, toggle: (Int) -> Unit, apply: () -> Unit) {
    review.proposals.forEach { if (it.answer.isNotBlank()) Text(it.answer) }
    if (review.changes.isEmpty()) return
    Text("Proposed changes", style = MaterialTheme.typography.titleMedium)
    val all = review.changes.indices.toSet()
    TextButton({ pick(if (picked == all) emptySet() else all) }, enabled = enabled) {
        Text(if (picked == all) "Clear all" else "Select all ${all.size}")
    }
    review.changes.forEachIndexed { index, change ->
        Row(Modifier.fillMaxWidth().toggleable(index in picked, enabled = enabled, role = Role.Checkbox,
            onValueChange = { toggle(index) }).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(index in picked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
            Text(review.describe(change))
        }
    }
    Button(apply, enabled = enabled && picked.isNotEmpty()) { Text("Apply ${count(picked.size, "change")}") }
}

private fun count(amount: Int, noun: String) = "$amount $noun" + if (amount == 1) "" else "s"

@Composable
internal fun <T> AiPicker(label: String, entries: List<Pair<T, String>>, enabled: Boolean = true, pick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        OutlinedButton({ open = true }, enabled = enabled) { Text(label) }
        DropdownMenu(open, { open = false }) {
            entries.forEach { (value, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { open = false; pick(value) })
            }
        }
    }
}
