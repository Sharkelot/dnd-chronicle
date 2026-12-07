package com.dndchronicle.record

import android.media.MediaMetadataRetriever
import android.util.Log
import com.dndchronicle.AppContainer
import com.dndchronicle.data.SegmentEntity
import java.io.File

private val SEGMENT_FILE = Regex("seg_(\\d+)\\.m4a")

/**
 * Pure: which session-directory files are finalized recordings with no database row — the
 * window where the process died after `MediaRecorder.stop()` but before the segment insert.
 * [dbFilePaths] are the absolute paths of the session's existing segment rows.
 */
fun findOrphanSegmentNames(fileNames: List<String>, dbFilePaths: List<String>): List<String> {
    val known = dbFilePaths.map { it.substringAfterLast('/') }.toSet()
    return fileNames.filter { SEGMENT_FILE.matches(it) && it !in known }.sorted()
}

/**
 * Inserts a DB row for every orphan `seg_*.m4a` so transcription sees it. Duration comes
 * from MediaMetadataRetriever (0 when unknown); the start offset is estimated from the
 * preceding segments. Safe to call repeatedly.
 */
suspend fun reconcileOrphanSegments(container: AppContainer, sessionId: Long) {
    val dir = container.sessionsDir(sessionId)
    val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
    val dbSegments = container.db.segmentDao().getBySession(sessionId)
    val orphanNames = findOrphanSegmentNames(files.map { it.name }, dbSegments.map { it.filePath })
    if (orphanNames.isEmpty()) return
    val byIndex = dbSegments.sortedBy { it.index }.toMutableList()
    for (name in orphanNames) {
        val index = SEGMENT_FILE.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: continue
        val startOffsetMs = segmentStartOffset(byIndex, index)
        val file = File(dir, name)
        val duration = mediaDurationMs(file)
        if (duration <= 0) {
            Log.w("OrphanSegments", "Skipping unreadable orphan segment $name")
            continue
        }
        val segment = SegmentEntity(
                sessionId = sessionId,
                index = index,
                filePath = file.absolutePath,
                startOffsetMs = startOffsetMs,
                durationMs = duration,
            )
        container.db.segmentDao().insert(segment)
        byIndex += segment
    }
}

internal fun segmentStartOffset(segments: List<SegmentEntity>, index: Int): Long =
    segments.filter { it.index < index }.maxOfOrNull { it.startOffsetMs + it.durationMs } ?: 0L

private fun mediaDurationMs(file: File): Long = runCatching {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } finally {
        retriever.release()
    }
}.getOrDefault(0L)
