package dev.localnotes

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.StrictMode
import dev.localnotes.core.ai.AiAction
import dev.localnotes.core.ai.AiPrompts
import dev.localnotes.data.Backups
import dev.localnotes.data.Documents
import dev.localnotes.data.NotesDatabase
import dev.localnotes.data.NotesRepository
import dev.localnotes.data.SettingsStore
import dev.localnotes.data.SyncManager
import dev.localnotes.system.AppUpdate
import dev.localnotes.system.NoteReminders
import dev.localnotes.system.Termux
import dev.localnotes.voice.Transcriber
import dev.localnotes.voice.audioDir
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/** Holds the app's long-lived parts. One copy for the whole app. */
class NotesApp : Application() {
    lateinit var db: NotesDatabase; private set
    lateinit var repo: NotesRepository; private set
    lateinit var settings: SettingsStore; private set
    lateinit var sync: SyncManager; private set
    lateinit var transcriber: Transcriber; private set
    lateinit var backups: Backups; private set
    val termux by lazy { Termux(this) }
    val documents by lazy { Documents(this, termux) }

    /** A newer version found on GitHub, waiting for the user to say yes. */
    internal val update = MutableStateFlow<AppUpdate.Release?>(null)
    private var updateChecked = false
    private var updateTried = 0L
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var resumedActivity: WeakReference<Activity>? = null

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectUnsafeIntentLaunch()
                    .penaltyLog()
                    .build()
            )
        }
        db = NotesDatabase.create(this)
        repo = NotesRepository(db)
        settings = SettingsStore(this)
        sync = SyncManager(this, repo, settings, db)
        transcriber = Transcriber(this)
        backups = Backups(this, repo, settings)
        NoteReminders.ensureChannel(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity is MainActivity) {
                    resumedActivity = WeakReference(activity)
                    scope.launch { lookForUpdate() }
                    scope.launch { backups.daily() }
                    scope.launch {
                        val notes = repo.notesWithDueDate()
                        if (notes.isNotEmpty()) {
                            resumedActivity?.get()?.let { a ->
                                a.runOnUiThread { NoteReminders.maybeRequestPermission(a) }
                            }
                        }
                        NoteReminders.syncAndSchedule(this@NotesApp, notes)
                    }
                }
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumedActivity?.get() === activity) resumedActivity = null
            }

            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        scope.launch {
            repo.emptyTrashOlderThan(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)
            val before = System.currentTimeMillis() - 60 * 60 * 1000 // leave a recording that is still being made alone
            val used = repo.audioFiles()
            audioDir(this@NotesApp).listFiles()?.filter { it.name !in used && it.lastModified() < before }?.forEach { it.delete() }
        }
        scope.launch {
            repo.observeNotesWithDueDate().collectLatest { dueNotes ->
                if (dueNotes.isNotEmpty()) {
                    resumedActivity?.get()?.let { activity ->
                        activity.runOnUiThread { NoteReminders.maybeRequestPermission(activity) }
                    }
                }
                NoteReminders.syncAndSchedule(this@NotesApp, dueNotes)
            }
        }
    }

    /** Once per start; when that fails (no network yet), again no sooner than two minutes later. */
    private suspend fun lookForUpdate() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (updateChecked || now - updateTried < 2 * 60_000) return@withContext
        updateTried = now
        runCatching { update.value = AppUpdate.check(this@NotesApp); updateChecked = true }
    }

    /** Sends [prompt] to the AI chosen in settings, through that company's own tool in Termux. */
    suspend fun askAi(prompt: String): String =
        termux.text("ask", settings.state.value.aiVendor.tool, prompt, seconds = 180).trim()

    suspend fun runAi(action: AiAction, title: String, text: String): String = askAi(AiPrompts.forAction(action, title, text))
}

val Context.app: NotesApp get() = applicationContext as NotesApp
