package com.scribegoblin.notes

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** On-device llama.cpp notes generation. Model weights stay loaded across independent completions. */
class LocalLlmClient(private val context: Context, private val modelPath: String) : LlmClient {
    private val queue = Executors.newSingleThreadExecutor()
    private var handle = 0L
    @Volatile private var closed = false

    override suspend fun complete(system: String, prompt: String): String = try {
        val inputBytes = "$system\n\n$prompt".toByteArray(Charsets.UTF_8).size
        require(inputBytes <= MAX_INPUT_BYTES) { "Notes input is too long for the on-device model" }
        generate(system, prompt, MAX_NEW_TOKENS).also {
            if (it.isBlank()) error("empty response")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw IllegalStateException(ERROR_MESSAGE, e)
    } catch (e: LinkageError) {
        throw IllegalStateException(ERROR_MESSAGE, e)
    }

    suspend fun preflight() {
        val result = generate("You are a helpful assistant.", "Reply with one greeting.", PREFLIGHT_TOKENS)
        check(result.isNotBlank()) { "Local model returned no text" }
    }

    private suspend fun generate(system: String, prompt: String, maxTokens: Int): String {
        return suspendCancellableCoroutine { continuation ->
            val gate = Any()
            var running = false
            continuation.invokeOnCancellation { synchronized(gate) { if (running && handle != 0L) NativeLlama.cancel(handle) } }
            try { queue.execute {
                try {
                    check(!closed) { "Local model is closed" }
                    if (!continuation.isActive) return@execute
                    if (handle == 0L) handle = NativeLlama.create(modelPath, THREADS)
                    check(handle != 0L) { "Could not load local model" }
                    synchronized(gate) {
                        if (!continuation.isActive) return@execute
                        NativeLlama.reset(handle)
                        if (!continuation.isActive) return@execute
                        running = true
                    }
                    val result = NativeLlama.generate(handle, system, prompt, maxTokens)
                    if (continuation.isActive) continuation.resume(result)
                } catch (t: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(t)
                } finally { synchronized(gate) { running = false } }
            } } catch (e: java.util.concurrent.RejectedExecutionException) {
                continuation.resumeWithException(e)
            }
        }
    }

    fun close() {
        closed = true
        runCatching { queue.execute { if (handle != 0L) NativeLlama.close(handle); handle = 0L } }
        queue.shutdown()
    }

    fun closeAndAwait() {
        close()
        while (!queue.awaitTermination(30, TimeUnit.SECONDS)) { }
    }

    companion object {
        const val ERROR_MESSAGE = "Local notes could not run. Retry, download the notes model again, or switch Notes to Cloud in Settings."
        const val MAX_INPUT_BYTES = 7000 // Byte budget only; JNI enforces the actual token/context limit.
        private const val MAX_NEW_TOKENS = 768
        private const val PREFLIGHT_TOKENS = 8
        private val THREADS = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4)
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
