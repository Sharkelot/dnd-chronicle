package com.scribegoblin.notes

/** Pluggable LLM backend (local MediaPipe model or an OpenAI-compatible chat endpoint). */
interface LlmClient {
    suspend fun complete(system: String, prompt: String): String
}