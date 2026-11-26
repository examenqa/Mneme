package com.mneme.android.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SourceEntity::class,
        CaptureEntity::class,
        DraftEntity::class,
        DraftQuestionEntity::class,
        ConceptEntity::class,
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
    version = 1,
    exportSchema = true,
)
abstract class MnemeDatabase : RoomDatabase() {
    abstract fun learningDao(): LearningDao

    companion object {
        internal fun open(context: Context, name: String = "mneme.db"): MnemeDatabase =
            Room.databaseBuilder(context.applicationContext, MnemeDatabase::class.java, name).build()
    }
}
