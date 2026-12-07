package com.dndchronicle

import android.app.Application
import android.content.Context
import com.dndchronicle.data.ChronicleDatabase
import com.dndchronicle.data.STATUS_GENERATING
import com.dndchronicle.data.STATUS_PAUSED
import com.dndchronicle.data.STATUS_RECORDING
import com.dndchronicle.data.STATUS_RECORDED
import com.dndchronicle.data.STATUS_TRANSCRIBING
import com.dndchronicle.models.ModelManager
import com.dndchronicle.record.RecordingService
import com.dndchronicle.record.reconcileOrphanSegments
import com.dndchronicle.settings.SettingsStore
import com.dndchronicle.transcribe.TranscriptionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

class ChronicleApp : Application() {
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
    var transcriberFactory: (() -> com.dndchronicle.transcribe.Transcriber)? = null
    @androidx.annotation.VisibleForTesting
    var clearAppDataOverride: (() -> Boolean)? = null
    val db: ChronicleDatabase = ChronicleDatabase.get(context)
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
