package com.scribegoblin.recorder

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.UUID

class SgRecorderPlugin : FlutterPlugin, MethodChannel.MethodCallHandler, EventChannel.StreamHandler {
    private lateinit var context: Context
    private var events: EventChannel.EventSink? = null
    private val pending = mutableMapOf<String, MethodChannel.Result>()

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        context = binding.applicationContext
        MethodChannel(binding.binaryMessenger, "sg_recorder/methods").setMethodCallHandler(this)
        EventChannel(binding.binaryMessenger, "sg_recorder/segments").setStreamHandler(this)
        RecordingService.sink = { event ->
            if (Looper.myLooper() == Looper.getMainLooper()) events?.success(event)
            else Handler(Looper.getMainLooper()).post { events?.success(event) }
        }
        RecordingService.actionResult = { id, error ->
            pending.remove(id)?.let { result ->
                if (error == null) result.success(null) else result.error("recorder", error, null)
            }
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        events = null
        RecordingService.sink = null
        RecordingService.actionResult = null
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        if (call.method == "recover") {
            val id = call.argument<Int>("sessionId") ?: 0
            val dir = java.io.File(context.filesDir, "sessions/$id")
            result.success(dir.listFiles().orEmpty().filter { it.name.endsWith(".m4a.json") }.mapNotNull {
                runCatching {
                    val row = org.json.JSONObject(it.readText())
                    mapOf("sessionId" to row.getInt("sessionId"), "index" to row.getInt("index"), "path" to row.getString("path"), "startOffsetMs" to row.getLong("startOffsetMs"), "durationMs" to row.getLong("durationMs"))
                }.getOrNull()
            })
            return
        }
        val action = when (call.method) {
            "start" -> RecordingService.START
            "pause" -> RecordingService.PAUSE
            "resume" -> RecordingService.RESUME
            "stop" -> RecordingService.STOP
            else -> { result.notImplemented(); return }
        }
        val intent = Intent(context, RecordingService::class.java).setAction(action)
        if (call.method == "start") intent.putExtra("session_id", call.argument<Int>("sessionId") ?: 0)
        val requestId = UUID.randomUUID().toString()
        intent.putExtra("request_id", requestId)
        pending[requestId] = result
        try {
            if (call.method == "start") ContextCompat.startForegroundService(context, intent)
            else context.startService(intent)
        } catch (error: Exception) {
            pending.remove(requestId)
            result.error("recorder", error.message, null)
        }
    }

    override fun onListen(arguments: Any?, sink: EventChannel.EventSink) { events = sink }
    override fun onCancel(arguments: Any?) { events = null }
}
