package com.scribegoblin.recorder

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import org.json.JSONObject

class RecordingService : Service() {
    companion object {
        const val START = "start"
        const val PAUSE = "pause"
        const val RESUME = "resume"
        const val STOP = "stop"
        var sink: ((Map<String, Any>) -> Unit)? = null
        var actionResult: ((String, String?) -> Unit)? = null
    }
    private var sessionId = 0
    private var index = 0
    private var recorder: MediaRecorder? = null
    private var segment: File? = null
    private var accumulated = 0L
    private var activeSince = 0L
    private var segmentSince = 0L
    private var segmentOffset = 0L
    private var paused = false
    private var lock: PowerManager.WakeLock? = null
    private var focus: AudioFocusRequest? = null
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    private fun nextIndex(): Int = (File(filesDir, "sessions/$sessionId").listFiles().orEmpty()
        .mapNotNull { Regex("seg_(\\d+)\\.m4a").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }
        .maxOrNull() ?: -1) + 1

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("recording", "Recording", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    complete(intent, "Microphone permission is required")
                    stopSelf()
                    return START_NOT_STICKY
                }
                val requestedSessionId = intent.getIntExtra("session_id", 0)
                if (requestedSessionId <= 0) { complete(intent, "Invalid session id"); stopSelf(); return START_NOT_STICKY }
                if (sessionId > 0 && (recorder != null || paused)) {
                    if (sessionId == requestedSessionId) { complete(intent); return START_STICKY }
                    complete(intent, "Stop the active session before starting another")
                    return START_STICKY
                }
                sessionId = requestedSessionId
                getSharedPreferences("recording", MODE_PRIVATE).edit().putInt("sessionId", sessionId).putBoolean("paused", false).apply()
                index = nextIndex()
                if (Build.VERSION.SDK_INT >= 29) startForeground(101, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                else startForeground(101, notification())
                try { begin() } catch (error: Exception) {
                    complete(intent, error.message ?: "Could not start recording")
                    finish(false)
                    stopSelf()
                    return START_NOT_STICKY
                }
                sink?.invoke(mapOf("type" to "status", "sessionId" to sessionId, "status" to "RECORDING"))
            }
            PAUSE -> { pauseRecording(); sink?.invoke(mapOf("type" to "status", "sessionId" to sessionId, "status" to "PAUSED")) }
            RESUME -> if (paused) try {
                begin()
                sink?.invoke(mapOf("type" to "status", "sessionId" to sessionId, "status" to "RECORDING"))
            } catch (error: Exception) {
                complete(intent, error.message ?: "Could not resume recording")
                return START_STICKY
            }
            STOP -> { val id = sessionId; finish(true); sink?.invoke(mapOf("type" to "status", "sessionId" to id, "status" to "RECORDED")); stopSelf() }
            null -> {
                sessionId = getSharedPreferences("recording", MODE_PRIVATE).getInt("sessionId", 0)
                if (sessionId <= 0) { stopSelf(); return START_NOT_STICKY }
                index = nextIndex()
                paused = getSharedPreferences("recording", MODE_PRIVATE).getBoolean("paused", false)
                if (Build.VERSION.SDK_INT >= 29) startForeground(101, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                else startForeground(101, notification())
                if (!paused) {
                    begin()
                    sink?.invoke(mapOf("type" to "status", "sessionId" to sessionId, "status" to "RECORDING"))
                }
            }
        }
        if (intent != null) complete(intent)
        return START_STICKY
    }

    private fun complete(intent: Intent, error: String? = null) {
        intent.getStringExtra("request_id")?.let { actionResult?.invoke(it, error) }
    }

    @Synchronized private fun begin() {
        if (recorder != null) return
        val dir = File(filesDir, "sessions/$sessionId").apply { mkdirs() }
        val file = File(dir, "seg_%03d.m4a".format(index))
        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC); rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC); rec.setAudioChannels(1); rec.setAudioSamplingRate(16000)
            rec.setAudioEncodingBitRate(32000); rec.setMaxDuration(SegmentTiming.MAX_DURATION_MS); rec.setOutputFile(file.absolutePath)
            rec.setOnInfoListener { source, what, _ ->
                if (source === recorder && what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED &&
                    SegmentTiming.rotationDue(android.os.SystemClock.elapsedRealtime() - segmentSince)
                ) synchronized(this) { roll() }
            }
            rec.prepare(); rec.start()
        } catch (e: Exception) { rec.release(); file.delete(); throw e }
        recorder = rec; segment = file
        val now = android.os.SystemClock.elapsedRealtime()
        if (paused || activeSince == 0L) activeSince = now
        paused = false
        segmentSince = now
        segmentOffset = SegmentTiming.startOffsetMs(accumulated, now - activeSince)
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scribe-goblin:recording").also { it.acquire() }
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pauseRecording()
        }.build()
        focus = req; audio.requestAudioFocus(req)
        getSystemService(NotificationManager::class.java).notify(101, notification())
    }

    @Synchronized private fun roll() { if (recorder == null) return; finalizeSegment(); index++; begin() }
    @Synchronized private fun finalizeSegment() {
        val rec = recorder ?: return
        recorder = null
        val valid = try { rec.stop(); true } catch (_: Exception) { false }
        rec.release()
        val file = segment ?: return
        segment = null
        if (valid) {
            val event = mapOf("sessionId" to sessionId, "index" to index, "path" to file.absolutePath, "startOffsetMs" to segmentOffset, "durationMs" to (android.os.SystemClock.elapsedRealtime() - segmentSince).coerceAtLeast(0))
            FileOutputStream(File(file.path + ".json")).use { it.write(JSONObject(event).toString().toByteArray()); it.fd.sync() }
            sink?.invoke(event)
        } else file.delete()
    }
    @Synchronized private fun pauseRecording() {
        if (recorder == null) return
        accumulated += android.os.SystemClock.elapsedRealtime() - activeSince
        activeSince = 0L
        finalizeSegment(); paused = true; releaseResources(); index++
        getSharedPreferences("recording", MODE_PRIVATE).edit().putBoolean("paused", true).apply()
        getSystemService(NotificationManager::class.java).notify(101, notification())
    }
    @Synchronized private fun finish(stopped: Boolean) {
        if (!paused && activeSince != 0L) accumulated += android.os.SystemClock.elapsedRealtime() - activeSince
        activeSince = 0L
        finalizeSegment(); releaseResources(); stopForeground(STOP_FOREGROUND_REMOVE)
        if (stopped) {
            getSharedPreferences("recording", MODE_PRIVATE).edit().clear().apply()
            sessionId = 0; paused = false
        } else if (sessionId > 0) {
            getSharedPreferences("recording", MODE_PRIVATE).edit().putBoolean("paused", true).apply()
        }
    }
    private fun releaseResources() { lock?.let { if (it.isHeld) it.release() }; lock = null; focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null }
    private fun notification(): Notification {
        val toggle = if (paused) RESUME else PAUSE
        val toggleLabel = if (paused) "Resume" else "Pause"
        val open = packageManager.getLaunchIntentForPackage(packageName)
        val builder = NotificationCompat.Builder(this, "recording").setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Scribe Goblin").setContentText(if (paused) "Recording paused" else "Recording session…").setOngoing(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (open != null) builder.setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        builder.addAction(android.R.drawable.ic_media_pause, toggleLabel, actionIntent(toggle, 1)).addAction(android.R.drawable.ic_delete, "Stop", actionIntent(STOP, 2))
        return builder.build()
    }
    private fun actionIntent(action: String, code: Int) = PendingIntent.getService(this, code, Intent(this, RecordingService::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    override fun onTimeout(startId: Int, fgsType: Int) { finish(false); stopSelf(startId) }
    override fun onDestroy() { finish(false); super.onDestroy() }
}
