package com.scribegoblin.settings

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

enum class Mode { LOCAL, CLOUD }

/**
 * Encrypted storage for mode selection and cloud credentials. The API key is never logged.
 */
class SettingsStore(context: Context) {

    private enum class Keys {
        TRANSCRIPTION_MODE, NOTES_MODE, CLOUD_BASE_URL, CLOUD_API_KEY,
        CLOUD_TRANSCRIBE_MODEL, CLOUD_CHAT_MODEL,
    }

    // No plaintext fallback: API keys must only ever be stored Keystore-encrypted.
    private val prefs: SharedPreferences = run {
        val app = context.applicationContext
        fun open(): SharedPreferences = EncryptedSharedPreferences.create(
            app,
            FILE,
            MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        try {
            open()
        } catch (e: Exception) {
            // Usually a keyset that can no longer be decrypted (e.g. key invalidated): reset settings once.
            Log.w(TAG, "Encrypted settings unreadable, resetting them")
            app.deleteSharedPreferences(FILE)
            open()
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
        private const val FILE = "scribe-goblin-settings"
        const val DEFAULT_TRANSCRIBE_MODEL = "whisper-1"
        const val DEFAULT_CHAT_MODEL = "gpt-4o-mini"
    }
}