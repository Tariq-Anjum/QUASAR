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
    val mood: GlassMood = GlassMood.AURORA,
    val solid: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val aiVendor: AiVendor = AiVendor.CLAUDE,
    val openAiModel: String = AiVendor.OPENAI.defaultModel,
    val geminiModel: String = AiVendor.GEMINI.defaultModel,
    val claudeModel: String = AiVendor.CLAUDE.defaultModel,
    val githubOwner: String = "",
    val githubRepo: String = "",
    val githubBranch: String = "main",
    val githubFolder: String = "notes",
    val supabaseUrl: String = "",
    val supabaseTable: String = "notes_sync",
    /** A folder picked with Android's file picker: Google Drive, Dropbox, OneDrive or a local folder. */
    val folderUri: String = "",
    val folderLabel: String = "",
    val syncOnOpen: Boolean = true,
    val lastSync: Long = 0,
) {
    fun model(vendor: AiVendor) = when (vendor) {
        AiVendor.OPENAI -> openAiModel
        AiVendor.GEMINI -> geminiModel
        AiVendor.CLAUDE -> claudeModel
    }
}

enum class Secret(val prefKey: String) {
    OPENAI_KEY("openai_key"), GEMINI_KEY("gemini_key"), CLAUDE_KEY("claude_key"),
    GITHUB_TOKEN("github_token"), SUPABASE_KEY("supabase_key");

    companion object {
        fun forVendor(v: AiVendor) = when (v) {
            AiVendor.OPENAI -> OPENAI_KEY
            AiVendor.GEMINI -> GEMINI_KEY
            AiVendor.CLAUDE -> CLAUDE_KEY
        }
    }
}

/** Plain settings in SharedPreferences, published as a StateFlow for the UI. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state

    val secrets = SecretStore(context)

    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(_state.value)
        prefs.edit().apply {
            putString("mood", next.mood.name)
            putBoolean("solid", next.solid)
            putString("theme", next.theme.name)
            putString("aiVendor", next.aiVendor.name)
            putString("openAiModel", next.openAiModel)
            putString("geminiModel", next.geminiModel)
            putString("claudeModel", next.claudeModel)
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
            openAiModel = s("openAiModel", d.openAiModel),
            geminiModel = s("geminiModel", d.geminiModel),
            claudeModel = s("claudeModel", d.claudeModel),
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
 * API keys and tokens, encrypted with a key that lives in Android's hardware-backed keystore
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
