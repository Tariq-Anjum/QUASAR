package dev.localnotes.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.isSystemInDarkTheme
import dev.localnotes.core.content.Budget
import dev.localnotes.core.content.Checklist
import dev.localnotes.core.content.Diary
import dev.localnotes.core.content.Itinerary
import dev.localnotes.core.content.Markdown
import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.NoteFilter
import dev.localnotes.data.SyncStatus
import dev.localnotes.ui.components.blurb
import dev.localnotes.ui.components.icon
import dev.localnotes.ui.theme.accent
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
    startFilter: NoteFilter? = null,
    vm: HomeViewModel = viewModel(),
) {
    val notes by vm.notes.collectAsState()
    val folders by vm.folders.collectAsState()
    val tags by vm.tags.collectAsState()
    val filter by vm.filter.collectAsState()
    val query by vm.query.collectAsState()
    val sync by vm.syncStatus.collectAsState()
    val drawer = rememberDrawerState(androidx.compose.material3.DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var showPicker by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var folderDialog by remember { mutableStateOf<FolderDialog?>(null) }
    var moveNote by remember { mutableStateOf<Note?>(null) }

    LaunchedEffect(startFilter) { if (startFilter != null) vm.filter.value = startFilter }
    LaunchedEffect(Unit) { vm.syncOnOpenOnce() }

    fun trashWithUndo(note: Note) {
        vm.trash(note.id)
        scope.launch {
            val r = snackbar.showSnackbar("Moved to the bin", actionLabel = "Undo")
            if (r == SnackbarResult.ActionPerformed) vm.restore(note.id)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            Drawer(
                filter = filter, folders = folders, tags = tags,
                onPick = { vm.filter.value = it; scope.launch { drawer.close() } },
                onNewFolder = { folderDialog = FolderDialog.New(null) },
                onFolderMenu = { folderDialog = FolderDialog.Edit(it) },
                onSettings = { scope.launch { drawer.close() }; onSettings() },
            )
        },
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    navigationIcon = { IconButton({ scope.launch { drawer.open() } }) { Icon(Icons.Outlined.Menu, "Menu") } },
                    title = {
                        if (searching) TextField(
                            value = query, onValueChange = { vm.query.value = it },
                            placeholder = { Text("Search notes") }, singleLine = true,
                            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent),
                            modifier = Modifier.fillMaxWidth(),
                        ) else Text(filterTitle(filter, folders))
                    },
                    actions = {
                        IconButton({ searching = !searching; if (!searching) vm.query.value = "" }) { Icon(Icons.Outlined.Search, "Search") }
                        IconButton(vm::syncNow) { Icon(Icons.Outlined.Sync, "Sync now") }
                    },
                )
            },
            floatingActionButton = {
                if (filter != NoteFilter.Trash) ExtendedFloatingActionButton(
                    onClick = { showPicker = true },
                    icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New") },
                )
            },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                if (sync is SyncStatus.Running) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (filter == NoteFilter.Trash && notes.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Notes here are removed for good after 30 days.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(vm::emptyTrash) { Text("Empty bin") }
                    }
                }
                if (notes.isEmpty()) EmptyState(filter, query)
                else LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Adaptive(170.dp),
                    contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 10.dp,
                ) {
                    items(notes, key = { it.id }) { note ->
                        NoteCard(
                            note = note, folders = folders, inTrash = filter == NoteFilter.Trash,
                            onOpen = { onOpen(note.id) },
                            onPin = { vm.togglePin(note) },
                            onMove = { moveNote = note },
                            onTrash = { trashWithUndo(note) },
                            onRestore = { vm.restore(note.id) },
                            onDeleteForever = { vm.deleteForever(note.id) },
                        )
                    }
                }
            }
        }
    }

    if (showPicker) ModalBottomSheet(onDismissRequest = { showPicker = false }) {
        Text("What do you want to make?", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            items(NoteType.entries) { t ->
                ListItem(
                    leadingContent = {
                        Box(Modifier.size(40.dp).background(t.accent(isSystemInDarkTheme()).copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(t.icon, null, tint = t.accent(isSystemInDarkTheme()))
                        }
                    },
                    headlineContent = { Text(t.label) },
                    supportingContent = { Text(t.blurb) },
                    modifier = Modifier.combinedClickableCompat {
                        showPicker = false
                        scope.launch { onOpen(vm.newNote(t)) }
                    },
                )
            }
        }
    }

    folderDialog?.let { d ->
        FolderEditDialog(d, folders,
            onDismiss = { folderDialog = null },
            onCreate = { name, parent -> vm.createFolder(name, parent); folderDialog = null },
            onRename = { id, name -> vm.renameFolder(id, name); folderDialog = null },
            onDelete = { id -> vm.deleteFolder(id); folderDialog = null },
            onAddSub = { parent -> folderDialog = FolderDialog.New(parent) },
        )
    }

    moveNote?.let { n ->
        FolderPickerDialog(folders, current = n.folderId, onDismiss = { moveNote = null }, onPick = { vm.move(n.id, it); moveNote = null })
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.then(Modifier.combinedClickable(onClick = onClick))

private fun filterTitle(f: NoteFilter, folders: List<Folder>) = when (f) {
    NoteFilter.All -> "All notes"
    NoteFilter.Pinned -> "Pinned"
    NoteFilter.Trash -> "Bin"
    is NoteFilter.OfType -> f.type.label
    is NoteFilter.InFolder -> folders.firstOrNull { it.id == f.folderId }?.name ?: "Folder"
    is NoteFilter.WithTag -> "#${f.tag}"
}

@Composable
private fun EmptyState(filter: NoteFilter, query: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.StickyNote2, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.size(12.dp))
        Text(when {
            query.isNotBlank() -> "Nothing matches \"$query\""
            filter == NoteFilter.Trash -> "The bin is empty"
            else -> "No notes yet. Tap New to start."
        }, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NoteCard(
    note: Note, folders: List<Folder>, inTrash: Boolean,
    onOpen: () -> Unit, onPin: () -> Unit, onMove: () -> Unit, onTrash: () -> Unit,
    onRestore: () -> Unit, onDeleteForever: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val dark = isSystemInDarkTheme()
    Box {
        Card(
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = { if (inTrash) menu = true else onOpen() }, onLongClick = { menu = true }),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(note.type.icon, null, Modifier.size(16.dp), tint = note.type.accent(dark))
                    Spacer(Modifier.width(6.dp))
                    Text(note.title.ifBlank { note.type.label }, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (note.pinned) Icon(Icons.Outlined.PushPin, "Pinned", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Preview(note)
                val folder = folders.firstOrNull { it.id == note.folderId }
                if (folder != null || note.tags.isNotEmpty()) {
                    Text((listOfNotNull(folder?.let { "📁 ${it.name}" }) + note.tags.map { "#$it" }).joinToString("  "),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(note.updatedAt)),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
        DropdownMenu(menu, { menu = false }) {
            if (inTrash) {
                DropdownMenuItem({ Text("Restore") }, { menu = false; onRestore() })
                DropdownMenuItem({ Text("Delete forever") }, { menu = false; onDeleteForever() })
            } else {
                DropdownMenuItem({ Text(if (note.pinned) "Unpin" else "Pin to top") }, { menu = false; onPin() }, leadingIcon = { Icon(Icons.Outlined.PushPin, null) })
                DropdownMenuItem({ Text("Move to folder") }, { menu = false; onMove() }, leadingIcon = { Icon(Icons.Outlined.Folder, null) })
                DropdownMenuItem({ Text("Move to bin") }, { menu = false; onTrash() }, leadingIcon = { Icon(Icons.Outlined.Delete, null) })
            }
        }
    }
}

@Composable
private fun Preview(note: Note) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.bodySmall
    when (note.type) {
        NoteType.CHECKLIST, NoteType.TODO -> {
            val items = Checklist.parse(note.body)
            val (done, total) = Checklist.progress(items)
            items.take(4).forEach { Text((if (it.done) "☑ " else "☐ ") + it.text, style = style, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            note.dueAt?.let { Text("Due " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
        }
        NoteType.BUDGET -> {
            val b = Budget.fromJson(note.data)
            Text("Left: ${b.currency} ${b.balance.toPlainString()}", style = MaterialTheme.typography.bodyMedium,
                color = if (b.balance.signum() < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            Text("In ${b.income.toPlainString()} · Out ${b.expenses.toPlainString()}", style = style, color = muted)
        }
        NoteType.ITINERARY -> {
            val it = Itinerary.fromJson(note.data)
            val days = it.byDay()
            Text("${days.size} day(s) · ${it.stops.size} stop(s)", style = style, color = muted)
            it.sorted().take(3).forEach { s -> Text("${s.date} ${s.time}  ${s.place}".trim(), style = style, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        NoteType.DIARY -> {
            Diary.mood(note.data)?.let { Text("Mood: ${it.label}", style = MaterialTheme.typography.labelMedium) }
            Text(note.body, style = style, color = muted, maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        NoteType.MARKDOWN -> Text(Markdown.plain(note.body), style = style, color = muted, maxLines = 8, overflow = TextOverflow.Ellipsis)
        NoteType.VOICE -> Text(note.body.ifBlank { "🎙️ Recording" }, style = style, color = muted, maxLines = 6, overflow = TextOverflow.Ellipsis)
        NoteType.TEXT -> if (note.body.isNotBlank()) Text(note.body, style = style, color = muted, maxLines = 8, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Drawer(
    filter: NoteFilter, folders: List<Folder>, tags: List<String>,
    onPick: (NoteFilter) -> Unit, onNewFolder: () -> Unit, onFolderMenu: (Folder) -> Unit, onSettings: () -> Unit,
) {
    ModalDrawerSheet {
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            item { Text("QUASAR", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge) }
            item { NavigationDrawerItem(label = { Text("All notes") }, selected = filter == NoteFilter.All, onClick = { onPick(NoteFilter.All) }, icon = { Icon(Icons.Outlined.StickyNote2, null) }) }
            item { NavigationDrawerItem(label = { Text("Pinned") }, selected = filter == NoteFilter.Pinned, onClick = { onPick(NoteFilter.Pinned) }, icon = { Icon(Icons.Outlined.PushPin, null) }) }
            item { SectionHeader("Kinds") }
            items(NoteType.entries) { t ->
                NavigationDrawerItem(label = { Text(t.label) }, selected = filter == NoteFilter.OfType(t), onClick = { onPick(NoteFilter.OfType(t)) }, icon = { Icon(t.icon, null) })
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionHeader("Folders", Modifier.weight(1f))
                    IconButton(onNewFolder) { Icon(Icons.Outlined.CreateNewFolder, "New folder") }
                }
            }
            items(folderTree(folders)) { (folder, depth) ->
                NavigationDrawerItem(
                    label = { Text(folder.name) },
                    selected = filter == NoteFilter.InFolder(folder.id),
                    onClick = { onPick(NoteFilter.InFolder(folder.id)) },
                    icon = { Icon(Icons.Outlined.Folder, null) },
                    badge = { TextButton({ onFolderMenu(folder) }) { Text("•••") } },
                    modifier = Modifier.padding(start = (depth * 16).dp),
                )
            }
            if (tags.isNotEmpty()) {
                item { SectionHeader("Tags") }
                items(tags) { t ->
                    NavigationDrawerItem(label = { Text("#$t") }, selected = filter == NoteFilter.WithTag(t), onClick = { onPick(NoteFilter.WithTag(t)) }, icon = { Icon(Icons.Outlined.Label, null) })
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { NavigationDrawerItem(label = { Text("Bin") }, selected = filter == NoteFilter.Trash, onClick = { onPick(NoteFilter.Trash) }, icon = { Icon(Icons.Outlined.Delete, null) }) }
            item { NavigationDrawerItem(label = { Text("Settings") }, selected = false, onClick = onSettings, icon = { Icon(Icons.Outlined.Settings, null) }) }
        }
    }
}

@Composable
private fun SectionHeader(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

/** Folders in display order with their depth, so sub-folders sit under their parent. */
fun folderTree(folders: List<Folder>): List<Pair<Folder, Int>> {
    val byParent = folders.groupBy { it.parentId }
    val out = mutableListOf<Pair<Folder, Int>>()
    fun walk(parent: String?, depth: Int) {
        byParent[parent].orEmpty().sortedBy { it.name.lowercase() }.forEach { out += it to depth; if (depth < 6) walk(it.id, depth + 1) }
    }
    walk(null, 0)
    // Folders whose parent is missing still show, at the top level.
    folders.filter { f -> out.none { it.first.id == f.id } }.forEach { out += it to 0 }
    return out
}

sealed interface FolderDialog {
    data class New(val parentId: String?) : FolderDialog
    data class Edit(val folder: Folder) : FolderDialog
}

@Composable
private fun FolderEditDialog(
    d: FolderDialog, folders: List<Folder>, onDismiss: () -> Unit,
    onCreate: (String, String?) -> Unit, onRename: (String, String) -> Unit, onDelete: (String) -> Unit, onAddSub: (String) -> Unit,
) {
    var name by remember(d) { mutableStateOf((d as? FolderDialog.Edit)?.folder?.name ?: "") }
    var confirmDelete by remember(d) { mutableStateOf(false) }
    val parentName = (d as? FolderDialog.New)?.parentId?.let { p -> folders.firstOrNull { it.id == p }?.name }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(when (d) { is FolderDialog.New -> if (parentName != null) "New folder in $parentName" else "New folder"; is FolderDialog.Edit -> "Folder" }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                if (d is FolderDialog.Edit) {
                    TextButton({ onAddSub(d.folder.id) }) { Text("Add a folder inside this one") }
                    if (confirmDelete) Text("Notes inside will move out of the folder. They are not deleted.", style = MaterialTheme.typography.bodySmall)
                    TextButton({ if (confirmDelete) onDelete(d.folder.id) else confirmDelete = true }) {
                        Text(if (confirmDelete) "Yes, delete the folder" else "Delete folder", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                when (d) { is FolderDialog.New -> onCreate(name, d.parentId); is FolderDialog.Edit -> onRename(d.folder.id, name) }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun FolderPickerDialog(folders: List<Folder>, current: String?, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            LazyColumn {
                item { ListItem(headlineContent = { Text("No folder") }, modifier = Modifier.combinedClickableCompat { onPick(null) },
                    trailingContent = { if (current == null) Text("✓") }) }
                items(folderTree(folders)) { (f, depth) ->
                    ListItem(headlineContent = { Text(f.name) }, leadingContent = { Icon(Icons.Outlined.Folder, null) },
                        trailingContent = { if (current == f.id) Text("✓") },
                        modifier = Modifier.padding(start = (depth * 16).dp).combinedClickableCompat { onPick(f.id) })
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}
