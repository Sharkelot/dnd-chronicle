package com.scribegoblin.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query(
        "SELECT * FROM sessions WHERE title LIKE '%' || :q || '%' " +
            "OR notesMarkdown LIKE '%' || :q || '%' ORDER BY createdAt DESC",
    )
    fun search(q: String): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    fun observeById(id: Long): Flow<SessionEntity?>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun getById(id: Long): SessionEntity?

    @Query("SELECT * FROM sessions ORDER BY createdAt DESC")
    suspend fun getAll(): List<SessionEntity>

    @Query("SELECT COUNT(*) FROM sessions")
    suspend fun count(): Int

    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Update
    suspend fun update(session: SessionEntity)

    @Query("UPDATE sessions SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    @Query("UPDATE sessions SET participants = :participants WHERE id = :id")
    suspend fun setParticipants(id: Long, participants: String)

    @Query("UPDATE sessions SET notesMarkdown = :markdown WHERE id = :id")
    suspend fun setNotes(id: Long, markdown: String)

    @Query("UPDATE sessions SET status = :status, errorMessage = :error WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, error: String? = null)

    @Query("UPDATE sessions SET durationMs = :durationMs WHERE id = :id")
    suspend fun setDuration(id: Long, durationMs: Long)

    @Query("SELECT * FROM sessions WHERE status = :status")
    suspend fun getByStatus(status: String): List<SessionEntity>

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM sessions")
    suspend fun deleteAll()
}

@Dao
interface SegmentDao {
    @Query("SELECT * FROM segments WHERE sessionId = :sessionId ORDER BY `index`")
    fun observeBySession(sessionId: Long): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE sessionId = :sessionId ORDER BY `index`")
    suspend fun getBySession(sessionId: Long): List<SegmentEntity>

    @Query("SELECT * FROM segments WHERE sessionId = :sessionId AND transcript IS NULL ORDER BY `index`")
    suspend fun pendingBySession(sessionId: Long): List<SegmentEntity>

    @Query("SELECT COUNT(*) FROM segments WHERE sessionId = :sessionId")
    suspend fun count(sessionId: Long): Int

    @Query("SELECT COUNT(*) FROM segments WHERE sessionId = :sessionId AND transcript IS NOT NULL")
    suspend fun countTranscribed(sessionId: Long): Int

    @Insert
    suspend fun insert(segment: SegmentEntity): Long

    @Update
    suspend fun update(segment: SegmentEntity)

    @Query("UPDATE segments SET transcript = :transcript WHERE id = :id")
    suspend fun setTranscript(id: Long, transcript: String)

    @Query("UPDATE segments SET originalTranscript = COALESCE(originalTranscript, transcript), transcript = :transcript WHERE id = :id")
    suspend fun setEditedTranscript(id: Long, transcript: String)

    @Query("DELETE FROM segments WHERE sessionId = :sessionId")
    suspend fun deleteBySession(sessionId: Long)

    @Query("DELETE FROM segments")
    suspend fun deleteAll()
}

@Dao
interface PlayerNoteDao {
    @Query("SELECT * FROM player_notes WHERE sessionId = :sessionId ORDER BY id")
    fun observeBySession(sessionId: Long): Flow<List<PlayerNoteEntity>>

    @Query("SELECT * FROM player_notes WHERE sessionId = :sessionId ORDER BY id")
    suspend fun getBySession(sessionId: Long): List<PlayerNoteEntity>

    @Insert
    suspend fun insert(note: PlayerNoteEntity): Long

    @Update
    suspend fun update(note: PlayerNoteEntity)

    @Query("DELETE FROM player_notes WHERE sessionId = :sessionId")
    suspend fun deleteBySession(sessionId: Long)

    @Query("DELETE FROM player_notes")
    suspend fun deleteAll()
}
