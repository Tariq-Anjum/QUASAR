package dev.localnotes.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.localnotes.core.content.*
import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.NoteFilter
import dev.localnotes.data.SyncStatus
import dev.localnotes.ui.components.*
import dev.localnotes.ui.theme.*
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

private enum class Sheet { NEW, BROWSE }

private val SHORT_TIME_FMT = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val DAY_MONTH_FMT = DateTimeFormatter.ofPattern("d MMM")
private val HEADER_DATE_FMT = DateTimeFormatter.ofPattern("EEEE, d MMMM")

@Composable
fun HomeScreen(
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
    onDocs: () -> Unit = {},
    onAskAi: (String?) -> Unit = {},
    onSheetOpenChange: (Boolean) -> Unit = {},
    startFilter: NoteFilter? = null,
    onStartFilterApplied: () -> Unit = {},
    vm: HomeViewModel,
) {
    val notes by vm.notes.collectAsState()
    val folders by vm.folders.collectAsState()
    val tags by vm.tags.collectAsState()
    val filter by vm.filter.collectAsState()
    val query by vm.query.collectAsState()
    val sync by vm.syncStatus.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val layer = rememberLayerBackdrop()
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var folderDialog by remember { mutableStateOf<FolderDialog?>(null) }
    var moveNote by remember { mutableStateOf<Note?>(null) }
    val list = rememberLazyListState()
    var panelHeight by remember { mutableIntStateOf(0) }
    val trash = filter == NoteFilter.Trash

    LaunchedEffect(sheet) { onSheetOpenChange(sheet != null) }
    LaunchedEffect(Unit) { vm.syncOnOpenOnce() }
    LaunchedEffect(vm) {
        for (id in vm.deleted) {
            if (snackbar.showSnackbar("Moved to the bin", "Undo", duration = SnackbarDuration.Long)
                == SnackbarResult.ActionPerformed) vm.restore(id)
        }
    }
    fun pick(f: NoteFilter) {
        sheet = null
        searching = false
        vm.query.value = ""
        vm.filter.value = f
        scope.launch { list.scrollToItem(0) }
    }
    LaunchedEffect(startFilter) {
        if (startFilter != null) {
            pick(startFilter)
            onStartFilterApplied()
        }
    }
    BackHandler(searching || filter != NoteFilter.All) { pick(if (searching) filter else NoteFilter.All) }
    Box(Modifier.fillMaxSize()) {
        val captureLayer = sheet != null || searching || LocalScene.current != null
        // Blurred here too, or the sharp notes would show through the open panel.
        val base = if (sheet == null) Modifier else Modifier.clearAndSetSemantics {}
            .then(if (LocalGlass.current.solid) Modifier else Modifier.blur(28.dp))
        val layerMod = if (captureLayer) base.fillMaxSize().layerBackdrop(layer) else base.fillMaxSize()
        Column(layerMod
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (sync is SyncStatus.Running) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize(), state = list,
                contentPadding = PaddingValues(16.dp, if (searching) with(LocalDensity.current) {
                    panelHeight.toDp()
                } else 12.dp, 16.dp, (if (searching) 32.dp else 112.dp) + WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item(contentType = "header") {
                    if (searching) {
                        Text(if (query.isBlank()) "Recent notes" else if (notes.size == 1) "1 result" else "${notes.size} results",
                            style = MaterialTheme.typography.titleMedium)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(remember { LocalDate.now().format(HEADER_DATE_FMT) },
                                    style = MaterialTheme.typography.labelLarge, color = LocalGlass.current.muted)
                                Text(filterTitle(filter, folders), style = MaterialTheme.typography.headlineLarge,
                                    modifier = Modifier.semantics { heading() })
                            }
                            RoundButton(Icons.Outlined.AutoAwesome, "Ask AI") {
                                onAskAi((filter as? NoteFilter.InFolder)?.folderId)
                            }
                            RoundButton(Icons.Outlined.Sync, "Sync now") { vm.syncNow() }
                            RoundButton(Icons.Outlined.Settings, "Settings", onClick = onSettings)
                        }
                        if (trash && notes.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Notes stay here for 30 days.", Modifier.weight(1f))
                            TextButton(vm::emptyTrash) { Text("Empty bin") }
                        }
                    }
                }
                if (notes.isEmpty()) item(contentType = "empty") { EmptyState(filter, query) }
                items(notes, key = { it.id }, contentType = { it.type }) { note ->
                    NoteCard(note, folders, trash, onOpen = { onOpen(note.id) },
                        onPin = { vm.togglePin(note) }, onMove = { moveNote = note },
                        onTrash = { vm.trash(note.id) }, onRestore = { vm.restore(note.id) },
                        onDeleteForever = { vm.deleteForever(note.id) })
                }
            }
        }
        if (searching) Box(Modifier.align(Alignment.TopCenter).safeDrawingPadding()) {
            SearchPanel(query, filterTitle(filter, folders), layer, Modifier.onSizeChanged { panelHeight = it.height },
                { vm.query.value = it }, { pick(filter) })
        }
        if (sheet == null) Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
            .widthIn(max = 510.dp).padding(16.dp)) {
            SnackbarHost(snackbar)
            val dockLayer = if (LocalScene.current != null) layer else null
            if (!searching) Dock(dockLayer, filter, ::pick, { sheet = it }, {
                searching = true
                scope.launch { list.scrollToItem(0) }
            })
        }
        sheet?.let { panel ->
            BackHandler { sheet = null }
            Box(Modifier.fillMaxSize().background(LocalGlass.current.scrim)
                .clickable(interactionSource = null, indication = null) { sheet = null }.clearAndSetSemantics {})
            val title = if (panel == Sheet.NEW) "New note" else "Browse"
            Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(12.dp)
                .widthIn(max = 600.dp).fillMaxWidth().glass(Bar, layer, frosted = true).semantics { paneTitle = title }
                .padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Box(Modifier.weight(1f, fill = false)) {
                    if (panel == Sheet.NEW) NewTiles { type ->
                        sheet = null
                        scope.launch { onOpen(vm.newNote(type)) }
                    } else Browse(filter, folders, tags, ::pick,
                        { sheet = null; onDocs() },
                        { folderDialog = FolderDialog.New(null) },
                        { folderDialog = FolderDialog.Edit(it) },
                        { folder -> sheet = null; onAskAi(folder.id) })
                }
                Box(Modifier.align(Alignment.CenterHorizontally)) {
                    RoundButton(Icons.Outlined.Close, "Close") { sheet = null }
                }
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
        FolderPickerDialog(folders, n.folderId, { moveNote = null }) { vm.move(n.id, it); moveNote = null }
    }
}

@Composable
private fun Dock(layer: LayerBackdrop?, filter: NoteFilter, pick: (NoteFilter) -> Unit, open: (Sheet) -> Unit, search: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labels = maxWidth >= 400.dp && LocalDensity.current.fontScale <= 1.12f
        val wide = maxWidth >= 340.dp && LocalDensity.current.fontScale <= 1.3f
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).glass(Bar, layer, dock = true).padding(6.dp)) {
                @Composable
                fun Place(label: String, icon: ImageVector, active: Boolean = false, click: () -> Unit) {
                    val bg = if (active) Modifier.background(glassSelectionColor(), Bar) else Modifier
                    val ink = if (active) LocalGlass.current.onInk else LocalGlass.current.ink
                    Column(Modifier.weight(1f).height(54.dp).then(bg).semantics { selected = active }
                        .press(click), Arrangement.Center, Alignment.CenterHorizontally) {
                        Icon(icon, if (labels) null else label, tint = ink)
                        if (labels) Text(label, style = MaterialTheme.typography.labelMedium, color = ink)
                    }
                }
                Place("Notes", Icons.AutoMirrored.Outlined.StickyNote2, filter == NoteFilter.All) { pick(NoteFilter.All) }
                Place("Pinned", Icons.Outlined.PushPin, filter == NoteFilter.Pinned) { pick(NoteFilter.Pinned) }
                Place("Browse", Icons.Outlined.Folder, filter != NoteFilter.All && filter != NoteFilter.Pinned) { open(Sheet.BROWSE) }
                if (filter != NoteFilter.Trash) Place("Search", Icons.Outlined.Search, click = search)
            }
            if (filter != NoteFilter.Trash) Row(Modifier.height(64.dp).width(if (wide) 104.dp else 60.dp)
                .glass(Bar, layer, active = true, dock = true).press({ open(Sheet.NEW) }), Arrangement.Center, Alignment.CenterVertically) {
                Icon(Icons.Outlined.Add, if (wide) null else "New note", tint = LocalGlass.current.onInk)
                if (wide) Text("New", style = MaterialTheme.typography.titleMedium, color = LocalGlass.current.onInk)
            }
        }
    }
}

@Composable
private fun SearchPanel(query: String, scope: String, layer: LayerBackdrop, modifier: Modifier, change: (String) -> Unit, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(modifier.widthIn(max = 720.dp).padding(16.dp).glass(Bar, layer, frosted = true).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, "Close search", onClick = close)
        TextField(query, change, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search notes" },
            singleLine = true, colors = plainField(), placeholder = { Text("Search notes") },
            label = { Text(scope, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        if (query.isNotEmpty()) RoundButton(Icons.Outlined.Close, "Clear search") { change("") }
        else Icon(Icons.Outlined.Search, null, Modifier.padding(12.dp))
    }
}

@Composable
private fun NewTiles(pick: (NoteType) -> Unit) {
    BoxWithConstraints {
        val columns = if (maxWidth >= 322.dp && LocalDensity.current.fontScale <= 1.3f) 2 else 1
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NoteType.entries.chunked(columns).forEach { types ->
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    types.forEach { type ->
                        Column(Modifier.weight(1f).fillMaxHeight().glass(Tile, frosted = true).press({ pick(type) }).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            BadgeIcon(type)
                            Text(type.label, style = MaterialTheme.typography.titleMedium)
                            Text(type.blurb, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(filter: NoteFilter, query: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(if (query.isBlank()) Icons.AutoMirrored.Outlined.StickyNote2 else Icons.Outlined.Search, null, Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text(when {
            query.isNotBlank() -> "No matches"
            filter == NoteFilter.Trash -> "The bin is empty"
            filter == NoteFilter.Pinned -> "No pinned notes"
            else -> "No notes yet"
        }, style = MaterialTheme.typography.headlineSmall)
        Text(when {
            query.isNotBlank() -> "Try a different word or tag."
            filter == NoteFilter.Trash -> "Deleted notes stay here for 30 days."
            filter == NoteFilter.Pinned -> "Hold a note and choose Pin to top."
            else -> "Tap New to start writing."
        }, color = LocalGlass.current.muted)
    }
}

@Composable
private fun NoteCard(
    note: Note, folders: List<Folder>, inTrash: Boolean,
    onOpen: () -> Unit, onPin: () -> Unit, onMove: () -> Unit, onTrash: () -> Unit,
    onRestore: () -> Unit, onDeleteForever: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val glass = LocalGlass.current
    val large = LocalDensity.current.fontScale > 1.3f
    val time = remember(note.updatedAt) {
        val date = Instant.ofEpochMilli(note.updatedAt).atZone(ZoneId.systemDefault())
        date.format(if (date.toLocalDate() == LocalDate.now()) SHORT_TIME_FMT else DAY_MONTH_FMT)
    }
    Box {
        Row(Modifier.fillMaxWidth().glass()
            .press({ if (inTrash) menu = true else onOpen() }, { menu = true })
            .padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BadgeIcon(note.type)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(note.title.ifBlank { note.type.label }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (note.pinned) Icon(Icons.Outlined.PushPin, "Pinned", Modifier.size(17.dp))
                    if (!large) Text(time, style = MaterialTheme.typography.labelMedium, color = LocalGlass.current.muted)
                }
                Preview(note)
                val folder = folders.firstOrNull { it.id == note.folderId }
                val info = listOfNotNull(folder?.name) + note.tags.map { "#$it" }
                if (info.isNotEmpty()) Text(info.joinToString("   ·   "), style = MaterialTheme.typography.labelMedium,
                    color = LocalGlass.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (large) Text(time, style = MaterialTheme.typography.labelMedium, color = LocalGlass.current.muted)
            }
        }
        DropdownMenu(menu, { menu = false }, shape = Tile) {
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
    @Composable
    fun Line(text: String) {
        if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    when (note.type) {
        NoteType.CHECKLIST, NoteType.TODO -> {
            val tasks = remember(note.body) { Checklist.parse(note.body) }
            val (done, total) = Checklist.progress(tasks)
            note.dueAt?.let { Line(dueLabel(it)) }
            if (total > 0) {
                Line(listOfNotNull("$done of $total done", tasks.firstOrNull { !it.done }?.text).joinToString("   ·   "))
                LinearProgressIndicator({ done.toFloat() / total }, Modifier.fillMaxWidth().height(8.dp),
                    trackColor = LocalGlass.current.low)
            }
        }
        NoteType.BUDGET -> {
            val b = remember(note.data) { Budget.fromJson(note.data) }
            Text("${b.currency} ${b.balance.toPlainString()} left",
                color = if (b.balance.signum() < 0) LocalGlass.current.danger else LocalGlass.current.ink)
            Line("In ${b.income.toPlainString()}   ·   Out ${b.expenses.toPlainString()}")
        }
        NoteType.ITINERARY -> {
            val stops = remember(note.data) { Itinerary.fromJson(note.data).sorted() }
            val now = LocalDateTime.now()
            val today = now.toLocalDate().toString()
            val time = now.format(DateTimeFormatter.ofPattern("HH:mm"))
            val next = stops.firstOrNull { it.date.isBlank() || it.date > today ||
                (it.date == today && (it.time.isBlank() || it.time >= time)) }
            next?.let {
                Line("Next  ·  ${it.place}")
                val day = runCatching { LocalDate.parse(it.date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
                    .getOrDefault(it.date)
                Line("$day   ${it.time}".trim())
            } ?: Line(if (stops.isEmpty()) "Add your first stop" else "Last stop  ·  ${stops.last().place}")
        }
        NoteType.DIARY -> {
            Diary.mood(note.data)?.let { Line("Mood  ·  ${it.label}") }
            Line(note.body)
        }
        NoteType.MARKDOWN -> Line(remember(note.body) { Markdown.plain(note.body) })
        NoteType.VOICE -> Line(note.body.ifBlank { if (note.audioFile != null) "Voice recording" else "" })
        NoteType.TEXT -> Line(note.body)
    }
}

@Composable
private fun Browse(
    filter: NoteFilter, folders: List<Folder>, tags: List<String>,
    onPick: (NoteFilter) -> Unit, onDocs: () -> Unit, onNewFolder: () -> Unit,
    onFolderMenu: (Folder) -> Unit, onFolderAskAi: (Folder) -> Unit,
) {
    @Composable
    fun Destination(f: NoteFilter, image: ImageVector, level: Int = 0, extra: @Composable () -> Unit = {}) {
        val chosen = f == filter
        Row(Modifier.padding(start = (level * 12).dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 56.dp).glass(Tile, active = chosen, frosted = !chosen)
                .semantics { selected = chosen }.press({ onPick(f) }).padding(12.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                CompositionLocalProvider(LocalContentColor provides if (chosen) LocalGlass.current.onInk else LocalGlass.current.ink) {
                    Icon(image, null)
                    Text(filterTitle(f, folders))
                }
            }
            extra()
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).glass(Tile, frosted = true).press(onDocs).padding(12.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Description, null)
                Text("Documents")
            }
        }
        item { Destination(NoteFilter.Trash, Icons.Outlined.Delete) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Folders", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                RoundButton(Icons.Outlined.CreateNewFolder, "New folder", onClick = onNewFolder)
            }
        }
        items(folderTree(folders), key = { it.first.id }) { (folder, depth) ->
            var menu by remember { mutableStateOf(false) }
            Destination(NoteFilter.InFolder(folder.id), Icons.Outlined.Folder, depth) {
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More for ${folder.name}") }
                    DropdownMenu(menu, { menu = false }, shape = Tile) {
                        DropdownMenuItem(
                            { Text("Ask AI") },
                            { menu = false; onFolderAskAi(folder) },
                            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null) },
                        )
                        DropdownMenuItem(
                            { Text("Edit folder") },
                            { menu = false; onFolderMenu(folder) },
                            leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                        )
                    }
                }
            }
        }
        if (tags.isNotEmpty()) {
            item { Text("Tags", style = MaterialTheme.typography.titleMedium) }
            items(tags) { Destination(NoteFilter.WithTag(it), Icons.AutoMirrored.Outlined.Label) }
        }
        item { Text("Note types", style = MaterialTheme.typography.titleMedium) }
        items(NoteType.entries) { Destination(NoteFilter.OfType(it), it.icon) }
    }
}

private fun filterTitle(f: NoteFilter, folders: List<Folder>) = when (f) {
    NoteFilter.All -> "All notes"
    NoteFilter.Pinned -> "Pinned"
    NoteFilter.Trash -> "Bin"
    is NoteFilter.OfType -> f.type.label
    is NoteFilter.InFolder -> folders.firstOrNull { it.id == f.folderId }?.name ?: "Folder"
    is NoteFilter.WithTag -> "#${f.tag}"
}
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
    GlassDialog(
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
    GlassDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            Column {
                Choice("No folder", current == null) { onPick(null) }
                folderTree(folders).forEach { (f, depth) ->
                    Box(Modifier.padding(start = (depth * 12).dp, top = 6.dp)) {
                        Choice(f.name, current == f.id) { onPick(f.id) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}
