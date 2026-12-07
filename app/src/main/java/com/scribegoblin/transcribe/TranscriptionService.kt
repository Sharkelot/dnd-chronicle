package com.scribegoblin.transcribe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.scribegoblin.ScribeGoblinApp
import com.scribegoblin.MainActivity
import com.scribegoblin.R
import com.scribegoblin.data.STATUS_DONE
import com.scribegoblin.data.STATUS_ERROR
import com.scribegoblin.data.STATUS_GENERATING
import com.scribegoblin.data.STATUS_RECORDED
import com.scribegoblin.data.STATUS_TRANSCRIBED
import com.scribegoblin.data.STATUS_TRANSCRIBING
import com.scribegoblin.data.PlayerNoteEntity
import com.scribegoblin.notes.LocalLlmClient
import com.scribegoblin.notes.DndGlossary
import com.scribegoblin.notes.LlmClient
import com.scribegoblin.notes.NotesPipeline
import com.scribegoblin.notes.OpenAiChatClient
import com.scribegoblin.settings.Mode
import com.scribegoblin.util.formatHms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vosk.Model
import java.io.File

/**
 * Foreground service that transcribes a session's pending segments in order (saving each
 * result immediately so it resumes after interruption), then generates session + per-player
 * notes. Type: dataSync.
 */
class TranscriptionService : Service() {

    companion object {
        private const val TAG = "TranscriptionService"
        const val ACTION_RUN = "com.scribegoblin.transcribe.RUN"
        const val ACTION_CANCEL = "com.scribegoblin.transcribe.CANCEL"
        const val EXTRA_SESSION_ID = "session_id"
        private const val NOTIFICATION_ID = 102
        private const val TIMEOUT_NOTIFICATION_ID = 103
        private const val CHANNEL_ID = "pipeline"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, sessionId: Long) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TranscriptionService::class.java)
                    .setAction(ACTION_RUN)
                    .putExtra(EXTRA_SESSION_ID, sessionId),
            )
        }

        /** Stops an in-progress run cleanly; transcripts saved so far are kept. */
        fun cancel(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TranscriptionService::class.java).setAction(ACTION_CANCEL),
            )
        }
    }

    private val app by lazy { application as ScribeGoblinApp }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var activeSessionId = 0L
    @Volatile private var timeoutNoticePending = false

    @Volatile
    private var cancelRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Transcription & notes", NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            // Promote to foreground first: this intent may arrive via startForegroundService.
            startForegroundCompat(buildNotification("Cancelling…", 0, 0))
            if (!isRunning) {
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            cancelRequested = true
            job?.cancel()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_RUN) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat(buildNotification("Preparing…", 0, 0))
        if (isRunning) {
            Log.i(TAG, "already running; ignoring duplicate start")
            return START_NOT_STICKY
        }
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, 0)
        activeSessionId = sessionId
        cancelRequested = false
        isRunning = true
        job = scope.launch { run(sessionId) }.also { runningJob ->
            runningJob.invokeOnCompletion {
                isRunning = false
                stopForegroundCompat()
                if (timeoutNoticePending) {
                    timeoutNoticePending = false
                    getSystemService(NotificationManager::class.java).notify(TIMEOUT_NOTIFICATION_ID, buildTimeoutNotification())
                }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun run(sessionId: Long) {
        val db = app.container.db
        val settings = app.container.settings
        val transcriptionMode = settings.transcriptionMode
        val notesMode = settings.notesMode
        var transcriber: Transcriber? = null
        var llm: LlmClient? = null
        try {
            val session = db.sessionDao().getById(sessionId)
            if (session == null) return
            db.sessionDao().setStatus(sessionId, STATUS_TRANSCRIBING, null)

            val pending = db.segmentDao().pendingBySession(sessionId)
            val total = db.segmentDao().count(sessionId)
            check(total > 0) { "This session has no audio segments to transcribe" }
            val t = if (pending.isNotEmpty()) makeTranscriber(transcriptionMode) else null
            transcriber = t
            var done = total - pending.size
            for (segment in pending) {
                if (cancelRequested) break
                val file = File(segment.filePath)
                check(file.isFile) { "Audio segment ${segment.index} is missing" }
                val text = checkNotNull(t).transcribe(file)
                db.segmentDao().setTranscript(
                    segment.id,
                    if (text.isBlank()) "" else "[${formatHms(segment.startOffsetMs)}] $text",
                )
                done++
                updateNotification("Transcribing…", done, total)
            }
            if (cancelRequested) {
                // Clean cancel: transcripts saved so far stay; the session is ready to run again
                // (untranscribed segments keep transcript = NULL and are picked up next time).
                setRecordedIfProcessing(sessionId)
            } else {
                db.sessionDao().setStatus(sessionId, STATUS_TRANSCRIBED)

                val segments = db.segmentDao().getBySession(sessionId)
                val transcript = segments.map { it.transcript.orEmpty() }
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
                val participants = session.participants.lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                if (transcript.isNotBlank()) {
                    db.sessionDao().setStatus(sessionId, STATUS_GENERATING)
                    updateNotification("Generating notes…", 0, 0)
                    val l = makeLlmClient(notesMode)
                    llm = l
                    val pipeline = when (notesMode) {
                        // Local model window ~4K tokens: reduce input stays at chunk size.
                        Mode.LOCAL -> NotesPipeline(l, 7000, NotesPipeline.CHUNK_BYTES_LOCAL, DndGlossary.load(assets))
                        Mode.CLOUD -> NotesPipeline(l, 120_000, NotesPipeline.CHUNK_BYTES_CLOUD, DndGlossary.load(assets))
                    }
                    val result = pipeline.generate(transcript, participants)
                    db.sessionDao().setNotes(sessionId, result.sessionNotes)
                    db.playerNoteDao().deleteBySession(sessionId)
                    for ((name, markdown) in result.playerNotes) {
                        db.playerNoteDao().insert(
                            PlayerNoteEntity(sessionId = sessionId, playerName = name, markdown = markdown),
                        )
                    }
                } else {
                    db.sessionDao().setNotes(sessionId, "_No speech was detected in this recording._")
                }
                db.sessionDao().setStatus(sessionId, STATUS_DONE)
            }
        } catch (e: CancellationException) {
            // Cancelled mid-run (user cancel or destroy): keep saved transcripts, make it retryable.
            withContext(NonCancellable) {
                runCatching { setRecordedIfProcessing(sessionId) }
            }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "pipeline failed", e)
            runCatching { db.sessionDao().setStatus(sessionId, STATUS_ERROR, e.message?.take(500)) }
        } finally {
            (transcriber as? VoskTranscriber)?.close()
            (llm as? LocalLlmClient)?.close()
        }
    }

    private suspend fun setRecordedIfProcessing(sessionId: Long) {
        val dao = app.container.db.sessionDao()
        if (dao.getById(sessionId)?.status in setOf(STATUS_TRANSCRIBING, STATUS_GENERATING)) {
            dao.setStatus(sessionId, STATUS_RECORDED)
        }
    }

    private fun makeTranscriber(mode: Mode): Transcriber {
        app.container.transcriberFactory?.let { return it() }
        val settings = app.container.settings
        return when (mode) {
            Mode.LOCAL -> {
                check(app.container.models.voskReady) { "Speech model is not downloaded yet (open Models)." }
                VoskTranscriber(Model(app.container.models.voskDir.absolutePath))
            }
            Mode.CLOUD -> {
                check(settings.cloudConfigured()) { "Cloud transcription needs a base URL and API key (open Settings)." }
                OpenAiTranscriber(
                    app.container.http,
                    settings.cloudBaseUrl,
                    settings.cloudApiKey,
                    settings.cloudTranscribeModel,
                )
            }
        }
    }

    private fun makeLlmClient(mode: Mode): LlmClient {
        val settings = app.container.settings
        return when (mode) {
            Mode.LOCAL -> {
                check(app.container.models.llmReady) { "Notes model is not downloaded yet (open Models)." }
                LocalLlmClient(this, app.container.models.llmFile.absolutePath)
            }
            Mode.CLOUD -> {
                check(settings.cloudConfigured()) { "Cloud notes need a base URL and API key (open Settings)." }
                OpenAiChatClient(
                    app.container.http,
                    settings.cloudBaseUrl,
                    settings.cloudApiKey,
                    settings.cloudChatModel,
                )
            }
        }
    }

    private fun updateNotification(text: String, done: Int, total: Int) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text, done, total))
    }

    private fun buildNotification(text: String, done: Int, total: Int): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        if (total > 0) {
            builder.setProgress(total, done, false)
        }
        builder.addAction(
            0,
            "Cancel",
            PendingIntent.getService(
                this, 3,
                Intent(this, TranscriptionService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        return builder.build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION") stopForeground(true)
        }
    }

    override fun onDestroy() {
        if (isRunning && activeSessionId > 0) {
            val id = activeSessionId
            app.container.appScope.launch {
                runCatching { setRecordedIfProcessing(id) }
            }
        }
        job?.cancel()
        scope.cancel()
        isRunning = false
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android's dataSync cap (6h/24h) hit: stop cleanly, keep saved transcripts, tell the user.
        Log.w(TAG, "dataSync time limit reached; stopping the run")
        cancelRequested = true
        timeoutNoticePending = true
        job?.cancel()
        val id = activeSessionId
        if (id > 0) app.container.appScope.launch { runCatching { setRecordedIfProcessing(id) } }
        stopForegroundCompat()
        if (job == null) {
            timeoutNoticePending = false
            getSystemService(NotificationManager::class.java).notify(TIMEOUT_NOTIFICATION_ID, buildTimeoutNotification())
        }
        stopSelf()
    }

    private fun buildTimeoutNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Stopped: Android time limit reached — tap Transcribe to continue")
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
}
