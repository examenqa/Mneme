package com.mneme.android.data

enum class WriteResult { APPLIED, ALREADY_APPLIED, STALE }

data class DraftApproval(
    val draftId: String,
    val expectedDraftVersion: Long,
    val conceptId: String,
    val expectedConceptRevisionId: String?,
    val revisionId: String,
    val title: String,
    val body: String,
    val approvedAt: Long,
    val questionChanges: List<QuestionChange> = emptyList(),
)

sealed interface QuestionChange {
    data class NewQuestion(
        val id: String,
        val revisionId: String,
        val prompt: String,
        val answer: String,
        val initialDueEpochDay: Long?,
    ) : QuestionChange

    data class EditWording(
        val questionId: String,
        val revisionId: String,
        val prompt: String,
        val answer: String,
    ) : QuestionChange

    data class ReplaceTarget(
        val originalQuestionId: String,
        val newQuestion: NewQuestion,
        val retireOriginal: Boolean,
    ) : QuestionChange
}

enum class ReviewRating { AGAIN, HARD, GOOD, EASY }

data class ScheduleUpdate(
    val dueEpochDay: Long?,
    val intervalStep: Int,
    val lastSuccessfulGapDays: Int?,
    val retryAtEpochMillis: Long?,
)

data class SessionAdvance(
    val sessionId: String,
    val expectedVersion: Long,
    val nextCursor: Int,
)

data class ReviewWrite(
    val id: String,
    val questionId: String,
    val expectedQuestionRevisionId: String,
    val expectedScheduleVersion: Long,
    val rating: ReviewRating,
    val hinted: Boolean,
    val reviewedAt: Long,
    val policyVersion: Int,
    val schedule: ScheduleUpdate,
    val session: SessionAdvance? = null,
)
