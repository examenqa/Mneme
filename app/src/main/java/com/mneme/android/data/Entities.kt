package com.mneme.android.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey val id: String,
    val title: String?,
    val link: String?,
    val locator: String?,
)

@Serializable
@Entity(tableName = "captures")
data class CaptureEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val originalText: String?,
    val createdAt: Long,
)

@Serializable
@Entity(
    tableName = "drafts",
    foreignKeys = [
        ForeignKey(entity = CaptureEntity::class, parentColumns = ["id"], childColumns = ["captureId"]),
        ForeignKey(entity = SourceEntity::class, parentColumns = ["id"], childColumns = ["sourceId"]),
    ],
    indices = [Index(value = ["captureId"], unique = true), Index("sourceId")],
)
data class DraftEntity(
    @PrimaryKey val id: String,
    val captureId: String,
    val sourceId: String?,
    val text: String,
    val proposalTitle: String? = null,
    val proposalBody: String? = null,
    val version: Long = 0,
)

@Serializable
@Entity(
    tableName = "draft_questions",
    primaryKeys = ["draftId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = DraftEntity::class,
            parentColumns = ["id"],
            childColumns = ["draftId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class DraftQuestionEntity(
    val draftId: String,
    val position: Int,
    val prompt: String,
    val answer: String,
)

@Serializable
@Entity(tableName = "concepts")
data class ConceptEntity(
    @PrimaryKey val id: String,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    @ColumnInfo(defaultValue = "0") val referenceOnly: Boolean = false,
    @ColumnInfo(defaultValue = "0") val libraryVersion: Long = 0,
)

@Serializable
@Entity(
    tableName = "concept_tags",
    primaryKeys = ["conceptId", "name"],
    foreignKeys = [
        ForeignKey(entity = ConceptEntity::class, parentColumns = ["id"], childColumns = ["conceptId"]),
    ],
)
data class ConceptTagEntity(
    val conceptId: String,
    val name: String,
)

@Serializable
@Entity(
    tableName = "concept_revisions",
    foreignKeys = [
        ForeignKey(entity = ConceptEntity::class, parentColumns = ["id"], childColumns = ["conceptId"]),
        ForeignKey(entity = CaptureEntity::class, parentColumns = ["id"], childColumns = ["captureId"]),
    ],
    indices = [Index(value = ["conceptId", "revisionNumber"], unique = true), Index("captureId")],
)
data class ConceptRevisionEntity(
    @PrimaryKey val id: String,
    val conceptId: String,
    val revisionNumber: Long,
    val captureId: String,
    val title: String,
    val body: String,
    val createdAt: Long,
)

@Serializable
@Entity(
    tableName = "revision_sources",
    primaryKeys = ["revisionId", "sourceId"],
    foreignKeys = [
        ForeignKey(
            entity = ConceptRevisionEntity::class,
            parentColumns = ["id"],
            childColumns = ["revisionId"],
        ),
        ForeignKey(entity = SourceEntity::class, parentColumns = ["id"], childColumns = ["sourceId"]),
    ],
    indices = [Index("sourceId")],
)
data class RevisionSourceEntity(
    val revisionId: String,
    val sourceId: String,
)

@Serializable
@Entity(
    tableName = "questions",
    foreignKeys = [
        ForeignKey(entity = ConceptEntity::class, parentColumns = ["id"], childColumns = ["conceptId"]),
    ],
    indices = [Index("conceptId")],
)
data class QuestionEntity(
    @PrimaryKey val id: String,
    val conceptId: String,
    val createdAt: Long,
    val retired: Boolean = false,
)

@Serializable
@Entity(
    tableName = "question_revisions",
    foreignKeys = [
        ForeignKey(entity = QuestionEntity::class, parentColumns = ["id"], childColumns = ["questionId"]),
        ForeignKey(
            entity = ConceptRevisionEntity::class,
            parentColumns = ["id"],
            childColumns = ["conceptRevisionId"],
        ),
    ],
    indices = [
        Index(value = ["questionId", "revisionNumber"], unique = true),
        Index(value = ["questionId", "id"], unique = true),
        Index("conceptRevisionId"),
    ],
)
data class QuestionRevisionEntity(
    @PrimaryKey val id: String,
    val questionId: String,
    val revisionNumber: Long,
    val conceptRevisionId: String,
    val prompt: String,
    val answer: String,
    val createdAt: Long,
)

@Serializable
@Entity(
    tableName = "question_schedules",
    foreignKeys = [
        ForeignKey(entity = QuestionEntity::class, parentColumns = ["id"], childColumns = ["questionId"]),
    ],
)
data class QuestionScheduleEntity(
    @PrimaryKey val questionId: String,
    val dueEpochDay: Long?,
    val intervalStep: Int,
    val lastSuccessfulGapDays: Int?,
    val retryAtEpochMillis: Long?,
    val version: Long = 0,
)

@Serializable
@Entity(
    tableName = "review_events",
    foreignKeys = [
        ForeignKey(
            entity = QuestionRevisionEntity::class,
            parentColumns = ["questionId", "id"],
            childColumns = ["questionId", "questionRevisionId"],
        ),
        ForeignKey(
            entity = ReviewSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
        ),
    ],
    indices = [Index(value = ["questionId", "questionRevisionId"]), Index("sessionId")],
)
data class ReviewEventEntity(
    @PrimaryKey val id: String,
    val questionId: String,
    val questionRevisionId: String,
    val rating: String,
    val hinted: Boolean,
    val reviewedAt: Long,
    val policyVersion: Int,
    val dueEpochDay: Long?,
    val intervalStep: Int,
    val lastSuccessfulGapDays: Int?,
    val retryAtEpochMillis: Long?,
    val scheduleVersion: Long,
    val sessionId: String?,
    val sessionCursor: Int?,
    val sessionVersion: Long?,
)

@Serializable
@Entity(tableName = "review_sessions")
data class ReviewSessionEntity(
    @PrimaryKey val id: String,
    val cursor: Int = 0,
    val version: Long = 0,
)

@Serializable
@Entity(
    tableName = "review_session_questions",
    primaryKeys = ["sessionId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = ReviewSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
        ),
        ForeignKey(entity = QuestionEntity::class, parentColumns = ["id"], childColumns = ["questionId"]),
    ],
    indices = [Index("questionId")],
)
data class ReviewSessionQuestionEntity(
    val sessionId: String,
    val position: Int,
    val questionId: String,
)

@Serializable
@Entity(tableName = "settings")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String,
    val version: Long = 0,
)
