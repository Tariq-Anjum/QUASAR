package dev.localnotes

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.NoteFilter
import dev.localnotes.system.NoteReminders
import dev.localnotes.ui.editor.EditorScreen
import dev.localnotes.ui.home.HomeScreen
import dev.localnotes.ui.home.HomeViewModel
import dev.localnotes.ui.settings.SettingsScreen
import dev.localnotes.ui.theme.GlassTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Something to open once the screen is ready: a note id, or a filter. */
    private val pending = mutableStateOf<Pending?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent) // not again after the screen turns
        setContent {
            val settings by app.settings.state.collectAsState()
            GlassTheme(settings) {
                val nav = rememberNavController()
                AppNav(nav)
                val p = pending.value
                LaunchedEffect(p) {
                    when (p) {
                        is Pending.Open -> nav.navigate("note/${p.id}")
                        else -> Unit
                    }
                    if (p is Pending.Open) pending.value = null
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_NEW_VOICE -> newNote(NoteType.VOICE)
            ACTION_NEW_LIST -> newNote(NoteType.CHECKLIST)
            ACTION_SHOW_URGENT -> pending.value = Pending.Filter(NoteFilter.WithTag("urgent"))
            NoteReminders.ACTION_OPEN_NOTE -> intent.getStringExtra(NoteReminders.EXTRA_NOTE_ID)?.let { pending.value = Pending.Open(it) }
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
    private fun AppNav(nav: NavHostController) {
        val home: HomeViewModel = viewModel()
        NavHost(nav, startDestination = "home",
            enterTransition = { fadeIn(tween(180)) },
            exitTransition = { fadeOut(tween(120)) },
        ) {
            composable("home") {
                HomeScreen(
                    vm = home,
                    onOpen = { id -> nav.navigate("note/$id") },
                    onSettings = { nav.navigate("settings") },
                    startFilter = (pending.value as? Pending.Filter)?.filter,
                )
            }
            composable("note/{id}") {
                EditorScreen(onBack = { nav.popBackStack() }, onDeleted = { id ->
                    home.deleted.trySend(id)
                    nav.popBackStack()
                })
            }
            composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
        }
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
