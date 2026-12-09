package com.scribegoblin.llama

import android.os.Handler
import android.os.Looper
import android.content.pm.ApplicationInfo
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SgLlamaPlugin : FlutterPlugin, MethodChannel.MethodCallHandler {
    private lateinit var channel: MethodChannel
    private var debugBuild = false
    private val queue = Executors.newSingleThreadExecutor()
    @Volatile private var handle = 0L
    @Volatile private var closed = false
    @Volatile private var cancelRequested = false
    private val main = Handler(Looper.getMainLooper())

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        debugBuild = (binding.applicationContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        channel = MethodChannel(binding.binaryMessenger, "sg_llama/methods")
        channel.setMethodCallHandler(this)
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        closed = true
        queue.shutdown()
        try { queue.awaitTermination(60, TimeUnit.SECONDS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        releaseHandle()
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        if ((call.method == "benchComplete" || call.method == "peakRssKb") && !debugBuild) {
            result.notImplemented()
            return
        }
        when (call.method) {
            "preflight", "complete", "benchComplete" -> {
                val path = call.argument<String>("path")
                val system = call.argument<String>("system") ?: ""
                val prompt = call.argument<String>("prompt") ?: ""
                val maxTokens = call.argument<Int>("maxTokens") ?: 768
                if (path.isNullOrBlank() || (call.method != "preflight" && (system + prompt).toByteArray().size > 7000)) {
                    result.error("arguments", "Missing model path or notes input exceeds 7000 bytes", null)
                    return
                }
                queue.execute {
                    try {
                        check(!closed) { "Local notes engine is closed" }
                        synchronized(handleLock) {
                            if (handle == 0L) handle = NativeLlama.create(path, (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4))
                        }
                        check(handle != 0L) { "Could not load local model" }
                        NativeLlama.reset(handle)
                        if (cancelRequested) NativeLlama.cancel(handle)
                        val benchmark = call.method == "benchComplete"
                        val output = NativeLlama.generate(handle, system, prompt, maxTokens, benchmark)
                        check(output.isNotBlank()) { "Local model returned no text" }
                        val value: Any = if (call.method == "benchComplete") {
                            val metrics = NativeLlama.metrics(handle)
                            mapOf("text" to output, "prompt_tokens" to metrics[0],
                                "generation_tokens" to metrics[1], "prompt_eval_ms" to metrics[2],
                                "generation_ms" to metrics[3])
                        } else output
                        main.post { result.success(value) }
                    } catch (error: Throwable) {
                        main.post { result.error("llama", error.message, null) }
                    }
                }
            }
            "cancel" -> {
                synchronized(handleLock) { if (handle != 0L) NativeLlama.cancel(handle) }
                result.success(null)
            }
            "peakRssKb" -> {
                val hwm = java.io.File("/proc/self/status").useLines { lines ->
                    lines.firstOrNull { it.startsWith("VmHWM:") }?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull()
                }
                result.success(hwm)
            }
            "closeAndAwait" -> {
                cancelRequested = true
                synchronized(handleLock) { if (handle != 0L) NativeLlama.cancel(handle) }
                queue.execute { releaseHandle(); main.post { result.success(null) } }
            }
            else -> result.notImplemented()
        }
    }

    private fun releaseHandle() {
        synchronized(handleLock) {
            if (handle != 0L) {
                NativeLlama.close(handle)
                handle = 0L
            }
            cancelRequested = false
        }
    }

    private val handleLock = Any()

    private object NativeLlama {
        init { System.loadLibrary("scribegoblin_llama") }
        external fun create(path: String, threads: Int): Long
        external fun generate(handle: Long, system: String, prompt: String, maxTokens: Int, benchmark: Boolean): String
        external fun reset(handle: Long)
        external fun cancel(handle: Long)
        external fun close(handle: Long)
        external fun metrics(handle: Long): DoubleArray
    }
}
