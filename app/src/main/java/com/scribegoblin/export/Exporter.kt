package com.scribegoblin.export

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.scribegoblin.data.ScribeGoblinDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable
data class SessionJson(
    val id: Long,
    val title: String,
    val createdAt: Long,
    val durationMs: Long,
    val status: String,
    val participants: String,
    val notesMarkdown: String,
)

@Serializable
data class SegmentJson(
    val index: Int,
    val file: String,
    val startOffsetMs: Long,
    val durationMs: Long,
    val transcript: String?,
    val originalTranscript: String? = null,
)

@Serializable
data class PlayerJson(val playerName: String, val markdown: String)

@Serializable
data class SessionExportJson(
    val session: SessionJson,
    val segments: List<SegmentJson>,
    val playerNotes: List<PlayerJson>,
)

/**
 * Exports sessions as .zip through SAF (no storage permission): session.json,
 * transcript.md, notes.md, players/<name>-<id>.md and — for single-session exports — the
 * audio segments.
 */
object Exporter {

    private val json = Json { prettyPrint = true; encodeDefaults = true }

    suspend fun exportSession(
        context: Context,
        db: ScribeGoblinDatabase,
        sessionId: Long,
        uri: Uri,
        includeAudio: Boolean,
    ) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri) ?: error("could not open export file")
        out.use { stream ->
            ZipOutputStream(stream).use { zip ->
                writeSession(zip, db, sessionId, includeAudio, "")
            }
        }
    }

    suspend fun exportLibrary(context: Context, db: ScribeGoblinDatabase, uri: Uri) =
        withContext(Dispatchers.IO) {
            val out = context.contentResolver.openOutputStream(uri) ?: error("could not open export file")
            out.use { stream ->
                ZipOutputStream(stream).use { zip ->
                    for (session in db.sessionDao().getAll()) {
                        val folder = "session-${session.id}-${sanitize(session.title)}/"
                        writeSession(zip, db, session.id, includeAudio = false, folder)
                    }
                }
            }
        }

    private suspend fun writeSession(
        zip: ZipOutputStream,
        db: ScribeGoblinDatabase,
        sessionId: Long,
        includeAudio: Boolean,
        prefix: String,
    ) {
        val session = db.sessionDao().getById(sessionId) ?: return
        val segments = db.segmentDao().getBySession(sessionId)
        val players = db.playerNoteDao().getBySession(sessionId)
        val export = SessionExportJson(
            session = SessionJson(
                session.id, session.title, session.createdAt, session.durationMs,
                session.status, session.participants, session.notesMarkdown,
            ),
            segments = segments.map {
                SegmentJson(it.index, File(it.filePath).name, it.startOffsetMs, it.durationMs, it.transcript, it.originalTranscript)
            },
            playerNotes = players.map { PlayerJson(it.playerName, it.markdown) },
        )
        zip.putNextEntry(ZipEntry("${prefix}session.json"))
        zip.write(json.encodeToString(SessionExportJson.serializer(), export).toByteArray())
        zip.closeEntry()

        zip.putNextEntry(ZipEntry("${prefix}transcript.md"))
        zip.write(
            segments.map { it.transcript.orEmpty() }
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
                .toByteArray(),
        )
        zip.closeEntry()

        zip.putNextEntry(ZipEntry("${prefix}notes.md"))
        zip.write(session.notesMarkdown.toByteArray())
        zip.closeEntry()

        for (player in players) {
            zip.putNextEntry(ZipEntry("${prefix}players/${sanitize(player.playerName)}-${player.id}.md"))
            zip.write(player.markdown.toByteArray())
            zip.closeEntry()
        }

        if (includeAudio) {
            for (segment in segments) {
                val file = File(segment.filePath)
                if (file.isFile) {
                    zip.putNextEntry(ZipEntry("${prefix}audio/${file.name}"))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(80).ifBlank { "untitled" }

    /** Best-effort removal of a partial export target; not every SAF provider supports delete. */
    fun deleteDocument(context: Context, uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }
}
