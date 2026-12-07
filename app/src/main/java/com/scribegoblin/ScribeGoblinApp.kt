package com.scribegoblin

import android.app.Application
import android.content.Context
import com.scribegoblin.data.ScribeGoblinDatabase
import com.scribegoblin.data.STATUS_GENERATING
import com.scribegoblin.data.STATUS_PAUSED
import com.scribegoblin.data.STATUS_RECORDING
import com.scribegoblin.data.STATUS_RECORDED
import com.scribegoblin.data.STATUS_TRANSCRIBING
import com.scribegoblin.models.ModelManager
import com.scribegoblin.record.RecordingService
import com.scribegoblin.record.reconcileOrphanSegments
import com.scribegoblin.settings.SettingsStore
import com.scribegoblin.transcribe.TranscriptionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

class ScribeGoblinApp : Application() {
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Safety net: if the process was killed mid-recording, a session can be left
        // stuck in RECORDING. No recording service is active in a fresh process, so
        // mark such sessions PAUSED (their finalized segments remain usable).
        if (!RecordingService.state.value.active) {
            container.appScope.launch {
                container.db.sessionDao().getByStatus(STATUS_RECORDING)
                    .forEach {
                        // Fold any segment files orphaned by the crash into the DB (F-05).
                        reconcileOrphanSegments(container, it.id)
                        container.db.sessionDao().setStatus(it.id, STATUS_PAUSED)
                    }
            }
        }
        // Same for a killed transcription/notes run: make the session retryable again.
        if (!TranscriptionService.isRunning) {
            container.appScope.launch {
                val db = container.db.sessionDao()
                (db.getByStatus(STATUS_TRANSCRIBING) + db.getByStatus(STATUS_GENERATING))
                    .forEach { db.setStatus(it.id, STATUS_RECORDED) }
            }
        }
    }
}

/** Hand-rolled service locator: no DI framework, just one object graph on the Application. */
class AppContainer(private val context: Context) {
    @androidx.annotation.VisibleForTesting
    var transcriberFactory: (() -> com.scribegoblin.transcribe.Transcriber)? = null
    @androidx.annotation.VisibleForTesting
    var clearAppDataOverride: (() -> Boolean)? = null
    val db: ScribeGoblinDatabase = ScribeGoblinDatabase.get(context)
    val settings: SettingsStore = SettingsStore(context)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // long uploads/generations to local servers
        .writeTimeout(2, TimeUnit.MINUTES)
        .build()

    /** Application-scoped so model downloads survive screen rotation and activity changes. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val models: ModelManager = ModelManager(context, http, appScope)

    fun sessionsDir(sessionId: Long): File = File(context.filesDir, "sessions/$sessionId")

    fun deleteSessionFiles(sessionId: Long) {
        val dir = sessionsDir(sessionId)
        check(!dir.exists() || dir.deleteRecursively()) { "Could not delete session audio" }
    }
}
