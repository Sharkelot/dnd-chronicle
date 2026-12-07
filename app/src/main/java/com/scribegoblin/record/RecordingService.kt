package com.scribegoblin.record

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.scribegoblin.ScribeGoblinApp
import com.scribegoblin.MainActivity
import com.scribegoblin.R
import com.scribegoblin.data.STATUS_PAUSED
import com.scribegoblin.data.STATUS_RECORDING
import com.scribegoblin.data.STATUS_RECORDED
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import java.io.File
import kotlin.math.max

/**
 * Foreground service that records a session as a sequence of 10-minute m4a segments
 * (filesDir/sessions/<id>/seg_NNN.m4a). A crash loses at most the segment in progress;
 * finalized segments are inserted into the DB and double as transcription chunks.
 */
class RecordingService : Service() {

    companion object {
        private const val TAG = "RecordingService"
        const val ACTION_START = "com.scribegoblin.record.START"
        const val ACTION_PAUSE = "com.scribegoblin.record.PAUSE"
        const val ACTION_RESUME = "com.scribegoblin.record.RESUME"
        const val ACTION_STOP = "com.scribegoblin.record.STOP"
        const val EXTRA_SESSION_ID = "session_id"

        private const val NOTIFICATION_ID = 101
        private const val CHANNEL_ID = "recording"
        private const val SEGMENT_MAX_MS = 10 * 60 * 1000L

        data class RecordingUiState(
            val active: Boolean = false,
            val sessionId: Long = 0,
            val paused: Boolean = false,
            val elapsedMs: Long = 0,
        )

        private val _state = MutableStateFlow(RecordingUiState())
        val state: StateFlow<RecordingUiState> = _state.asStateFlow()

        fun start(context: Context, sessionId: Long) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_SESSION_ID, sessionId),
            )
        }

        fun sendAction(context: Context, action: String) {
            context.startService(
                Intent(context, RecordingService::class.java).setAction(action),
            )
        }
    }

    private val app by lazy { application as ScribeGoblinApp }

    /** DB writes go on the application scope so they survive stopSelf()/onDestroy. */
    private val dbScope
        get() = app.container.appScope

    private val handler = Handler(Looper.getMainLooper())

    private var sessionId = 0L
    private var segmentIndex = 0
    private var segmentFile: File? = null
    private var segmentStartMs = 0L
    private var segmentStartedAt = 0L
    private var recorder: MediaRecorder? = null
    private var accumulatedMs = 0L
    private var startedAt = 0L
    private var paused = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioManager: android.media.AudioManager? = null
    private var focusRequest: android.media.AudioFocusRequest? = null
    private var startJob: Job? = null

    private val ticker = object : Runnable {
        override fun run() {
            _state.value = _state.value.copy(elapsedMs = currentElapsedMs())
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_START -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    // Can't run a microphone foreground service without the permission.
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification())
                handleStart(intent.getLongExtra(EXTRA_SESSION_ID, 0))
                START_NOT_STICKY
            }
            ACTION_PAUSE -> { pause(); START_NOT_STICKY }
            ACTION_RESUME -> { resume(); START_NOT_STICKY }
            ACTION_STOP -> { stopRecording(); stopSelf(); START_NOT_STICKY }
            else -> {
                // System restart with no state: any session stuck in RECORDING becomes PAUSED.
                dbScope.launch {
                    app.container.db.sessionDao().getByStatus(STATUS_RECORDING)
                        .forEach { app.container.db.sessionDao().setStatus(it.id, STATUS_PAUSED) }
                }
                _state.value = RecordingUiState()
                stopSelf()
                START_NOT_STICKY
            }
        }
    }

    private fun handleStart(id: Long) {
        if (id <= 0) { stopSelf(); return }
        if (_state.value.active || startJob?.isActive == true) {
            if (sessionId != id) dbScope.launch {
                app.container.db.sessionDao().setStatus(id, STATUS_PAUSED)
            }
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "RECORD_AUDIO not granted; not starting")
            stopSelf()
            return
        }
        sessionId = id
        paused = false
        startJob = dbScope.launch {
            val session = app.container.db.sessionDao().getById(id)
            if (session == null) {
                Log.w(TAG, "session $id missing")
                stopSelf()
                return@launch
            }
            // A previous process may have died between rec.stop() and the DB insert; make
            // those files transcribable before continuing (F-05).
            reconcileOrphanSegments(app.container, id)
            // Resume-friendly: continue numbering after existing segments and keep elapsed time.
            val usedIndices = app.container.db.segmentDao().getBySession(id).map { it.index } +
                (File(filesDir, "sessions/$id").listFiles().orEmpty().mapNotNull {
                    Regex("seg_(\\d+)\\.m4a").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull()
                })
            segmentIndex = (usedIndices.maxOrNull() ?: -1) + 1
            accumulatedMs = session.durationMs
            acquireWakeLock()
            requestAudioFocus()
            startedAt = SystemClock.elapsedRealtime()
            try {
                startSegment()
            } catch (e: Exception) {
                Log.e(TAG, "could not start recording", e)
                releaseWakeLock()
                abandonAudioFocus()
                app.container.db.sessionDao().setStatus(id, STATUS_PAUSED)
                stopSelf()
                return@launch
            }
            app.container.db.sessionDao().setStatus(id, STATUS_RECORDING)
            _state.value = RecordingUiState(
                active = true,
                sessionId = id,
                paused = false,
                elapsedMs = accumulatedMs,
            )
            updateNotification()
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
    }

    private fun startSegment() {
        val dir = File(filesDir, "sessions/$sessionId")
        dir.mkdirs()
        val file = File(dir, "seg_%03d.m4a".format(segmentIndex))
        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        rec.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
        rec.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
        rec.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
        rec.setAudioChannels(1)
        rec.setAudioSamplingRate(16000)
        rec.setAudioEncodingBitRate(32000)
        rec.setMaxDuration(SEGMENT_MAX_MS.toInt())
        rec.setOnInfoListener { source, what, _ ->
            if (source === recorder && what == android.media.MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                handler.post { if (source === recorder) rollSegment() }
            }
        }
        rec.setOutputFile(file.absolutePath)
        try {
            rec.prepare()
            rec.start()
        } catch (e: Exception) {
            rec.release()
            file.delete()
            throw e
        }
        recorder = rec
        segmentFile = file
        segmentStartMs = currentElapsedMs()
        segmentStartedAt = SystemClock.elapsedRealtime()
    }

    private fun rollSegment() {
        if (recorder == null) return
        finalizeCurrentSegment()
        segmentIndex++
        try {
            startSegment()
            updateNotification()
        } catch (e: Exception) {
            Log.e(TAG, "segment roll failed", e)
            accumulatedMs += SystemClock.elapsedRealtime() - startedAt
            stopRecording()
            stopSelf()
        }
    }

    private fun finalizeCurrentSegment() {
        val rec = recorder ?: return
        recorder = null
        val valid = try { rec.stop(); true } catch (_: Exception) { false }
        try { rec.release() } catch (_: Exception) { }
        // Capture values now: the DB write below runs later on another dispatch.
        val durationMs = max(0, SystemClock.elapsedRealtime() - segmentStartedAt)
        val index = segmentIndex
        val startOffset = segmentStartMs
        val file = segmentFile ?: return
        segmentFile = null
        if (!valid) { file.delete(); return }
        val id = sessionId
        dbScope.launch {
            app.container.db.segmentDao().insert(
                com.scribegoblin.data.SegmentEntity(
                    sessionId = id,
                    index = index,
                    filePath = file.absolutePath,
                    startOffsetMs = startOffset,
                    durationMs = durationMs,
                ),
            )
        }
    }

    private fun pause() {
        if (paused || recorder == null) return
        accumulatedMs += SystemClock.elapsedRealtime() - startedAt
        handler.removeCallbacks(ticker)
        finalizeCurrentSegment()
        paused = true
        releaseWakeLock()
        abandonAudioFocus()
        _state.value = _state.value.copy(paused = true, elapsedMs = accumulatedMs)
        val id = sessionId
        val total = accumulatedMs
        dbScope.launch {
            app.container.db.sessionDao().setDuration(id, total)
            app.container.db.sessionDao().setStatus(id, STATUS_PAUSED)
        }
        updateNotification()
    }

    private fun resume() {
        if (!paused) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        paused = false
        try {
            startedAt = SystemClock.elapsedRealtime()
            segmentIndex++
            startSegment()
        } catch (e: Exception) {
            Log.e(TAG, "resume failed", e)
            paused = true
            return
        }
        acquireWakeLock()
        requestAudioFocus()
        _state.value = _state.value.copy(paused = false)
        val id = sessionId
        dbScope.launch { app.container.db.sessionDao().setStatus(id, STATUS_RECORDING) }
        updateNotification()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun stopRecording() {
        startJob?.cancel()
        startJob = null
        if (recorder != null) {
            if (!paused) accumulatedMs += SystemClock.elapsedRealtime() - startedAt
            finalizeCurrentSegment()
        }
        handler.removeCallbacks(ticker)
        releaseWakeLock()
        abandonAudioFocus()
        val total = accumulatedMs
        val id = sessionId
        dbScope.launch {
            app.container.db.sessionDao().setDuration(id, total)
            app.container.db.sessionDao().setStatus(id, STATUS_RECORDED)
        }
        _state.value = RecordingUiState()
        stopForegroundCompat()
    }

    private fun currentElapsedMs(): Long =
        accumulatedMs + if (recorder != null && !paused) SystemClock.elapsedRealtime() - startedAt else 0L

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scribe-goblin:recording")
            .apply { acquire() }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private val focusListener =
        android.media.AudioManager.OnAudioFocusChangeListener { change ->
            if (change == android.media.AudioManager.AUDIOFOCUS_LOSS ||
                change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            ) {
                if (recorder != null && !paused) {
                    pause()
                    notificationMessage = "Paused — audio was interrupted. Tap resume to continue."
                    updateNotification()
                }
            }
        }

    private fun requestAudioFocus() {
        if (focusRequest != null) return
        val am = getSystemService(android.media.AudioManager::class.java) ?: return
        audioManager = am
        val req = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = req
        val result = am.requestAudioFocus(req)
        if (result != android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            Log.w(TAG, "audio focus not granted ($result); recording anyway")
        }
    }

    private fun abandonAudioFocus() {
        audioManager?.let { am -> focusRequest?.let { am.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    private var notificationMessage: String? = null

    private fun updateNotification() {
        notificationMessage = when {
            paused -> "Paused. Tap resume to continue."
            else -> "Recording session…"
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val toggleAction = if (paused) ACTION_RESUME else ACTION_PAUSE
        val toggleLabel = if (paused) "Resume" else "Pause"
        val toggleIcon = if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
        val togglePending = servicePendingIntent(toggleAction, 1)
        val stopPending = servicePendingIntent(ACTION_STOP, 2)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(notificationMessage ?: "Recording…")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(toggleIcon, toggleLabel, togglePending)
            .addAction(android.R.drawable.ic_delete, "Stop", stopPending)
            .build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this, requestCode,
            Intent(this, RecordingService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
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
        handler.removeCallbacks(ticker)
        startJob?.cancel()
        if (recorder != null) {
            accumulatedMs += SystemClock.elapsedRealtime() - startedAt
            finalizeCurrentSegment()
            val id = sessionId
            val total = accumulatedMs
            dbScope.launch {
                app.container.db.sessionDao().setDuration(id, total)
                app.container.db.sessionDao().setStatus(id, STATUS_PAUSED)
            }
        }
        releaseWakeLock()
        abandonAudioFocus()
        _state.value = RecordingUiState()
        super.onDestroy()
    }
}
