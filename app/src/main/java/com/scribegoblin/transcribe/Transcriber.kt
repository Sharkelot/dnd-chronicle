package com.scribegoblin.transcribe

import java.io.File

/** Pluggable speech-to-text backend (local Vosk or an OpenAI-compatible endpoint). */
interface Transcriber {
    suspend fun transcribe(segment: File): String
}