package com.mneme.android.data

import androidx.room.withTransaction

data class DraftSnapshot(
    val draft: DraftEntity,
    val capture: CaptureEntity,
    val source: SourceEntity?,
    val questions: List<DraftQuestionEntity>,
)

data class ConceptRevisionSnapshot(
    val revision: ConceptRevisionEntity,
    val capture: CaptureEntity,
    val sources: List<SourceEntity>,
)

data class QuestionSnapshot(
    val question: QuestionEntity,
    val revision: QuestionRevisionEntity,
    val schedule: QuestionScheduleEntity,
)

data class SessionSnapshot(
    val session: ReviewSessionEntity,
    val questionIds: List<String>,
)

class LearningRepository(private val database: MnemeDatabase) {
    private val dao = database.learningDao()

    suspend fun drafts(): List<DraftEntity> = dao.drafts()

    suspend fun loadDraft(id: String): DraftSnapshot? = database.withTransaction {
        val draft = dao.getDraft(id) ?: return@withTransaction null
        DraftSnapshot(
            draft,
            checkNotNull(dao.getCapture(draft.captureId)),
            draft.sourceId?.let { checkNotNull(dao.getSource(it)) },
            dao.draftQuestions(id),
        )
    }

    suspend fun concepts(): List<ConceptEntity> = dao.concepts()

    suspend fun loadConceptRevision(id: String): ConceptRevisionSnapshot? = database.withTransaction {
        dao.getConceptRevision(id)?.let { loadRevision(it) }
    }

    suspend fun loadCurrentConceptRevision(conceptId: String): ConceptRevisionSnapshot? =
        database.withTransaction { dao.currentConceptRevision(conceptId)?.let { loadRevision(it) } }

    suspend fun conceptRevisions(conceptId: String): List<ConceptRevisionEntity> = dao.conceptRevisions(conceptId)

    suspend fun conceptQuestions(conceptId: String): List<QuestionEntity> = dao.conceptQuestions(conceptId)

    suspend fun eligibleQuestionIds(): List<String> = dao.eligibleQuestionIds()

    suspend fun loadQuestion(id: String): QuestionSnapshot? = database.withTransaction {
        dao.getQuestion(id)?.let { loadQuestion(it) }
    }

    suspend fun questionRevisions(questionId: String): List<QuestionRevisionEntity> = dao.questionRevisions(questionId)

    suspend fun reviewHistory(questionId: String): List<ReviewEventEntity> = dao.reviewEvents(questionId)

    suspend fun sessions(): List<ReviewSessionEntity> = dao.sessions()

    suspend fun loadSession(id: String): SessionSnapshot? = database.withTransaction {
        val session = dao.getSession(id) ?: return@withTransaction null
        SessionSnapshot(session, dao.sessionQuestions(id).map(ReviewSessionQuestionEntity::questionId))
    }

    suspend fun loadSetting(key: String): SettingEntity? = dao.getSetting(key)

    suspend fun createDraft(capture: CaptureEntity, draft: DraftEntity, source: SourceEntity? = null) {
        require(draft.version == 0L && draft.captureId == capture.id && draft.sourceId == source?.id)
        require(capture.kind == "typed" || capture.kind == "speech")
        require(capture.kind == "speech" || !capture.originalText.isNullOrBlank())
        database.withTransaction {
            source?.let { storeSource(it) }
            dao.insertCapture(capture)
            dao.insertDraft(draft)
        }
    }

    suspend fun saveFinalTranscript(captureId: String, text: String): WriteResult =
        database.withTransaction {
            require(text.isNotBlank())
            val capture = dao.getCapture(captureId) ?: return@withTransaction WriteResult.STALE
            require(capture.kind == "speech")
            if (capture.originalText == text) return@withTransaction WriteResult.ALREADY_APPLIED
            if (dao.setOriginalText(captureId, text) == 0) return@withTransaction WriteResult.STALE
            WriteResult.APPLIED
        }

    suspend fun saveDraft(
        draft: DraftEntity,
        expectedVersion: Long,
        questions: List<DraftQuestionEntity>,
    ): WriteResult = database.withTransaction {
        val current = dao.getDraft(draft.id) ?: return@withTransaction WriteResult.STALE
        if (current.version != expectedVersion) return@withTransaction WriteResult.STALE
        require(draft.captureId == current.captureId && draft.sourceId == current.sourceId)
        require(questions.all { it.draftId == draft.id && it.position >= 0 })
        check(dao.updateDraft(draft.copy(version = expectedVersion + 1)) == 1)
        dao.deleteDraftQuestions(draft.id)
        dao.insertDraftQuestions(questions)
        WriteResult.APPLIED
    }

    suspend fun setDraftSource(draftId: String, expectedVersion: Long, source: SourceEntity?): WriteResult =
        database.withTransaction {
            val draft = dao.getDraft(draftId) ?: return@withTransaction WriteResult.STALE
            if (draft.version != expectedVersion) return@withTransaction WriteResult.STALE
            source?.let { storeSource(it) }
            if (draft.sourceId == source?.id) return@withTransaction WriteResult.ALREADY_APPLIED
            check(dao.updateDraft(draft.copy(sourceId = source?.id, version = expectedVersion + 1)) == 1)
            draft.sourceId?.let { dao.deleteSourceIfUnreferenced(it) }
            WriteResult.APPLIED
        }

    suspend fun discardDraft(draftId: String, expectedVersion: Long): WriteResult =
        database.withTransaction {
            val draft = dao.getDraft(draftId) ?: return@withTransaction WriteResult.STALE
            if (draft.version != expectedVersion) return@withTransaction WriteResult.STALE
            check(dao.deleteDraft(draft.id) == 1)
            dao.deleteCaptureIfUnreferenced(draft.captureId)
            draft.sourceId?.let { dao.deleteSourceIfUnreferenced(it) }
            WriteResult.APPLIED
        }

    // A consumed draft makes a repeated approval stale. The stable revision ID identifies
    // a committed approval when the caller needs to check an interrupted response.
    suspend fun approveDraft(approval: DraftApproval): WriteResult = database.withTransaction {
        val draft = dao.getDraft(approval.draftId) ?: return@withTransaction WriteResult.STALE
        if (draft.version != approval.expectedDraftVersion) return@withTransaction WriteResult.STALE
        val current = dao.currentConceptRevision(approval.conceptId)
        if (current?.id != approval.expectedConceptRevisionId) return@withTransaction WriteResult.STALE
        require(approval.title.isNotBlank() && approval.body.isNotBlank())

        if (current == null) dao.insertConcept(ConceptEntity(approval.conceptId, approval.approvedAt))
        val revision = ConceptRevisionEntity(
            id = approval.revisionId,
            conceptId = approval.conceptId,
            revisionNumber = (current?.revisionNumber ?: 0) + 1,
            captureId = draft.captureId,
            title = approval.title,
            body = approval.body,
            createdAt = approval.approvedAt,
        )
        dao.insertConceptRevision(revision)
        val sourceIds = current?.let { dao.revisionSources(it.id).map(RevisionSourceEntity::sourceId) }.orEmpty()
        dao.insertRevisionSources((sourceIds + listOfNotNull(draft.sourceId)).distinct().map {
            RevisionSourceEntity(revision.id, it)
        })

        val editedQuestions = mutableSetOf<String>()
        for (change in approval.questionChanges) {
            when (change) {
                is QuestionChange.NewQuestion -> {
                    require(editedQuestions.add(change.id))
                    insertQuestion(revision, change)
                }
                is QuestionChange.EditWording -> {
                    require(editedQuestions.add(change.questionId))
                    editQuestionWording(revision, change)
                }
                is QuestionChange.ReplaceTarget -> {
                    require(editedQuestions.add(change.originalQuestionId))
                    require(editedQuestions.add(change.newQuestion.id))
                    val original = activeQuestion(revision.conceptId, change.originalQuestionId)
                    insertQuestion(revision, change.newQuestion)
                    if (change.retireOriginal) check(dao.updateQuestion(original.copy(retired = true)) == 1)
                }
            }
        }
        check(dao.deleteDraft(draft.id) == 1)
        WriteResult.APPLIED
    }

    suspend fun recordReview(review: ReviewWrite): WriteResult = database.withTransaction {
        require(review.expectedScheduleVersion >= 0 && review.policyVersion > 0)
        require(review.schedule.intervalStep >= 0)
        require(review.schedule.lastSuccessfulGapDays?.let { it > 0 } != false)
        val event = review.toEvent()
        val prior = dao.getReviewEvent(event.id)
        if (prior != null) {
            require(prior == event) { "Review event ID already identifies a different write" }
            return@withTransaction WriteResult.ALREADY_APPLIED
        }

        if (!dao.isReviewEligible(review.questionId)) return@withTransaction WriteResult.STALE
        val currentRevision = dao.currentQuestionRevision(review.questionId)
        val schedule = dao.getSchedule(review.questionId)
        if (currentRevision?.id != review.expectedQuestionRevisionId ||
            schedule?.version != review.expectedScheduleVersion
        ) {
            return@withTransaction WriteResult.STALE
        }

        val advance = review.session
        val nextSession = if (advance == null) {
            null
        } else {
            val session = dao.getSession(advance.sessionId) ?: return@withTransaction WriteResult.STALE
            if (session.version != advance.expectedVersion ||
                dao.sessionQuestions(session.id).getOrNull(session.cursor)?.questionId != review.questionId
            ) {
                return@withTransaction WriteResult.STALE
            }
            require(advance.nextCursor == session.cursor + 1)
            session.copy(cursor = advance.nextCursor, version = session.version + 1)
        }

        dao.insertReviewEvent(event)
        val nextSchedule = schedule.copy(
            dueEpochDay = event.dueEpochDay,
            intervalStep = event.intervalStep,
            lastSuccessfulGapDays = event.lastSuccessfulGapDays,
            retryAtEpochMillis = event.retryAtEpochMillis,
            version = event.scheduleVersion,
        )
        check(dao.updateSchedule(nextSchedule) == 1)
        nextSession?.let { check(dao.updateSession(it) == 1) }
        WriteResult.APPLIED
    }

    suspend fun startSession(id: String, questionIds: List<String>) {
        require(questionIds.isNotEmpty())
        database.withTransaction {
            require(questionIds.toSet().all { dao.isReviewEligible(it) }) {
                "The session includes a question that is unavailable for review."
            }
            dao.insertSession(ReviewSessionEntity(id))
            dao.insertReviewSessionQuestions(questionIds.mapIndexed { index, questionId ->
                ReviewSessionQuestionEntity(id, index, questionId)
            })
        }
    }

    suspend fun saveSessionCursor(id: String, expectedVersion: Long, cursor: Int): WriteResult =
        database.withTransaction {
            val session = dao.getSession(id) ?: return@withTransaction WriteResult.STALE
            if (session.version != expectedVersion) return@withTransaction WriteResult.STALE
            require(cursor in 0..dao.sessionQuestions(id).size)
            check(dao.updateSession(session.copy(cursor = cursor, version = expectedVersion + 1)) == 1)
            WriteResult.APPLIED
        }

    suspend fun saveSetting(key: String, value: String, expectedVersion: Long? = null): WriteResult =
        database.withTransaction {
            require(key.isNotBlank())
            val current = dao.getSetting(key)
            if (current?.version != expectedVersion) return@withTransaction WriteResult.STALE
            if (current == null) {
                dao.insertSetting(SettingEntity(key, value))
            } else {
                check(dao.updateSetting(current.copy(value = value, version = current.version + 1)) == 1)
            }
            WriteResult.APPLIED
        }

    internal suspend fun loadRevision(revision: ConceptRevisionEntity) = ConceptRevisionSnapshot(
        revision,
        checkNotNull(dao.getCapture(revision.captureId)),
        dao.revisionSources(revision.id).map { checkNotNull(dao.getSource(it.sourceId)) },
    )

    internal suspend fun loadQuestion(question: QuestionEntity) = QuestionSnapshot(
        question,
        checkNotNull(dao.currentQuestionRevision(question.id)),
        checkNotNull(dao.getSchedule(question.id)),
    )

    internal suspend fun editQuestionWording(
        revision: ConceptRevisionEntity,
        change: QuestionChange.EditWording,
    ) {
        activeQuestion(revision.conceptId, change.questionId)
        val prior = checkNotNull(dao.currentQuestionRevision(change.questionId))
        require(change.prompt.isNotBlank() && change.answer.isNotBlank()) {
            "Enter both the question and its answer."
        }
        require(isValidLearningText(change.prompt, MAX_LEARNING_TITLE_LENGTH) &&
            isValidLearningText(change.answer, MAX_LEARNING_ANSWER_LENGTH)) {
            "The question or answer is too long or contains an unsupported character."
        }
        dao.insertQuestionRevision(
            QuestionRevisionEntity(
                change.revisionId, change.questionId, prior.revisionNumber + 1,
                revision.id, change.prompt, change.answer, revision.createdAt,
            ),
        )
    }

    private suspend fun storeSource(source: SourceEntity) {
        val current = dao.getSource(source.id)
        if (current == null) dao.insertSource(source)
        else require(current == source) { "Source ID already identifies a different source" }
    }

    private suspend fun activeQuestion(conceptId: String, questionId: String): QuestionEntity {
        val question = dao.getQuestion(questionId)
        require(question != null && question.conceptId == conceptId && !question.retired)
        return question
    }

    private suspend fun insertQuestion(revision: ConceptRevisionEntity, question: QuestionChange.NewQuestion) {
        require(question.prompt.isNotBlank() && question.answer.isNotBlank())
        dao.insertQuestion(QuestionEntity(question.id, revision.conceptId, revision.createdAt))
        dao.insertQuestionRevision(
            QuestionRevisionEntity(
                question.revisionId, question.id, 1, revision.id,
                question.prompt, question.answer, revision.createdAt,
            ),
        )
        dao.insertSchedule(QuestionScheduleEntity(question.id, question.initialDueEpochDay, 0, null, null))
    }

    private fun ReviewWrite.toEvent() = ReviewEventEntity(
        id = id,
        questionId = questionId,
        questionRevisionId = expectedQuestionRevisionId,
        rating = rating.name,
        hinted = hinted,
        reviewedAt = reviewedAt,
        policyVersion = policyVersion,
        dueEpochDay = schedule.dueEpochDay,
        intervalStep = schedule.intervalStep,
        lastSuccessfulGapDays = schedule.lastSuccessfulGapDays,
        retryAtEpochMillis = schedule.retryAtEpochMillis,
        scheduleVersion = expectedScheduleVersion + 1,
        sessionId = session?.sessionId,
        sessionCursor = session?.nextCursor,
        sessionVersion = session?.expectedVersion?.plus(1),
    )
}
