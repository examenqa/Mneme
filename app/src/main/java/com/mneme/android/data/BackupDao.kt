package com.mneme.android.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface BackupDao {
    @Query("SELECT * FROM sources ORDER BY id")
    suspend fun readSources(): List<SourceEntity>

    @Query("SELECT * FROM captures ORDER BY id")
    suspend fun readCaptures(): List<CaptureEntity>

    @Query("SELECT * FROM drafts ORDER BY id")
    suspend fun readDrafts(): List<DraftEntity>

    @Query("SELECT * FROM draft_questions ORDER BY draftId, position")
    suspend fun readDraftQuestions(): List<DraftQuestionEntity>

    @Query("SELECT * FROM concepts ORDER BY id")
    suspend fun readConcepts(): List<ConceptEntity>

    @Query("SELECT * FROM concept_revisions ORDER BY id")
    suspend fun readConceptRevisions(): List<ConceptRevisionEntity>

    @Query("SELECT * FROM revision_sources ORDER BY revisionId, sourceId")
    suspend fun readRevisionSources(): List<RevisionSourceEntity>

    @Query("SELECT * FROM questions ORDER BY id")
    suspend fun readQuestions(): List<QuestionEntity>

    @Query("SELECT * FROM question_revisions ORDER BY id")
    suspend fun readQuestionRevisions(): List<QuestionRevisionEntity>

    @Query("SELECT * FROM question_schedules ORDER BY questionId")
    suspend fun readSchedules(): List<QuestionScheduleEntity>

    @Query("SELECT * FROM review_events ORDER BY id")
    suspend fun readReviewEvents(): List<ReviewEventEntity>

    @Query("SELECT * FROM review_sessions ORDER BY id")
    suspend fun readSessions(): List<ReviewSessionEntity>

    @Query("SELECT * FROM review_session_questions ORDER BY sessionId, position")
    suspend fun readSessionQuestions(): List<ReviewSessionQuestionEntity>

    @Query("SELECT * FROM concept_tags ORDER BY conceptId, name")
    suspend fun readConceptTags(): List<ConceptTagEntity>

    @Query("SELECT * FROM settings WHERE `key` IN (:keys) ORDER BY `key`")
    suspend fun readSettings(keys: Set<String>): List<SettingEntity>

    @Query("DELETE FROM sources")
    suspend fun deleteSources()

    @Query("DELETE FROM captures")
    suspend fun deleteCaptures()

    @Query("DELETE FROM drafts")
    suspend fun deleteDrafts()

    @Query("DELETE FROM concepts")
    suspend fun deleteConcepts()

    @Query("DELETE FROM concept_revisions")
    suspend fun deleteConceptRevisions()

    @Query("DELETE FROM revision_sources")
    suspend fun deleteRevisionSources()

    @Query("DELETE FROM questions")
    suspend fun deleteQuestions()

    @Query("DELETE FROM question_revisions")
    suspend fun deleteQuestionRevisions()

    @Query("DELETE FROM question_schedules")
    suspend fun deleteSchedules()

    @Query("DELETE FROM review_events")
    suspend fun deleteReviewEvents()

    @Query("DELETE FROM review_sessions")
    suspend fun deleteSessions()

    @Query("DELETE FROM review_session_questions")
    suspend fun deleteSessionQuestions()

    @Query("DELETE FROM concept_tags")
    suspend fun deleteConceptTags()

    @Query("DELETE FROM settings WHERE `key` IN (:keys)")
    suspend fun deleteSettings(keys: Set<String>)

    @Insert
    suspend fun insertSources(rows: List<SourceEntity>)

    @Insert
    suspend fun insertCaptures(rows: List<CaptureEntity>)

    @Insert
    suspend fun insertDrafts(rows: List<DraftEntity>)

    @Insert
    suspend fun insertDraftQuestions(rows: List<DraftQuestionEntity>)

    @Insert
    suspend fun insertConcepts(rows: List<ConceptEntity>)

    @Insert
    suspend fun insertConceptRevisions(rows: List<ConceptRevisionEntity>)

    @Insert
    suspend fun insertRevisionSources(rows: List<RevisionSourceEntity>)

    @Insert
    suspend fun insertQuestions(rows: List<QuestionEntity>)

    @Insert
    suspend fun insertQuestionRevisions(rows: List<QuestionRevisionEntity>)

    @Insert
    suspend fun insertSchedules(rows: List<QuestionScheduleEntity>)

    @Insert
    suspend fun insertReviewEvents(rows: List<ReviewEventEntity>)

    @Insert
    suspend fun insertSessions(rows: List<ReviewSessionEntity>)

    @Insert
    suspend fun insertSessionQuestions(rows: List<ReviewSessionQuestionEntity>)

    @Insert
    suspend fun insertConceptTags(rows: List<ConceptTagEntity>)

    @Insert
    suspend fun insertSettings(rows: List<SettingEntity>)
}
