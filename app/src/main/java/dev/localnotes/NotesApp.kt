package dev.localnotes

import android.app.Application
import android.content.Context
import dev.localnotes.core.ai.AiAction
import dev.localnotes.core.ai.AiPrompts
import dev.localnotes.core.ai.aiProvider
import dev.localnotes.data.NotesDatabase
import dev.localnotes.data.NotesRepository
import dev.localnotes.data.Secret
import dev.localnotes.data.SettingsStore
import dev.localnotes.data.SyncManager
import dev.localnotes.voice.Transcriber
import dev.localnotes.voice.audioDir
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Holds the app's long-lived parts. One copy for the whole app. */
class NotesApp : Application() {
    lateinit var db: NotesDatabase; private set
    lateinit var repo: NotesRepository; private set
    lateinit var settings: SettingsStore; private set
    lateinit var sync: SyncManager; private set
    lateinit var transcriber: Transcriber; private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        db = NotesDatabase.create(this)
        repo = NotesRepository(db)
        settings = SettingsStore(this)
        sync = SyncManager(this, repo, settings, db)
        transcriber = Transcriber(this)
        scope.launch {
            repo.emptyTrashOlderThan(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)
            val before = System.currentTimeMillis() - 60 * 60 * 1000 // leave a recording that is still being made alone
            val used = repo.audioFiles()
            audioDir(this@NotesApp).listFiles()?.filter { it.name !in used && it.lastModified() < before }?.forEach { it.delete() }
        }
    }

    /** Runs one AI action on a note with the provider chosen in settings. */
    suspend fun runAi(action: AiAction, title: String, text: String): String {
        val s = settings.state.value
        val key = settings.secrets.get(Secret.forVendor(s.aiVendor))
        if (key.isBlank()) error("Add your ${s.aiVendor.label} key in Settings first.")
        val provider = aiProvider(s.aiVendor, key, s.model(s.aiVendor))
        return provider.complete(AiPrompts.SYSTEM, AiPrompts.forAction(action, title, text)).trim()
    }
}

val Context.app: NotesApp get() = applicationContext as NotesApp
