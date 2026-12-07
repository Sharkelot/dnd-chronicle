package com.scribegoblin.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SessionEntity::class, SegmentEntity::class, PlayerNoteEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class ScribeGoblinDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun segmentDao(): SegmentDao
    abstract fun playerNoteDao(): PlayerNoteDao

    companion object {
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE segments ADD COLUMN originalTranscript TEXT")
            }
        }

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
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}
