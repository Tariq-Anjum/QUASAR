package dev.localnotes.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.localnotes.core.ai.AiVendor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class GlassMood(val label: String) {
    AURORA("Aurora"), BLOOM("Bloom"), MIST("Mist"), MONO("Mono"), WALLPAPER("My wallpaper")
}

data class AppSettings(
    val mood: GlassMood = GlassMood.WALLPAPER,
    val solid: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val aiVendor: AiVendor = AiVendor.CLAUDE,
    val speechLanguage: String = "auto",
    val speechWords: String = "",
    val stopOnSilence: Boolean = false,
    val githubOwner: String = "",
    val githubRepo: String = "",
    val githubBranch: String = "main",
    val githubFolder: String = "notes",
    val supabaseUrl: String = "",
    val supabaseTable: String = "notes_sync",
    /** Where password-locked backups go: a folder in Google Drive or on the phone. */
    val backupUri: String = "",
    val backupLabel: String = "",
    val lastBackup: Long = 0,
    val backupProblem: String = "",
    /** A folder picked with Android's file picker. Notes are saved there as ordinary, readable files. */
    val folderUri: String = "",
    val folderLabel: String = "",
    val syncOnOpen: Boolean = true,
    val lastSync: Long = 0,
)

enum class Secret(val prefKey: String) {
    GITHUB_TOKEN("github_token"), SUPABASE_KEY("supabase_key"),
    /** Made from the backup password; the password itself is never kept. */
    BACKUP_KEY("backup_key"),
}

/** Plain settings in SharedPreferences, published as a StateFlow for the UI. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state

    val secrets = SecretStore(context)

    @Synchronized
    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(_state.value)
        prefs.edit().apply {
            putString("mood", next.mood.name)
            putBoolean("solid", next.solid)
            putString("theme", next.theme.name)
            putString("aiVendor", next.aiVendor.name)
            putString("speechLanguage", next.speechLanguage)
            putString("speechWords", next.speechWords)
            putBoolean("stopOnSilence", next.stopOnSilence)
            putString("backupUri", next.backupUri)
            putString("backupLabel", next.backupLabel)
            putLong("lastBackup", next.lastBackup)
            putString("backupProblem", next.backupProblem)
            putString("githubOwner", next.githubOwner)
            putString("githubRepo", next.githubRepo)
            putString("githubBranch", next.githubBranch)
            putString("githubFolder", next.githubFolder)
            putString("supabaseUrl", next.supabaseUrl)
            putString("supabaseTable", next.supabaseTable)
            putString("folderUri", next.folderUri)
            putString("folderLabel", next.folderLabel)
            putBoolean("syncOnOpen", next.syncOnOpen)
            putLong("lastSync", next.lastSync)
        }.apply()
        _state.value = next
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        fun s(k: String, def: String) = prefs.getString(k, def) ?: def
        return AppSettings(
            mood = GlassMood.entries.find { it.name == s("mood", d.mood.name) } ?: d.mood,
            solid = prefs.getBoolean("solid", false),
            theme = runCatching { ThemeMode.valueOf(s("theme", d.theme.name)) }.getOrDefault(d.theme),
            aiVendor = runCatching { AiVendor.valueOf(s("aiVendor", d.aiVendor.name)) }.getOrDefault(d.aiVendor),
            speechLanguage = s("speechLanguage", d.speechLanguage),
            speechWords = s("speechWords", ""),
            stopOnSilence = prefs.getBoolean("stopOnSilence", false),
            backupUri = s("backupUri", ""),
            backupLabel = s("backupLabel", ""),
            lastBackup = prefs.getLong("lastBackup", 0),
            backupProblem = s("backupProblem", ""),
            githubOwner = s("githubOwner", ""),
            githubRepo = s("githubRepo", ""),
            githubBranch = s("githubBranch", d.githubBranch),
            githubFolder = s("githubFolder", d.githubFolder),
            supabaseUrl = s("supabaseUrl", ""),
            supabaseTable = s("supabaseTable", d.supabaseTable),
            folderUri = s("folderUri", ""),
            folderLabel = s("folderLabel", ""),
            syncOnOpen = prefs.getBoolean("syncOnOpen", true),
            lastSync = prefs.getLong("lastSync", 0),
        )
    }
}

/**
 * Sync keys and the backup key, encrypted with a key that lives in Android's hardware-backed keystore
 * and never leaves the phone. Excluded from backups by the encryption key itself.
 */
class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val alias = "notes-secrets"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun get(secret: Secret): String {
        val stored = prefs.getString(secret.prefKey, null) ?: return ""
        return runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val iv = bytes.copyOfRange(0, 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun set(secret: Secret, value: String) {
        if (value.isBlank()) {
            prefs.edit().remove(secret.prefKey).apply(); return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(value.trim().toByteArray(Charsets.UTF_8))
        prefs.edit().putString(secret.prefKey, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    fun has(secret: Secret) = prefs.contains(secret.prefKey)
}
