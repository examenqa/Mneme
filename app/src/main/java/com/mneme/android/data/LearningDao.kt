package com.mneme.android.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

@Dao
interface LearningDao {
    @Insert
    suspend fun insertSource(row: SourceEntity)

    @Insert
    suspend fun insertCapture(row: CaptureEntity)

    @Insert
    suspend fun insertDraft(row: DraftEntity)

    @Insert
    suspend fun insertDraftQuestions(rows: List<DraftQuestionEntity>)

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun getSource(id: String): SourceEntity?

    @Query("SELECT * FROM captures WHERE id = :id")
    suspend fun getCapture(id: String): CaptureEntity?

    @Query("SELECT * FROM drafts WHERE id = :id")
    suspend fun getDraft(id: String): DraftEntity?

    @Query("""
        SELECT drafts.* FROM drafts INNER JOIN captures ON captures.id = drafts.captureId
        ORDER BY captures.createdAt DESC, drafts.id
    """)
    suspend fun drafts(): List<DraftEntity>

    @Query("SELECT * FROM draft_questions WHERE draftId = :draftId ORDER BY position")
    suspend fun draftQuestions(draftId: String): List<DraftQuestionEntity>

    @Query("UPDATE captures SET originalText = :text WHERE id = :captureId AND originalText IS NULL")
    suspend fun setOriginalText(captureId: String, text: String): Int

    @Update
    suspend fun updateDraft(row: DraftEntity): Int

    @Query("DELETE FROM drafts WHERE id = :id")
    suspend fun deleteDraft(id: String): Int

    @Query("DELETE FROM draft_questions WHERE draftId = :draftId")
    suspend fun deleteDraftQuestions(draftId: String)

    @Query("""
        DELETE FROM captures
        WHERE id = :captureId
          AND NOT EXISTS (SELECT 1 FROM drafts WHERE captureId = :captureId)
          AND NOT EXISTS (SELECT 1 FROM concept_revisions WHERE captureId = :captureId)
    """)
    suspend fun deleteCaptureIfUnreferenced(captureId: String): Int

    @Query("""
        DELETE FROM sources
        WHERE id = :sourceId
          AND NOT EXISTS (SELECT 1 FROM drafts WHERE sourceId = :sourceId)
          AND NOT EXISTS (SELECT 1 FROM revision_sources WHERE sourceId = :sourceId)
    """)
    suspend fun deleteSourceIfUnreferenced(sourceId: String): Int

    @Insert
    suspend fun insertConcept(row: ConceptEntity)

    @Insert
    suspend fun insertConceptRevision(row: ConceptRevisionEntity)

    @Insert
    suspend fun insertRevisionSources(rows: List<RevisionSourceEntity>)

    @Query("SELECT * FROM concepts WHERE id = :id")
    suspend fun getConcept(id: String): ConceptEntity?

    @Query("SELECT * FROM concepts ORDER BY createdAt, id")
    suspend fun concepts(): List<ConceptEntity>

    @Query("SELECT * FROM concept_revisions WHERE id = :id")
    suspend fun getConceptRevision(id: String): ConceptRevisionEntity?

    @Query("""
        SELECT * FROM concept_revisions
        WHERE conceptId = :conceptId
        ORDER BY revisionNumber DESC LIMIT 1
    """)
    suspend fun currentConceptRevision(conceptId: String): ConceptRevisionEntity?

    @Query("SELECT * FROM concept_revisions WHERE conceptId = :conceptId ORDER BY revisionNumber")
    suspend fun conceptRevisions(conceptId: String): List<ConceptRevisionEntity>

    @Query("SELECT * FROM revision_sources WHERE revisionId = :revisionId ORDER BY sourceId")
    suspend fun revisionSources(revisionId: String): List<RevisionSourceEntity>

    @Insert
    suspend fun insertQuestion(row: QuestionEntity)

    @Insert
    suspend fun insertQuestionRevision(row: QuestionRevisionEntity)

    @Insert
    suspend fun insertSchedule(row: QuestionScheduleEntity)

    @Query("SELECT * FROM questions WHERE id = :id")
    suspend fun getQuestion(id: String): QuestionEntity?

    @Query("SELECT * FROM question_revisions WHERE id = :id")
    suspend fun getQuestionRevision(id: String): QuestionRevisionEntity?

    @Query("""
        SELECT * FROM question_revisions
        WHERE questionId = :questionId
        ORDER BY revisionNumber DESC LIMIT 1
    """)
    suspend fun currentQuestionRevision(questionId: String): QuestionRevisionEntity?

    @Query("SELECT * FROM question_revisions WHERE questionId = :questionId ORDER BY revisionNumber")
    suspend fun questionRevisions(questionId: String): List<QuestionRevisionEntity>

    @Query("SELECT * FROM questions WHERE conceptId = :conceptId ORDER BY createdAt, id")
    suspend fun conceptQuestions(conceptId: String): List<QuestionEntity>

    @Query("SELECT * FROM question_schedules WHERE questionId = :id")
    suspend fun getSchedule(id: String): QuestionScheduleEntity?

    @Update
    suspend fun updateQuestion(row: QuestionEntity): Int

    @Update
    suspend fun updateSchedule(row: QuestionScheduleEntity): Int

    @Insert
    suspend fun insertReviewEvent(row: ReviewEventEntity)

    @Query("SELECT * FROM review_events WHERE id = :id")
    suspend fun getReviewEvent(id: String): ReviewEventEntity?

    @Query("SELECT * FROM review_events WHERE questionId = :questionId ORDER BY reviewedAt, id")
    suspend fun reviewEvents(questionId: String): List<ReviewEventEntity>

    @Insert
    suspend fun insertSession(row: ReviewSessionEntity)

    @Insert
    suspend fun insertReviewSessionQuestions(rows: List<ReviewSessionQuestionEntity>)

    @Query("SELECT * FROM review_sessions WHERE id = :id")
    suspend fun getSession(id: String): ReviewSessionEntity?

    @Query("SELECT * FROM review_sessions ORDER BY id")
    suspend fun sessions(): List<ReviewSessionEntity>

    @Query("SELECT * FROM review_session_questions WHERE sessionId = :sessionId ORDER BY position")
    suspend fun sessionQuestions(sessionId: String): List<ReviewSessionQuestionEntity>

    @Update
    suspend fun updateSession(row: ReviewSessionEntity): Int

    @Insert
    suspend fun insertSetting(row: SettingEntity)

    @Query("SELECT * FROM settings WHERE `key` = :key")
    suspend fun getSetting(key: String): SettingEntity?

    @Update
    suspend fun updateSetting(row: SettingEntity): Int
}
