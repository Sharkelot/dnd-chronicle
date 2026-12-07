package com.scribegoblin.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScribeGoblinMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ScribeGoblinDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migration1To2PreservesRowsAndAddsNullableOriginalTranscript() {
        val name = "migration-1-2.db"
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO sessions (id, title, createdAt, durationMs, status, participants, notesMarkdown, errorMessage) VALUES (7, 'Campaign', 10, 20, 'DONE', '', 'notes', NULL)")
            execSQL("INSERT INTO segments (id, sessionId, `index`, filePath, startOffsetMs, durationMs, transcript) VALUES (8, 7, 0, '/audio.m4a', 0, 20, 'The party rests')")
            execSQL("INSERT INTO player_notes (id, sessionId, playerName, markdown) VALUES (9, 7, 'Ari', 'found a key')")
            close()
        }

        helper.runMigrationsAndValidate(name, 2, true, ScribeGoblinDatabase.MIGRATION_1_2).use { db ->
            db.query("SELECT title, notesMarkdown FROM sessions WHERE id = 7").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Campaign", cursor.getString(0))
                assertEquals("notes", cursor.getString(1))
            }
            db.query("SELECT transcript, originalTranscript FROM segments WHERE id = 8").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("The party rests", cursor.getString(0))
                assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("originalTranscript")))
            }
            db.query("SELECT playerName, markdown FROM player_notes WHERE id = 9").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Ari", cursor.getString(0))
                assertEquals("found a key", cursor.getString(1))
            }
        }
    }
}
