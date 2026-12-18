package dev.localnotes.ui.docs

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.util.Locale
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.localnotes.data.CloudFile
import dev.localnotes.ui.components.Bar
import dev.localnotes.ui.components.GlassDialog
import dev.localnotes.ui.components.RoundButton
import dev.localnotes.ui.components.Tile
import dev.localnotes.ui.components.glass
import dev.localnotes.ui.components.plainField
import dev.localnotes.ui.components.press
import dev.localnotes.ui.theme.LocalGlass
import dev.localnotes.ui.theme.wallpaper
import kotlinx.coroutines.launch

@Composable
fun DocsScreen(
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenSettings: () -> Unit,
    vm: DocsViewModel = viewModel(),
) {
    val docUi by vm.docUi.collectAsState()
    val oneDrive by vm.oneDrive.collectAsState()
    val path by vm.path.collectAsState()
    val query by vm.query.collectAsState()
    val searchWords by vm.searchWords.collectAsState()
    val searching = searchWords.isNotEmpty()
    val question by vm.question.collectAsState()
    val aiUi by vm.aiUi.collectAsState()
    val savingNote by vm.savingNote.collectAsState()
    val saveError by vm.saveError.collectAsState()

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val pickDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.openLocal(uri)
    }

    fun showSaved(noteId: String) {
        scope.launch {
            if (snackbar.showSnackbar("Saved to your notes", "Open", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                onOpenNote(noteId)
            }
        }
    }

    when (val open = docUi) {
        is DocLoadUi.Open -> {
            BackHandler { vm.closeDoc() }
            DocReader(
                docName = open.doc.name,
                chunks = open.chunks,
                question = question,
                aiUi = aiUi,
                savingNote = savingNote,
                saveError = saveError,
                snackbar = snackbar,
                onBack = vm::closeDoc,
                onQuestionChange = vm::updateQuestion,
                onSaveDocAsNote = { vm.saveAsNote(open.doc.name, open.doc.text, ::showSaved) },
                onSummarise = vm::summarise,
                onAsk = vm::ask,
                onDismissAi = vm::dismissAi,
                onSaveAiAsNote = { title, answer ->
                    vm.saveAsNote("${open.doc.name} — $title", answer) { id ->
                        vm.dismissAi()
                        showSaved(id)
                    }
                },
                onOpenSettings = onOpenSettings,
            )
        }

        else -> {
            BackHandler(searching || path.isNotEmpty() || docUi is DocLoadUi.Loading || docUi is DocLoadUi.Failed) {
                when {
                    docUi is DocLoadUi.Loading || docUi is DocLoadUi.Failed -> vm.closeDoc()
                    !vm.goUp() -> onBack()
                }
            }
            DocsBrowser(
                oneDrive = oneDrive,
                path = path,
                query = query,
                searchWords = searchWords,
                docUi = docUi,
                onBack = { if (!vm.goUp()) onBack() },
                onPickFile = { pickDocument.launch(arrayOf("*/*")) },
                onQueryChange = vm::updateQuery,
                onSearch = vm::searchOneDrive,
                onGoUp = { vm.goUp() },
                onRefresh = vm::refreshOneDrive,
                onOpenFolder = vm::openFolder,
                onOpenFile = vm::openOneDrive,
                onDismissDocState = vm::closeDoc,
                onOpenSettings = onOpenSettings,
            )
        }
    }
}

@Composable
private fun DocsBrowser(
    oneDrive: OneDriveUi,
    path: String,
    query: String,
    searchWords: String,
    docUi: DocLoadUi,
    onBack: () -> Unit,
    onPickFile: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onGoUp: () -> Unit,
    onRefresh: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenFile: (CloudFile) -> Unit,
    onDismissDocState: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val edges = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val searching = searchWords.isNotEmpty()

    Box(Modifier.fillMaxSize().wallpaper().windowInsetsPadding(edges), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 720.dp).fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack)
                    Text("Documents", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
                }
            }

            item {
                Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Google Drive or phone", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                    Text(
                        "Open a PDF, Word, PowerPoint, Excel, or text file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalGlass.current.muted,
                    )
                    Button(onClick = onPickFile) { Text("Open a file") }
                }
            }

            item {
                Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("OneDrive", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            label = { Text("Search OneDrive") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); onSearch() }),
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton({ onQueryChange(""); if (searching) onSearch() }) {
                                        Icon(Icons.Outlined.Close, "Clear search")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        RoundButton(Icons.Outlined.Search, "Search OneDrive") {
                            focus.clearFocus()
                            onSearch()
                        }
                    }
                    Text(
                        "The first search of the day is slow while QUASAR lists your file names.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalGlass.current.muted,
                    )
                    if (searching || path.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onGoUp) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, Modifier.size(18.dp))
                                Text(if (searching) "Back to folder" else "Back", Modifier.padding(start = 6.dp))
                            }
                            Text(
                                if (searching) "Results for \"$searchWords\"" else "/$path",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalGlass.current.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            when (oneDrive) {
                OneDriveUi.Loading -> item {
                    Row(
                        Modifier.fillMaxWidth().glass().padding(20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(if (searching) "Searching OneDrive…" else "Loading OneDrive…")
                    }
                }

                is OneDriveUi.Failed -> item {
                    Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(oneDrive.message, color = LocalGlass.current.danger)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (oneDrive.goToSettings) {
                                Button(onClick = onOpenSettings) { Text("Go to Settings") }
                            }
                            OutlinedButton(onClick = onRefresh) { Text("Try again") }
                        }
                    }
                }

                is OneDriveUi.Ready -> {
                    if (oneDrive.files.isEmpty()) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().glass().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    if (searching) "No matching files found" else "This folder is empty",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    if (searching) "Try another word." else "Put files in OneDrive, or open one from your phone above.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalGlass.current.muted,
                                )
                            }
                        }
                    } else {
                        items(oneDrive.files, key = { it.path }) { file ->
                            OneDriveRow(file) {
                                if (file.folder) onOpenFolder(file.path) else onOpenFile(file)
                            }
                        }
                    }
                }
            }
        }
    }

    when (docUi) {
        is DocLoadUi.Loading -> GlassDialog(
            onDismissRequest = onDismissDocState,
            title = { Text("Opening document") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text(docUi.label)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismissDocState) { Text("Cancel") } },
        )

        is DocLoadUi.Failed -> GlassDialog(
            onDismissRequest = onDismissDocState,
            title = { Text("Couldn't open file") },
            text = { Text(docUi.message) },
            confirmButton = {
                if (docUi.goToSettings) TextButton(onClick = { onDismissDocState(); onOpenSettings() }) { Text("Settings") }
                else TextButton(onClick = onDismissDocState) { Text("OK") }
            },
            dismissButton = {
                if (docUi.goToSettings) TextButton(onClick = onDismissDocState) { Text("Close") }
            },
        )

        else -> Unit
    }
}

@Composable
private fun OneDriveRow(file: CloudFile, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().glass(Tile).press(onClick).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (file.folder) Icons.Outlined.Folder else Icons.Outlined.Description, null)
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!file.folder && file.size > 0) {
                Text(formatSize(file.size), style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.muted)
            }
        }
    }
}

@Composable
private fun DocReader(
    docName: String,
    chunks: List<String>,
    question: String,
    aiUi: DocAiUi,
    savingNote: Boolean,
    saveError: String,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onQuestionChange: (String) -> Unit,
    onSaveDocAsNote: () -> Unit,
    onSummarise: () -> Unit,
    onAsk: () -> Unit,
    onDismissAi: () -> Unit,
    onSaveAiAsNote: (title: String, answer: String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val layer = rememberLayerBackdrop()
    val focus = LocalFocusManager.current
    val edges = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)

    Column(Modifier.fillMaxSize().wallpaper().windowInsetsPadding(edges)) {
        Row(
            Modifier.fillMaxWidth().widthIn(max = 720.dp).align(Alignment.CenterHorizontally)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack)
            Text(
                docName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 720.dp).fillMaxSize().layerBackdrop(layer),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (chunks.isEmpty()) {
                    item { Text("This document has no text.", color = LocalGlass.current.muted) }
                } else {
                    itemsIndexed(chunks) { index, chunk ->
                        SelectionContainer {
                            val text = if (index == chunks.lastIndex) chunk else chunk.removeSuffix("\n")
                            Text(text, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp))
        }

        Column(
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = 720.dp).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .glass(Bar, layer).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onSaveDocAsNote, enabled = !savingNote) { Text("Save as note") }
                Button(onClick = onSummarise, enabled = !savingNote) { Text("Summarise") }
            }
            if (saveError.isNotEmpty() && aiUi == DocAiUi.Idle) {
                Text(saveError, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(
                    value = question,
                    onValueChange = onQuestionChange,
                    placeholder = { Text("Ask about this") },
                    singleLine = true,
                    colors = plainField(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (question.isNotBlank() && !savingNote) {
                            focus.clearFocus()
                            onAsk()
                        }
                    }),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Ask about this" },
                )
                IconButton(
                    onClick = { focus.clearFocus(); onAsk() },
                    enabled = question.isNotBlank() && !savingNote,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, "Ask")
                }
            }
        }
    }

    when (aiUi) {
        is DocAiUi.Working -> GlassDialog(
            onDismissRequest = onDismissAi,
            title = { Text(aiUi.title) },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text("Thinking…")
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismissAi) { Text("Cancel") } },
        )

        is DocAiUi.Result -> GlassDialog(
            onDismissRequest = onDismissAi,
            title = { Text(aiUi.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (aiUi.partial) {
                        Text(
                            "This file is very long, so only the first part was used.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalGlass.current.muted,
                        )
                    }
                    SelectionContainer {
                        Text(aiUi.answer, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (saveError.isNotEmpty()) {
                        Text(saveError, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.danger)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !savingNote,
                    onClick = { onSaveAiAsNote(aiUi.title, aiUi.answer) },
                ) { Text("Save as note") }
            },
            dismissButton = { TextButton(onClick = onDismissAi) { Text("Close") } },
        )

        is DocAiUi.Failed -> GlassDialog(
            onDismissRequest = onDismissAi,
            title = { Text("AI didn't work") },
            text = { Text(aiUi.message) },
            confirmButton = {
                if (aiUi.goToSettings) TextButton(onClick = { onDismissAi(); onOpenSettings() }) { Text("Settings") }
                else TextButton(onClick = onDismissAi) { Text("OK") }
            },
            dismissButton = {
                if (aiUi.goToSettings) TextButton(onClick = onDismissAi) { Text("Close") }
            },
        )

        DocAiUi.Idle -> Unit
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
}
