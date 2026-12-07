package com.scribegoblin.llama

import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SgLlamaPlugin : FlutterPlugin, MethodChannel.MethodCallHandler {
    private lateinit var channel: MethodChannel
    private val queue = Executors.newSingleThreadExecutor()
    @Volatile private var handle = 0L
    @Volatile private var closed = false
    private val main = Handler(Looper.getMainLooper())

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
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
        when (call.method) {
            "preflight", "complete" -> {
                val path = call.argument<String>("path")
                val system = call.argument<String>("system") ?: ""
                val prompt = call.argument<String>("prompt") ?: ""
                val maxTokens = call.argument<Int>("maxTokens") ?: 768
                if (path.isNullOrBlank() || (call.method == "complete" && (system + prompt).toByteArray().size > 7000)) {
                    result.error("arguments", "Missing model path or notes input exceeds 7000 bytes", null)
                    return
                }
                queue.execute {
                    try {
                        check(!closed) { "Local notes engine is closed" }
                        if (handle == 0L) handle = NativeLlama.create(path, (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4))
                        check(handle != 0L) { "Could not load local model" }
                        NativeLlama.reset(handle)
                        val output = NativeLlama.generate(handle, system, prompt, maxTokens)
                        check(output.isNotBlank()) { "Local model returned no text" }
                        main.post { result.success(output) }
                    } catch (error: Throwable) {
                        main.post { result.error("llama", error.message, null) }
                    }
                }
            }
            "cancel" -> {
                if (handle != 0L) NativeLlama.cancel(handle)
                result.success(null)
            }
            "closeAndAwait" -> {
                try {
                    queue.submit { releaseHandle() }.get(60, TimeUnit.SECONDS)
                    result.success(null)
                } catch (error: Throwable) {
                    result.error("llama-close", error.message, null)
                }
            }
            else -> result.notImplemented()
        }
    }

    private fun releaseHandle() {
        if (handle != 0L) {
            NativeLlama.close(handle)
            handle = 0L
        }
    }

    private object NativeLlama {
        init { System.loadLibrary("scribegoblin_llama") }
        external fun create(path: String, threads: Int): Long
        external fun generate(handle: Long, system: String, prompt: String, maxTokens: Int): String
        external fun reset(handle: Long)
        external fun cancel(handle: Long)
        external fun close(handle: Long)
    }
}
