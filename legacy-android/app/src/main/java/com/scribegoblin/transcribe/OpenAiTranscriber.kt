package com.scribegoblin.transcribe

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File

/** OpenAI-compatible `/audio/transcriptions` (works with cloud APIs and local whisper servers). */
class OpenAiTranscriber(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
) : Transcriber {

    override suspend fun transcribe(segment: File): String = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                segment.name,
                segment.asRequestBody("audio/mp4".toMediaType()),
            )
            .addFormDataPart("model", model)
            .build()
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/audio/transcriptions")
            .header("Authorization", "Bearer $apiKey")
            .post(body)
            .build()
        http.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("Transcription server returned HTTP ${response.code}")
            }
            Json.parseToJsonElement(payload).jsonObject["text"]?.jsonPrimitive?.content
                ?: error("no text field in transcription response")
        }
    }
}
