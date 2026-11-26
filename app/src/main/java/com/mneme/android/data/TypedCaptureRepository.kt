package com.mneme.android.data

import androidx.room.withTransaction
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

internal const val MAX_CAPTURE_QUESTIONS = 100

internal data class CaptureQuestion(val prompt: String = "", val answer: String = "")

internal data class CaptureForm(
    val explanation: String = "",
    val sourceTitle: String = "",
    val sourceLink: String = "",
    val sourceLocator: String = "",
    val noteTitle: String? = null,
    val noteBody: String? = null,
    val questions: List<CaptureQuestion> = emptyList(),
)

internal data class SavedCaptureDraft(
    val id: String,
    val version: Long,
    val form: CaptureForm,
    val originalExplanation: String?,
    val isSpeech: Boolean = false,
    val previewReady: Boolean = originalExplanation != null,
)

internal data class CaptureDraftSummary(
    val id: String,
    val label: String,
    val previewReady: Boolean,
    val speechIncomplete: Boolean = false,
)

internal enum class CaptureValidationProblem {
    EXPLANATION_REQUIRED,
    TITLE_REQUIRED,
    NOTE_REQUIRED,
    INCOMPLETE_QUESTION,
    LIMITS,
}

internal class CaptureValidationException(val problem: CaptureValidationProblem) : IllegalArgumentException()

internal interface TypedCaptureStore {
    suspend fun listDrafts(): List<CaptureDraftSummary>
    suspend fun loadDraft(id: String): SavedCaptureDraft?
    suspend fun save(id: String, expectedVersion: Long?, form: CaptureForm): SavedCaptureDraft?
    suspend fun saveSpeech(id: String, expectedVersion: Long?, text: String, final: Boolean): SavedCaptureDraft?
    suspend fun preparePreview(id: String, expectedVersion: Long): SavedCaptureDraft?
    suspend fun approve(id: String, expectedVersion: Long): String?
    suspend fun discard(id: String, expectedVersion: Long): WriteResult
}

internal class TypedCaptureRepository(
    private val database: MnemeDatabase,
    private val clock: Clock = Clock.systemDefaultZone(),
) : TypedCaptureStore {
    private val dao = database.learningDao()
    private val learning = LearningRepository(database)

    override suspend fun listDrafts(): List<CaptureDraftSummary> =
        dao.captureDraftRows().map { draft ->
            val label = draft.proposalTitle?.takeUnless(String::isBlank) ?: draft.text
            CaptureDraftSummary(
                draft.id,
                label.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(),
                draft.previewReady,
                draft.speechIncomplete,
            )
        }

    override suspend fun loadDraft(id: String): SavedCaptureDraft? = learning.loadDraft(id)?.toSavedDraft()

    override suspend fun save(id: String, expectedVersion: Long?, form: CaptureForm): SavedCaptureDraft? =
        database.withTransaction {
            if (expectedVersion == null) {
                val captureId = captureId(id)
                if (!canCreate(id, captureId)) return@withTransaction null
                validate(form)
                requireExplanation(form.explanation)
                require(!form.hasProposal)
                val source = form.source(UUID.randomUUID().toString())
                val capture = CaptureEntity(captureId, "typed", form.explanation, clock.millis())
                // Keep a valid typed record in backups. This value is provisional until the first preview.
                learning.createDraft(capture, DraftEntity(id, captureId, source?.id, form.explanation), source)
                return@withTransaction checkNotNull(loadDraft(id))
            }

            val current = learning.loadDraft(id) ?: return@withTransaction null
            if (current.draft.version != expectedVersion) return@withTransaction null
            val ready = current.previewReady
            val edit = if (ready) {
                form.copy(
                    explanation = current.draft.text,
                    noteTitle = form.noteTitle.orEmpty(),
                    noteBody = form.noteBody.orEmpty(),
                )
            } else {
                require(!form.hasProposal)
                form
            }
            validate(edit)

            val wantedSource = edit.source(current.source?.id.orEmpty())
            val draft = if (wantedSource == current.source) {
                current.draft
            } else {
                val source = wantedSource?.copy(id = UUID.randomUUID().toString())
                check(learning.setDraftSource(id, expectedVersion, source) == WriteResult.APPLIED)
                current.draft.copy(sourceId = source?.id, version = expectedVersion + 1)
            }
            val updated = draft.copy(text = edit.explanation, proposalTitle = edit.noteTitle, proposalBody = edit.noteBody)
            val questions = edit.questions.mapIndexed { index, question ->
                DraftQuestionEntity(id, index, question.prompt, question.answer)
            }
            if (updated != draft || questions != current.questions) {
                check(learning.saveDraft(updated, draft.version, questions) == WriteResult.APPLIED)
            }
            checkNotNull(loadDraft(id))
        }

    override suspend fun saveSpeech(
        id: String,
        expectedVersion: Long?,
        text: String,
        final: Boolean,
    ): SavedCaptureDraft? = database.withTransaction {
        if (text.isBlank()) return@withTransaction null
        if (!isValidLearningText(text, MAX_LEARNING_TEXT_LENGTH)) invalid(CaptureValidationProblem.LIMITS)

        val captureId = captureId(id)
        if (expectedVersion == null) {
            if (!canCreate(id, captureId)) return@withTransaction null
            val capture = CaptureEntity(captureId, "speech", text.takeIf { final }, clock.millis())
            learning.createDraft(capture, DraftEntity(id, captureId, null, text))
        } else {
            val current = learning.loadDraft(id) ?: return@withTransaction null
            val draft = current.draft
            if (draft.version != expectedVersion || draft.captureId != captureId ||
                current.capture.kind != "speech" || current.capture.originalText != null || current.previewReady ||
                dao.getConcept(conceptId(id)) != null
            ) {
                return@withTransaction null
            }
            if (final && learning.saveFinalTranscript(captureId, text) != WriteResult.APPLIED) {
                return@withTransaction null
            }
            if (final || text != draft.text) {
                check(learning.saveDraft(draft.copy(text = text), expectedVersion, emptyList()) == WriteResult.APPLIED)
            }
        }
        checkNotNull(loadDraft(id))
    }

    override suspend fun preparePreview(id: String, expectedVersion: Long): SavedCaptureDraft? =
        database.withTransaction {
            val current = learning.loadDraft(id) ?: return@withTransaction null
            val draft = current.draft
            if (draft.version != expectedVersion) return@withTransaction null
            if (current.previewReady) return@withTransaction current.toSavedDraft()
            requireExplanation(draft.text)
            if (current.capture.kind == "typed") {
                // Old or imported typed drafts can already have a preserved original.
                val original = if (current.capture.id == captureId(id)) {
                    draft.text
                } else {
                    checkNotNull(current.capture.originalText)
                }
                check(dao.freezeTypedOriginal(id, expectedVersion, original) == 1)
            }
            val proposal = draft.copy(proposalTitle = "", proposalBody = draft.text)
            check(learning.saveDraft(proposal, expectedVersion, emptyList()) == WriteResult.APPLIED)
            checkNotNull(loadDraft(id))
        }

    override suspend fun approve(id: String, expectedVersion: Long): String? = database.withTransaction {
        val conceptId = conceptId(id)
        val revisionId = stableId("revision", id)
        val current = learning.loadDraft(id)
        if (current == null) {
            // Retry after a committed approval whose result never reached the screen.
            val revision = dao.getConceptRevision(revisionId)
            return@withTransaction conceptId.takeIf {
                revision != null && revision.conceptId == it && revision.revisionNumber == 1L
            }
        }
        if (current.draft.version != expectedVersion || dao.getConcept(conceptId) != null) return@withTransaction null
        val form = current.toSavedDraft().form
        if (!current.previewReady) return@withTransaction null
        validate(form)
        val title = form.noteTitle.orEmpty()
        val body = form.noteBody.orEmpty()
        if (title.isBlank()) invalid(CaptureValidationProblem.TITLE_REQUIRED)
        if (body.isBlank()) invalid(CaptureValidationProblem.NOTE_REQUIRED)
        if (form.questions.any { it.prompt.isBlank() || it.answer.isBlank() }) {
            invalid(CaptureValidationProblem.INCOMPLETE_QUESTION)
        }
        val now = clock.instant()
        val initialDay = now.atZone(clock.zone).toLocalDate().toEpochDay()
        val approval = DraftApproval(
            draftId = id,
            expectedDraftVersion = expectedVersion,
            conceptId = conceptId,
            expectedConceptRevisionId = null,
            revisionId = revisionId,
            title = title,
            body = body,
            approvedAt = now.toEpochMilli(),
            questionChanges = form.questions.mapIndexed { index, question ->
                QuestionChange.NewQuestion(
                    stableId("question-$index", id),
                    stableId("question-revision-$index", id),
                    question.prompt,
                    question.answer,
                    initialDay,
                )
            },
        )
        if (learning.approveDraft(approval) == WriteResult.APPLIED) conceptId else null
    }

    override suspend fun discard(id: String, expectedVersion: Long): WriteResult =
        learning.discardDraft(id, expectedVersion)

    private suspend fun canCreate(id: String, captureId: String): Boolean =
        dao.getDraft(id) == null && dao.getCapture(captureId) == null && dao.getConcept(conceptId(id)) == null

    private val DraftEntity.hasProposal: Boolean
        get() = proposalTitle != null || proposalBody != null

    private val DraftSnapshot.previewReady: Boolean
        get() = draft.hasProposal || questions.isNotEmpty()

    private val CaptureForm.hasProposal: Boolean
        get() = noteTitle != null || noteBody != null || questions.isNotEmpty()

    private fun DraftSnapshot.toSavedDraft() = SavedCaptureDraft(
        id = draft.id,
        version = draft.version,
        form = CaptureForm(
            explanation = draft.text,
            sourceTitle = source?.title.orEmpty(),
            sourceLink = source?.link.orEmpty(),
            sourceLocator = source?.locator.orEmpty(),
            noteTitle = draft.proposalTitle,
            noteBody = draft.proposalBody,
            questions = questions.map { CaptureQuestion(it.prompt, it.answer) },
        ),
        originalExplanation = capture.originalText.takeIf { previewReady || capture.kind == "speech" },
        isSpeech = capture.kind == "speech",
        previewReady = previewReady,
    )

    private fun CaptureForm.source(id: String): SourceEntity? =
        SourceEntity(
            id,
            sourceTitle.takeUnless(String::isBlank),
            sourceLink.takeUnless(String::isBlank),
            sourceLocator.takeUnless(String::isBlank),
        ).takeIf { it.title != null || it.link != null || it.locator != null }

    private fun validate(form: CaptureForm) {
        val fields = listOfNotNull(form.sourceTitle, form.sourceLink, form.sourceLocator, form.noteTitle)
        if (!isValidLearningText(form.explanation, MAX_LEARNING_TEXT_LENGTH) ||
            !isValidLearningText(form.noteBody.orEmpty(), MAX_LEARNING_TEXT_LENGTH) ||
            fields.any { !isValidLearningText(it, MAX_LEARNING_TITLE_LENGTH) } ||
            form.questions.size > MAX_CAPTURE_QUESTIONS ||
            form.questions.any {
                !isValidLearningText(it.prompt, MAX_LEARNING_TITLE_LENGTH) ||
                    !isValidLearningText(it.answer, MAX_LEARNING_ANSWER_LENGTH)
            }
        ) {
            invalid(CaptureValidationProblem.LIMITS)
        }
    }

    private fun requireExplanation(text: String) {
        if (text.isBlank()) invalid(CaptureValidationProblem.EXPLANATION_REQUIRED)
    }

    private fun invalid(problem: CaptureValidationProblem): Nothing = throw CaptureValidationException(problem)

    private fun captureId(draftId: String): String = stableId("capture", draftId)

    private fun conceptId(draftId: String): String = stableId("concept", draftId)

    private fun stableId(kind: String, draftId: String): String =
        UUID.nameUUIDFromBytes("mneme:typed-capture:$kind:$draftId".encodeToByteArray()).toString()
}
