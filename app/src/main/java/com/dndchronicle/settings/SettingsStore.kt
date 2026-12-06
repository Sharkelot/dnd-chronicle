package com.dndchronicle.settings

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

enum class Mode { LOCAL, CLOUD }

/**
 * Encrypted storage for mode selection and cloud credentials. The API key is never logged.
 * If the encrypted store cannot be created (keystore unavailable) we fall back to plain
 * prefs so the rest of the app still works; the key field simply stays empty until then.
 */
class SettingsStore(context: Context) {

    private enum class Keys {
        TRANSCRIPTION_MODE, NOTES_MODE, CLOUD_BASE_URL, CLOUD_API_KEY,
        CLOUD_TRANSCRIBE_MODEL, CLOUD_CHAT_MODEL,
    }

    private val prefs: SharedPreferences = run {
        val masterKey = runCatching {
            MasterKey.Builder(context.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
        }.getOrNull()
        if (masterKey != null) {
            runCatching {
                EncryptedSharedPreferences.create(
                    context.applicationContext,
                    "chronicle-settings",
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }.getOrElse {
                Log.w(TAG, "Encrypted prefs unavailable, falling back to plain prefs", it)
                context.applicationContext.getSharedPreferences("chronicle-settings", Context.MODE_PRIVATE)
            }
        } else {
            Log.w(TAG, "MasterKey unavailable, falling back to plain prefs")
            context.applicationContext.getSharedPreferences("chronicle-settings", Context.MODE_PRIVATE)
        }
    }

    var transcriptionMode: Mode
        get() = runCatching { Mode.valueOf(prefs.getString(Keys.TRANSCRIPTION_MODE.name, null) ?: "LOCAL") }
            .getOrDefault(Mode.LOCAL)
        set(value) { prefs.edit().putString(Keys.TRANSCRIPTION_MODE.name, value.name).apply() }

    var notesMode: Mode
        get() = runCatching { Mode.valueOf(prefs.getString(Keys.NOTES_MODE.name, null) ?: "LOCAL") }
            .getOrDefault(Mode.LOCAL)
        set(value) { prefs.edit().putString(Keys.NOTES_MODE.name, value.name).apply() }

    var cloudBaseUrl: String
        get() = prefs.getString(Keys.CLOUD_BASE_URL.name, "").orEmpty()
        set(value) { prefs.edit().putString(Keys.CLOUD_BASE_URL.name, value.trim()).apply() }

    var cloudApiKey: String
        get() = prefs.getString(Keys.CLOUD_API_KEY.name, "").orEmpty()
        set(value) { prefs.edit().putString(Keys.CLOUD_API_KEY.name, value).apply() }

    var cloudTranscribeModel: String
        get() = prefs.getString(Keys.CLOUD_TRANSCRIBE_MODEL.name, "").orEmpty().ifBlank { DEFAULT_TRANSCRIBE_MODEL }
        set(value) { prefs.edit().putString(Keys.CLOUD_TRANSCRIBE_MODEL.name, value).apply() }

    var cloudChatModel: String
        get() = prefs.getString(Keys.CLOUD_CHAT_MODEL.name, "").orEmpty().ifBlank { DEFAULT_CHAT_MODEL }
        set(value) { prefs.edit().putString(Keys.CLOUD_CHAT_MODEL.name, value).apply() }

    fun cloudConfigured(): Boolean =
        cloudBaseUrl.isNotBlank() && cloudApiKey.isNotBlank()

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val TAG = "SettingsStore"
        const val DEFAULT_TRANSCRIBE_MODEL = "whisper-1"
        const val DEFAULT_CHAT_MODEL = "gpt-4o-mini"
    }
}