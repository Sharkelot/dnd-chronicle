package com.scribegoblin.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

const val STATUS_RECORDING = "RECORDING"
const val STATUS_PAUSED = "PAUSED"
const val STATUS_RECORDED = "RECORDED"
const val STATUS_TRANSCRIBING = "TRANSCRIBING"
const val STATUS_TRANSCRIBED = "TRANSCRIBED"
const val STATUS_GENERATING = "GENERATING"
const val STATUS_DONE = "DONE"
const val STATUS_ERROR = "ERROR"

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val durationMs: Long = 0,
    val status: String = STATUS_RECORDED,
    val participants: String = "",
    val notesMarkdown: String = "",
    val errorMessage: String? = null,
)

@Entity(
    tableName = "segments",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sessionId")],
)
data class SegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val index: Int,
    val filePath: String,
    val startOffsetMs: Long,
    val durationMs: Long,
    val transcript: String? = null,
    val originalTranscript: String? = null,
)

@Entity(
    tableName = "player_notes",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sessionId")],
)
data class PlayerNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val playerName: String,
    val markdown: String,
)
