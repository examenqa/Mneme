package com.mneme.android.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

private const val REVIEW_ELIGIBILITY = """
    FROM questions
    INNER JOIN concepts ON concepts.id = questions.conceptId
    WHERE questions.retired = 0 AND concepts.archived = 0 AND concepts.referenceOnly = 0
"""

data class CaptureDraftRow(
    val id: String,
    val text: String,
    val proposalTitle: String?,
    val previewReady: Boolean,
    val speechIncomplete: Boolean,
)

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

    @Query("""
        SELECT drafts.id, drafts.text, drafts.proposalTitle,
            (drafts.proposalTitle IS NOT NULL OR drafts.proposalBody IS NOT NULL OR EXISTS (
                SELECT 1 FROM draft_questions WHERE draftId = drafts.id
            )) AS previewReady,
            (captures.kind = 'speech' AND captures.originalText IS NULL) AS speechIncomplete
        FROM drafts INNER JOIN captures ON captures.id = drafts.captureId
        ORDER BY captures.createdAt DESC, drafts.id
    """)
    suspend fun captureDraftRows(): List<CaptureDraftRow>

    @Query("SELECT * FROM draft_questions WHERE draftId = :draftId ORDER BY position")
    suspend fun draftQuestions(draftId: String): List<DraftQuestionEntity>

    @Query("""
        UPDATE captures SET originalText = :text
        WHERE id = :captureId AND originalText IS NULL
        AND NOT EXISTS (SELECT 1 FROM concept_revisions WHERE captureId = :captureId)
    """)
    suspend fun setOriginalText(captureId: String, text: String): Int

    @Query("""
        UPDATE captures
        SET originalText = CASE
            WHEN EXISTS (SELECT 1 FROM concept_revisions WHERE captureId = captures.id)
            THEN originalText ELSE :text
        END
        WHERE kind = 'typed' AND id = (
            SELECT captureId FROM drafts WHERE id = :draftId AND version = :expectedVersion
            AND proposalTitle IS NULL AND proposalBody IS NULL
        ) AND NOT EXISTS (SELECT 1 FROM draft_questions WHERE draftId = :draftId)
    """)
    suspend fun freezeTypedOriginal(draftId: String, expectedVersion: Long, text: String): Int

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

    @Update
    suspend fun updateConcept(row: ConceptEntity): Int

    @Query("SELECT * FROM concepts WHERE archived = :archived")
    suspend fun libraryConcepts(archived: Boolean): List<ConceptEntity>

    @Query("""
        SELECT revisions.* FROM concept_revisions AS revisions
        INNER JOIN concepts ON concepts.id = revisions.conceptId
        WHERE concepts.archived = :archived AND revisions.id = (
            SELECT id FROM concept_revisions
            WHERE conceptId = concepts.id ORDER BY revisionNumber DESC LIMIT 1
        )
        ORDER BY revisions.createdAt DESC, revisions.conceptId
    """)
    suspend fun libraryRevisions(archived: Boolean): List<ConceptRevisionEntity>

    @Query("""
        SELECT concept_tags.* FROM concept_tags
        INNER JOIN concepts ON concepts.id = concept_tags.conceptId
        WHERE concepts.archived = :archived ORDER BY concept_tags.name
    """)
    suspend fun libraryTags(archived: Boolean): List<ConceptTagEntity>

    @Query("SELECT * FROM concept_tags WHERE conceptId = :conceptId ORDER BY name")
    suspend fun conceptTags(conceptId: String): List<ConceptTagEntity>

    @Insert
    suspend fun insertConceptTags(tags: List<ConceptTagEntity>)

    @Query("DELETE FROM concept_tags WHERE conceptId = :conceptId")
    suspend fun deleteConceptTags(conceptId: String)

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

    @Query("SELECT questions.id $REVIEW_ELIGIBILITY ORDER BY questions.createdAt, questions.id")
    suspend fun eligibleQuestionIds(): List<String>

    @Query("SELECT EXISTS(SELECT 1 $REVIEW_ELIGIBILITY AND questions.id = :questionId)")
    suspend fun isReviewEligible(questionId: String): Boolean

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
