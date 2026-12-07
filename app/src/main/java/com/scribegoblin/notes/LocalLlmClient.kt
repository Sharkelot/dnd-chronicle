package com.scribegoblin.notes

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** On-device llama.cpp notes generation. Model weights stay loaded across independent completions. */
class LocalLlmClient(private val context: Context, private val modelPath: String) : LlmClient {
    private val queue = Executors.newSingleThreadExecutor()
    private val dispatcher = queue.asCoroutineDispatcher()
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
        check(!closed) { "Local model is closed" }
        withContext(dispatcher) {
            if (handle == 0L) handle = NativeLlama.create(modelPath, THREADS)
            check(handle != 0L) { "Could not load local model" }
            NativeLlama.reset(handle)
        }
        return suspendCancellableCoroutine { continuation ->
            val model = handle
            continuation.invokeOnCancellation { if (model != 0L) NativeLlama.cancel(model) }
            queue.execute {
                try {
                    val result = NativeLlama.generate(model, system, prompt, maxTokens)
                    if (continuation.isActive) continuation.resume(result)
                } catch (t: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(t)
                }
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        val model = handle
        if (model != 0L) {
            NativeLlama.cancel(model)
            runCatching { kotlinx.coroutines.runBlocking { withContext(dispatcher) { NativeLlama.close(model) } } }
            handle = 0L
        }
        dispatcher.close()
    }

    companion object {
        const val ERROR_MESSAGE = "Local notes could not run. Retry, download the notes model again, or switch Notes to Cloud in Settings."
        const val MAX_INPUT_BYTES = 7000 // F-08 local pipeline budget; <= about 2,334 tokens plus ChatML wrapper.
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
