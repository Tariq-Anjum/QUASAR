package dev.localnotes

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.core.net.toUri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.NoteFilter
import dev.localnotes.system.AppUpdate
import dev.localnotes.system.NoteReminders
import dev.localnotes.ui.ai.AiTaskScreen
import dev.localnotes.ui.components.GlassDialog
import dev.localnotes.ui.docs.DocsScreen
import dev.localnotes.ui.editor.EditorScreen
import dev.localnotes.ui.home.HomeScreen
import dev.localnotes.ui.home.HomeViewModel
import dev.localnotes.ui.settings.SettingsScreen
import dev.localnotes.ui.theme.GlassTheme
import dev.localnotes.ui.theme.GlassBackground
import dev.localnotes.ui.theme.LocalGlass
import dev.localnotes.widget.WidgetPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UpdateInstallUi {
    data object Idle : UpdateInstallUi
    data object Installing : UpdateInstallUi
    data class Failed(val message: String) : UpdateInstallUi
}

class UpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.app

    private val _installUi = MutableStateFlow<UpdateInstallUi>(UpdateInstallUi.Idle)
    val installUi: StateFlow<UpdateInstallUi> = _installUi

    private val _needsPermissionHint = MutableStateFlow(false)
    val needsPermissionHint: StateFlow<Boolean> = _needsPermissionHint

    internal fun startInstall(release: AppUpdate.Release) {
        if (_installUi.value == UpdateInstallUi.Installing) return
        _needsPermissionHint.value = false
        _installUi.value = UpdateInstallUi.Installing
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { AppUpdate.install(app, release) }
                _installUi.value = UpdateInstallUi.Idle
                app.update.compareAndSet(release, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _installUi.value = UpdateInstallUi.Failed(e.message ?: "Couldn't install the update.")
            }
        }
    }

    fun showPermissionHint() {
        _needsPermissionHint.value = true
    }

    fun refreshPermissionHint(canInstall: Boolean) {
        if (canInstall) _needsPermissionHint.value = false
    }

    fun dismiss() {
        if (_installUi.value == UpdateInstallUi.Installing) return
        _installUi.value = UpdateInstallUi.Idle
        _needsPermissionHint.value = false
        app.update.value = null
    }
}

class MainActivity : ComponentActivity() {
    /** Something to open once the screen is ready: a note id, or a filter. */
    private val pending = mutableStateOf<Pending?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Create an alpha-capable surface before the first frame, including on theme switches.
        window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        if (savedInstanceState == null) handle(intent) // not again after the screen turns
        setContent {
            val settings by app.settings.state.collectAsState()
            val updateRelease by app.update.collectAsState()
            GlassTheme(settings) {
                val nav = rememberNavController()
                val backEntry by nav.currentBackStackEntryAsState()
                var homeSheetOpen by remember { mutableStateOf(false) }
                val route = backEntry?.destination?.route
                val frosted = (route != null && route != "home") || homeSheetOpen
                GlassBackground(frosted = frosted) {
                    AppNav(nav, onHomeSheetOpenChange = { homeSheetOpen = it })
                }
                val p = pending.value
                LaunchedEffect(p) {
                    when (p) {
                        is Pending.Open -> nav.navigate("note/${Uri.encode(p.id)}")
                        is Pending.Filter -> {
                            // Keep the editor and its unfinished fields on the back stack.
                            if (nav.currentDestination?.route != "home") nav.navigate("home")
                        }
                        null -> Unit
                    }
                    if (p is Pending.Open) pending.value = null
                }
                updateRelease?.let { release ->
                    UpdateDialog(release)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        WidgetPrefs.recordBoundsFromIntent(this, intent)
        when (intent?.action) {
            ACTION_NEW_VOICE -> newNote(NoteType.VOICE)
            ACTION_NEW_LIST -> newNote(NoteType.CHECKLIST)
            ACTION_SHOW_URGENT -> pending.value = Pending.Filter(NoteFilter.WithTag("urgent"))
            NoteReminders.ACTION_OPEN_NOTE -> intent.getStringExtra(NoteReminders.EXTRA_NOTE_ID)?.takeIf { it.isNotBlank() }?.let { pending.value = Pending.Open(it) }
            Intent.ACTION_SEND -> {
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
                if (text.isNotBlank()) lifecycleScope.launch {
                    pending.value = Pending.Open(app.repo.create(NoteType.TEXT, title = subject, body = text).id)
                }
            }
        }
    }

    private fun newNote(type: NoteType) = lifecycleScope.launch {
        pending.value = Pending.Open(app.repo.create(type).id)
    }

    @Composable
    private fun AppNav(nav: NavHostController, onHomeSheetOpenChange: (Boolean) -> Unit) {
        val home: HomeViewModel = viewModel()
        val current by nav.currentBackStackEntryAsState()
        NavHost(
            nav,
            startDestination = "home",
            enterTransition = { fadeIn(tween(180)) },
            exitTransition = { fadeOut(tween(120)) },
        ) {
            composable("home") { entry ->
                HomeScreen(
                    vm = home,
                    onOpen = { id -> nav.navigate("note/$id") },
                    onSettings = { nav.navigate("settings") },
                    onDocs = { nav.navigate("docs") },
                    onAskAi = { folderId ->
                        nav.navigate(if (folderId != null) "ai?folder=${Uri.encode(folderId)}" else "ai")
                    },
                    onSheetOpenChange = onHomeSheetOpenChange,
                    startFilter = (pending.value as? Pending.Filter)?.filter.takeIf { current == entry },
                    onStartFilterApplied = { pending.value = null },
                )
            }
            composable("note/{id}") {
                EditorScreen(
                    onBack = { nav.popBackStack() },
                    onDeleted = { id ->
                        home.deleted.trySend(id)
                        nav.popBackStack()
                    },
                )
            }
            composable("docs") {
                DocsScreen(
                    onBack = { nav.popBackStack() },
                    onOpenNote = { id -> nav.navigate("note/$id") },
                    onOpenSettings = { nav.navigate("settings") },
                )
            }
            composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
            composable(
                route = "ai?folder={folder}",
                arguments = listOf(navArgument("folder") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                AiTaskScreen(
                    folderId = entry.arguments?.getString("folder"),
                    onBack = { nav.popBackStack() },
                )
            }
        }
    }

    @Composable
    private fun UpdateDialog(release: AppUpdate.Release, vm: UpdateViewModel = viewModel()) {
        val installUi by vm.installUi.collectAsState()
        val needsPermissionHint by vm.needsPermissionHint.collectAsState()
        val installing = installUi == UpdateInstallUi.Installing

        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            vm.refreshPermissionHint(packageManager.canRequestPackageInstalls())
        }

        GlassDialog(
            onDismissRequest = { if (!installing) vm.dismiss() },
            properties = DialogProperties(dismissOnBackPress = !installing, dismissOnClickOutside = !installing),
            title = { Text("Update available") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val sizeText = if (release.size >= 1024 * 1024) " · ${release.size / (1024 * 1024)} MB" else ""
                    Text("Version ${release.version}$sizeText", style = MaterialTheme.typography.titleMedium)
                    if (release.notes.isNotBlank()) {
                        Text(release.notes, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (needsPermissionHint) {
                        Text(
                            "Allow QUASAR to install apps on that screen, then come back and tap Install again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalGlass.current.muted,
                        )
                    }
                    when (val ui = installUi) {
                        UpdateInstallUi.Idle -> Unit
                        UpdateInstallUi.Installing -> Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Downloading update…", style = MaterialTheme.typography.bodySmall)
                        }
                        is UpdateInstallUi.Failed -> Text(
                            ui.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalGlass.current.danger,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !installing,
                    onClick = {
                        if (packageManager.canRequestPackageInstalls()) {
                            vm.startInstall(release)
                        } else {
                            vm.showPermissionHint()
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    "package:$packageName".toUri(),
                                ),
                            )
                        }
                    },
                ) { Text("Install") }
            },
            dismissButton = {
                TextButton(onClick = vm::dismiss, enabled = !installing) { Text("Later") }
            },
        )
    }

    sealed interface Pending {
        data class Open(val id: String) : Pending
        data class Filter(val filter: NoteFilter) : Pending
    }

    companion object {
        const val ACTION_NEW_VOICE = "dev.localnotes.NEW_VOICE"
        const val ACTION_NEW_LIST = "dev.localnotes.NEW_LIST"
        const val ACTION_SHOW_URGENT = "dev.localnotes.SHOW_URGENT"
    }
}
