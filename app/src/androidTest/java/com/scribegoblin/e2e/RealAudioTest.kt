package com.scribegoblin.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.scribegoblin.ScribeGoblinApp
import com.scribegoblin.data.SegmentEntity
import com.scribegoblin.data.SessionEntity
import com.scribegoblin.data.STATUS_DONE
import com.scribegoblin.settings.Mode
import com.scribegoblin.transcribe.TranscriptionService
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class RealAudioOnly

/** File-based real pipeline: MediaCodec AAC decode -> local Vosk -> cloud notes. */
@RunWith(AndroidJUnit4::class)
@RealAudioOnly
class RealAudioTest {
    @Test fun transcribesRealClipAndGeneratesCloudNotes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as ScribeGoblinApp
        val args = InstrumentationRegistry.getArguments()
        val input = File(context.filesDir, "real-audio/input.m4a")
        check(input.isFile && input.length() > 0) { "Stage input.m4a at files/real-audio/" }
        check(File(app.container.models.voskDir, "am/final.mdl").isFile) { "Vosk model missing" }
        val started = System.nanoTime()
        app.container.settings.apply {
            transcriptionMode = Mode.LOCAL
            notesMode = Mode.CLOUD
            cloudBaseUrl = "http://10.0.2.2:18080/v1"
            cloudChatModel = "gemma-4-e4b-it"
            cloudApiKey = "internal-qa"
        }
        val sessionId = app.container.db.sessionDao().insert(
            SessionEntity(title = "Real D&D Audio QA", createdAt = System.currentTimeMillis(), participants = (args.getString("participants") ?: "Player 1: Adventurer").replace("%0A", "\n")),
        )
        app.container.db.segmentDao().insert(
            SegmentEntity(sessionId = sessionId, index = 0, filePath = input.path, startOffsetMs = 0, durationMs = args.getString("durationMs")?.toLong() ?: 600_000),
        )
        TranscriptionService.start(context, sessionId)
        var transcribedAt = 0L
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(30)
        var lastStatus: String? = null
        while (System.nanoTime() < deadline) {
            val session = app.container.db.sessionDao().getById(sessionId)
            lastStatus = session?.status
            if (session?.status == "GENERATING" && transcribedAt == 0L) transcribedAt = System.nanoTime()
            check(session?.status != "ERROR") { "Pipeline error: ${session?.errorMessage}" }
            if (session?.status == STATUS_DONE) break
            kotlinx.coroutines.delay(1_000)
        }
        check(lastStatus == STATUS_DONE) { "Pipeline timed out after 30 minutes; last status: $lastStatus" }
        val finished = System.nanoTime()
        val session = checkNotNull(app.container.db.sessionDao().getById(sessionId))
        val transcript = app.container.db.segmentDao().getBySession(sessionId).joinToString("\n\n") { it.transcript.orEmpty() }
        val playerNotes = app.container.db.playerNoteDao().getBySession(sessionId)
        val output = File(checkNotNull(context.getExternalFilesDir(null)), "real-audio/output").apply { mkdirs() }
        File(output, "transcript.txt").writeText(transcript)
        File(output, "notes.md").writeText(session.notesMarkdown)
        File(output, "player-notes.json").writeText(org.json.JSONArray().also { array ->
            playerNotes.forEach { array.put(org.json.JSONObject().put("player", it.playerName).put("markdown", it.markdown)) }
        }.toString(2))
        File(output, "timings.json").writeText(org.json.JSONObject()
            .put("session_id", sessionId)
            .put("transcription_seconds", (transcribedAt - started) / 1e9)
            .put("notes_seconds", (finished - transcribedAt) / 1e9)
            .put("pipeline_seconds", (finished - started) / 1e9)
            .put("duration_ms", args.getString("durationMs")?.toLong() ?: 600_000)
            .toString(2))
        check(session.status == STATUS_DONE)
        check(transcript.isNotBlank()) { "Vosk returned an empty transcript" }
        check(session.notesMarkdown.isNotBlank()) { "Gemma returned empty session notes" }
        check(playerNotes.isNotEmpty()) { "Gemma returned no player notes" }
    }
}
