package com.mneme.android.data

private const val INVALID_FIELD = "This backup contains an invalid field."
private const val INCONSISTENT_RECORDS = "This backup contains inconsistent learning records."
private const val DUPLICATE_RECORDS = "This backup contains duplicate record identifiers."
private const val BROKEN_REFERENCE = "This backup refers to a missing or unrelated learning record."
private const val MAX_VERSION_COUNTER = 1_000_000_000L
private const val MAX_TIMESTAMP = 253_402_300_799_999L
private val dueDays = -719_162L..2_932_896L
private val stableId = Regex("[a-zA-Z0-9][a-zA-Z0-9._:\\-]{0,127}")
private val ratings = ReviewRating.entries.map(ReviewRating::name).toSet()

internal fun validateBackup(snapshot: BackupSnapshot, portableSettingKeys: Set<String>) {
    requireBackup(snapshot.formatVersion == BACKUP_VERSION, UNSUPPORTED_BACKUP)
    val recordCount = listOf(
        snapshot.sources, snapshot.captures, snapshot.drafts, snapshot.draftQuestions, snapshot.concepts,
        snapshot.conceptRevisions, snapshot.revisionSources, snapshot.questions, snapshot.questionRevisions,
        snapshot.schedules, snapshot.reviewEvents, snapshot.sessions, snapshot.sessionQuestions, snapshot.conceptTags,
        snapshot.settings,
    ).sumOf { it.size.toLong() }
    requireBackup(recordCount <= BACKUP_RECORD_LIMIT, TOO_MANY_RECORDS)
    validateCapturesAndDrafts(snapshot)
    validateLibrary(snapshot)
    validateReviewState(snapshot)
    snapshot.settings.uniqueBy(SettingEntity::key)
    for (setting in snapshot.settings) {
        requireBackup(setting.key in portableSettingKeys, "This backup contains a setting that cannot be imported.")
        val size = setting.value.toIntOrNull()
        requireBackup(size != null && size in 1..30 && setting.value == size.toString(), INVALID_FIELD)
        validateCounter(setting.version)
    }
}

private fun validateCapturesAndDrafts(snapshot: BackupSnapshot) {
    val sources = snapshot.sources.ids(SourceEntity::id)
    val captures = snapshot.captures.ids(CaptureEntity::id)
    val drafts = snapshot.drafts.ids(DraftEntity::id)
    for (source in snapshot.sources) {
        validateText(source.title, MAX_LEARNING_TITLE_LENGTH)
        validateText(source.link, MAX_LEARNING_TITLE_LENGTH)
        validateText(source.locator, MAX_LEARNING_TITLE_LENGTH)
    }
    for (capture in snapshot.captures) {
        requireBackup(capture.kind == "typed" || capture.kind == "speech", INVALID_FIELD)
        validateText(capture.originalText, required = capture.kind == "typed" || capture.originalText != null)
        validateTimestamp(capture.createdAt)
    }
    snapshot.drafts.uniqueBy(DraftEntity::captureId)
    for (draft in snapshot.drafts) {
        requireBackup(draft.captureId in captures && (draft.sourceId == null || draft.sourceId in sources), BROKEN_REFERENCE)
        validateText(draft.text)
        validateText(draft.proposalTitle, MAX_LEARNING_TITLE_LENGTH)
        validateText(draft.proposalBody)
        validateCounter(draft.version)
    }
    snapshot.draftQuestions.uniqueBy { it.draftId to it.position }
    for ((draftId, questions) in snapshot.draftQuestions.groupBy(DraftQuestionEntity::draftId)) {
        requireBackup(draftId in drafts, BROKEN_REFERENCE)
        requireBackup(questions.size <= 100, INVALID_FIELD)
        for (question in questions) {
            requireBackup(question.position in 0 until BACKUP_RECORD_LIMIT, INVALID_FIELD)
            validateText(question.prompt, MAX_LEARNING_TITLE_LENGTH)
            validateText(question.answer, MAX_LEARNING_ANSWER_LENGTH)
        }
    }
}

private fun validateLibrary(snapshot: BackupSnapshot) {
    val captures = snapshot.captures.mapTo(HashSet(), CaptureEntity::id)
    val sources = snapshot.sources.mapTo(HashSet(), SourceEntity::id)
    val concepts = snapshot.concepts.ids(ConceptEntity::id)
    val conceptRevisions = snapshot.conceptRevisions.ids(ConceptRevisionEntity::id)
    val questions = snapshot.questions.ids(QuestionEntity::id)
    snapshot.questionRevisions.ids(QuestionRevisionEntity::id)

    for (concept in snapshot.concepts) {
        validateTimestamp(concept.createdAt)
        validateCounter(concept.libraryVersion)
    }
    for (revision in snapshot.conceptRevisions) {
        requireBackup(revision.conceptId in concepts && revision.captureId in captures, BROKEN_REFERENCE)
        validateText(revision.title, MAX_LEARNING_TITLE_LENGTH, required = true)
        validateText(revision.body, required = true)
        validateTimestamp(revision.createdAt)
    }
    validateRevisions(concepts.keys, snapshot.conceptRevisions, ConceptRevisionEntity::conceptId, ConceptRevisionEntity::revisionNumber)
    snapshot.revisionSources.uniqueBy { it.revisionId to it.sourceId }
    for (link in snapshot.revisionSources) {
        requireBackup(link.revisionId in conceptRevisions && link.sourceId in sources, BROKEN_REFERENCE)
    }
    snapshot.conceptTags.uniqueBy { it.conceptId to it.name }
    for ((conceptId, tags) in snapshot.conceptTags.groupBy(ConceptTagEntity::conceptId)) {
        requireBackup(conceptId in concepts, BROKEN_REFERENCE)
        val names = tags.map(ConceptTagEntity::name)
        val normalized = try {
            normalizedLibraryTags(names)
        } catch (_: IllegalArgumentException) {
            throw BackupFormatException(INVALID_FIELD)
        }
        requireBackup(names.sorted() == normalized, INVALID_FIELD)
    }
    for (question in snapshot.questions) {
        requireBackup(question.conceptId in concepts, BROKEN_REFERENCE)
        validateTimestamp(question.createdAt)
    }
    for (revision in snapshot.questionRevisions) {
        val question = questions[revision.questionId] ?: throw BackupFormatException(BROKEN_REFERENCE)
        requireBackup(conceptRevisions[revision.conceptRevisionId]?.conceptId == question.conceptId, BROKEN_REFERENCE)
        validateText(revision.prompt, MAX_LEARNING_TITLE_LENGTH, required = true)
        validateText(revision.answer, MAX_LEARNING_ANSWER_LENGTH, required = true)
        validateTimestamp(revision.createdAt)
    }
    validateRevisions(questions.keys, snapshot.questionRevisions, QuestionRevisionEntity::questionId, QuestionRevisionEntity::revisionNumber)
}

private fun validateReviewState(snapshot: BackupSnapshot) {
    val questionIds = snapshot.questions.mapTo(HashSet(), QuestionEntity::id)
    val revisions = snapshot.questionRevisions.associateBy(QuestionRevisionEntity::id)
    val schedules = snapshot.schedules.uniqueBy(QuestionScheduleEntity::questionId)
    val sessions = snapshot.sessions.ids(ReviewSessionEntity::id)
    requireBackup(schedules.keys == questionIds, INCONSISTENT_RECORDS)
    for (schedule in snapshot.schedules) {
        validateSchedule(schedule.dueEpochDay, schedule.intervalStep, schedule.lastSuccessfulGapDays, schedule.retryAtEpochMillis)
        validateCounter(schedule.version)
    }

    snapshot.sessionQuestions.uniqueBy { it.sessionId to it.position }
    val sessionQuestions = snapshot.sessionQuestions.groupBy(ReviewSessionQuestionEntity::sessionId)
    requireBackup(sessionQuestions.keys == sessions.keys, INCONSISTENT_RECORDS)
    val orderedQueues = sessionQuestions.mapValues { (_, rows) -> rows.sortedBy(ReviewSessionQuestionEntity::position) }
    for (session in snapshot.sessions) {
        val queue = orderedQueues.getValue(session.id)
        requireBackup(session.cursor in 0..queue.size, INVALID_FIELD)
        validateCounter(session.version)
        for ((index, entry) in queue.withIndex()) {
            requireBackup(entry.position == index, INCONSISTENT_RECORDS)
            requireBackup(entry.questionId in questionIds, BROKEN_REFERENCE)
        }
    }

    snapshot.reviewEvents.ids(ReviewEventEntity::id)
    snapshot.reviewEvents.uniqueBy { it.questionId to it.scheduleVersion }
    for (review in snapshot.reviewEvents) {
        val schedule = schedules[review.questionId] ?: throw BackupFormatException(BROKEN_REFERENCE)
        requireBackup(revisions[review.questionRevisionId]?.questionId == review.questionId, BROKEN_REFERENCE)
        requireBackup(review.rating in ratings && review.policyVersion > 0, INVALID_FIELD)
        validateTimestamp(review.reviewedAt)
        validateSchedule(review.dueEpochDay, review.intervalStep, review.lastSuccessfulGapDays, review.retryAtEpochMillis)
        requireBackup(review.scheduleVersion in 1..schedule.version, INCONSISTENT_RECORDS)
        if (review.scheduleVersion == schedule.version) {
            requireBackup(
                review.dueEpochDay == schedule.dueEpochDay && review.intervalStep == schedule.intervalStep &&
                    review.lastSuccessfulGapDays == schedule.lastSuccessfulGapDays &&
                    review.retryAtEpochMillis == schedule.retryAtEpochMillis,
                INCONSISTENT_RECORDS,
            )
        }

        val sessionId = review.sessionId
        if (sessionId == null) {
            requireBackup(review.sessionCursor == null && review.sessionVersion == null, INVALID_FIELD)
        } else {
            val session = sessions[sessionId] ?: throw BackupFormatException(BROKEN_REFERENCE)
            val queue = orderedQueues.getValue(sessionId)
            val cursor = review.sessionCursor
            val version = review.sessionVersion
            requireBackup(cursor != null && cursor in 1..queue.size && version != null && version in 1..session.version, INVALID_FIELD)
            requireBackup(queue[checkNotNull(cursor) - 1].questionId == review.questionId, BROKEN_REFERENCE)
        }
    }
}

private fun <T> validateRevisions(ids: Set<String>, revisions: List<T>, owner: (T) -> String, number: (T) -> Long) {
    val groups = revisions.groupBy(owner)
    requireBackup(groups.keys == ids, INCONSISTENT_RECORDS)
    for (group in groups.values) {
        requireBackup(group.map(number).sorted().withIndex().all { (index, value) -> value == index + 1L }, INCONSISTENT_RECORDS)
    }
}

private fun validateSchedule(dueDay: Long?, step: Int, gap: Int?, retryTime: Long?) {
    requireBackup(dueDay == null || dueDay in dueDays, INVALID_FIELD)
    requireBackup(step in 0..10_000 && (gap == null || gap in 1..365), INVALID_FIELD)
    retryTime?.let(::validateTimestamp)
}

private fun validateTimestamp(value: Long) = requireBackup(value in 0..MAX_TIMESTAMP, INVALID_FIELD)

private fun validateCounter(value: Long) = requireBackup(value in 0..MAX_VERSION_COUNTER, INVALID_FIELD)

private fun validateText(value: String?, limit: Int = BACKUP_FIELD_LIMIT, required: Boolean = false) {
    requireBackup(!required || !value.isNullOrBlank(), INVALID_FIELD)
    requireBackup(value == null || isValidLearningText(value, limit), INVALID_FIELD)
}

private fun <T : Any> List<T>.ids(id: (T) -> String): Map<String, T> = uniqueBy { value ->
    id(value).also { requireBackup(stableId.matches(it), INVALID_FIELD) }
}

private fun <T : Any, K> List<T>.uniqueBy(key: (T) -> K): Map<K, T> =
    HashMap<K, T>(size).apply {
        for (record in this@uniqueBy) {
            requireBackup(put(key(record), record) == null, DUPLICATE_RECORDS)
        }
    }
