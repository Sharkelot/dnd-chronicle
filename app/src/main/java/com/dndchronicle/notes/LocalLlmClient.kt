package com.dndchronicle.notes

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** On-device notes generation with MediaPipe LlmInference. Created once, closed when done. */
class LocalLlmClient(private val context: Context, private val modelPath: String) : LlmClient {

    private var inference: LlmInference? = null

    override suspend fun complete(system: String, prompt: String): String =
        withContext(Dispatchers.IO) {
            val input = "$system\n\n$prompt"
            // 4096 tokens covers input + output; 7000 bytes is <= ~2300 tokens even at 3 bytes/token, leaving room to answer.
            require(input.toByteArray(Charsets.UTF_8).size <= 7000) { "Notes input is too long for the on-device model" }
            val instance = inference ?: LlmInference.createFromOptions(
                context,
                LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelPath)
                    .setMaxTokens(MAX_TOKENS)
                    .build(),
            ).also { inference = it }
            instance.generateResponse(input)
        }

    fun close() {
        runCatching { inference?.close() }
        inference = null
    }

    companion object {
        // Qwen2.5-1.5B q8 model ships with a 4096-token KV cache.
        const val MAX_TOKENS = 4096
    }
}
