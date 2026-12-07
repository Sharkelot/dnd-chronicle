package com.scribegoblin.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SessionEntity::class, SegmentEntity::class, PlayerNoteEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class ScribeGoblinDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun segmentDao(): SegmentDao
    abstract fun playerNoteDao(): PlayerNoteDao

    companion object {
        @Volatile
        private var instance: ScribeGoblinDatabase? = null

        fun closeForWipe() = synchronized(this) {
            instance?.close()
            instance = null
        }

        fun get(context: Context): ScribeGoblinDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ScribeGoblinDatabase::class.java,
                "scribe-goblin.db",
            ).build().also { instance = it }
        }
    }
}
