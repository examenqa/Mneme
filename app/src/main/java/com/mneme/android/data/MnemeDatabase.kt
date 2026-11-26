package com.mneme.android.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SourceEntity::class,
        CaptureEntity::class,
        DraftEntity::class,
        DraftQuestionEntity::class,
        ConceptEntity::class,
        ConceptTagEntity::class,
        ConceptRevisionEntity::class,
        RevisionSourceEntity::class,
        QuestionEntity::class,
        QuestionRevisionEntity::class,
        QuestionScheduleEntity::class,
        ReviewEventEntity::class,
        ReviewSessionEntity::class,
        ReviewSessionQuestionEntity::class,
        SettingEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class MnemeDatabase : RoomDatabase() {
    abstract fun learningDao(): LearningDao
    abstract fun backupDao(): BackupDao

    companion object {
        internal fun open(context: Context, name: String = "mneme.db"): MnemeDatabase =
            Room.databaseBuilder(context.applicationContext, MnemeDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2)
                .build()

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE concepts ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE concepts ADD COLUMN referenceOnly INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE concepts ADD COLUMN libraryVersion INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE concept_tags (
                        conceptId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        PRIMARY KEY (conceptId, name),
                        FOREIGN KEY (conceptId) REFERENCES concepts (id)
                    )
                    """.trimIndent(),
                )
            }
        }
    }
}
