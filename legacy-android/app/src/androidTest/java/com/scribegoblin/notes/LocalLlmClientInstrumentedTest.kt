package com.scribegoblin

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.scribegoblin.notes.NotesPipeline
import com.scribegoblin.notes.LocalLlmClient
import com.scribegoblin.notes.chunkTranscript
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LocalLlmClientInstrumentedTest {
    private fun model(): File = File(
        InstrumentationRegistry.getInstrumentation().targetContext.filesDir,
        "models/llm.gguf",
    ).also { assumeTrue("Skipped: stage the external Qwen 0.5B test GGUF as files/models/llm.gguf", it.isFile && it.length() > 0) }

    @Test fun initializesAndGeneratesText() = runBlocking {
        val client = LocalLlmClient(InstrumentationRegistry.getInstrumentation().targetContext, model().absolutePath)
        try {
            assertTrue(client.complete("Reply briefly.", "Say hello.").isNotBlank())
        } finally { client.close() }
    }

    @Test fun cancellationStopsGenerationAndClosesCleanly() = runBlocking {
        val client = LocalLlmClient(InstrumentationRegistry.getInstrumentation().targetContext, model().absolutePath)
        try {
            val request = async(Dispatchers.Default) {
                client.complete("Write a long story.", "Describe a vast fantasy world in detail. ".repeat(40))
            }
            delay(250)
            request.cancelAndJoin()
            assertTrue(request.isCancelled)
            assertTrue(client.complete("Reply briefly.", "Say hello.").isNotBlank())
        } finally { client.close() }
    }

    @Test(timeout = 300_000) fun cancelledQueuedRequestNeverStartsAndCloseReturns() = runBlocking {
        val client = LocalLlmClient(InstrumentationRegistry.getInstrumentation().targetContext, model().absolutePath)
        try {
            val first = async(Dispatchers.Default) {
                client.complete("Write a long story.", "Describe a vast fantasy world in detail. ".repeat(40))
            }
            delay(250)
            val second = async(Dispatchers.Default) { client.complete("Reply briefly.", "Say hello.") }
            second.cancelAndJoin()
            try { second.await(); throw AssertionError("cancelled queued request completed") }
            catch (_: CancellationException) { }
            first.cancelAndJoin()
        } finally { client.close() }
    }

    @Test fun notesPipelineReturnsNotes() = runBlocking {
        val client = LocalLlmClient(InstrumentationRegistry.getInstrumentation().targetContext, model().absolutePath)
        try {
            val result = NotesPipeline(client, 7000, NotesPipeline.CHUNK_BYTES_LOCAL).generate(
                "Aria the wizard negotiated with a dwarf merchant and bought a silver key for 20 gold.",
                listOf("Player1: Aria"),
            )
            assertTrue(result.sessionNotes.isNotBlank())
            assertTrue(result.playerNotes.values.any { it.isNotBlank() })
        } finally { client.close() }
    }

    @Test fun localAudioTranscriptSmokeIfStaged() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val transcriptFile = File(context.filesDir, "local-llm-smoke.txt")
            assumeTrue("Skipped: no reduced real-audio transcript was staged", transcriptFile.isFile && transcriptFile.length() > 0)
            val transcript = transcriptFile.readText()
            val client = LocalLlmClient(context, model().absolutePath)
            val totalStart = SystemClock.elapsedRealtime()
            try {
                val initStart = SystemClock.elapsedRealtime()
                client.preflight()
                android.util.Log.i("LLM_SMOKE", "init_and_preflight_ms=${SystemClock.elapsedRealtime() - initStart}")
                val outputs = mutableListOf<String>()
                chunkTranscript(transcript, NotesPipeline.CHUNK_BYTES_LOCAL).forEachIndexed { index, chunk ->
                    val start = SystemClock.elapsedRealtime()
                    outputs += client.complete(
                        "You are a concise D&D session scribe. Summarize this transcript chunk as bullet facts.",
                        "Transcript chunk:\n$chunk",
                    )
                    android.util.Log.i(
                        "LLM_SMOKE",
                        "chunk=${index + 1} input_bytes=${chunk.toByteArray(Charsets.UTF_8).size} elapsed_ms=${SystemClock.elapsedRealtime() - start}",
                    )
                }
                assertTrue(outputs.any { it.isNotBlank() })
                android.util.Log.i(
                    "LLM_SMOKE",
                    "total_ms=${SystemClock.elapsedRealtime() - totalStart} sample=${outputs.joinToString(" ").take(500)}",
                )
            } finally { client.close() }
        }
    }
}
