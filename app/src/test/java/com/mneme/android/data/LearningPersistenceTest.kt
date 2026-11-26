package com.mneme.android.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LearningPersistenceTest {
    private lateinit var context: Context
    private lateinit var database: MnemeDatabase
    private val dao get() = database.learningDao()
    private val repository get() = LearningRepository(database)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = openDatabase()
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(TEST_DATABASE)
    }

    @Test
    fun learningRecordsAndInProgressWorkSurviveReopen() = runBlocking {
        val source = SourceEntity(
            id = "source",
            title = "Local study guide",
            link = "https://example.invalid/study",
            locator = "Chapter two, page 17",
        )
        val spokenCapture = createDraft("spoken", kind = "speech", original = null, source = source)
        assertEquals(
            WriteResult.APPLIED,
            repository.saveFinalTranscript(spokenCapture.captureId, "First final transcript"),
        )
        assertEquals(
            WriteResult.ALREADY_APPLIED,
            repository.saveFinalTranscript(spokenCapture.captureId, "First final transcript"),
        )
        assertEquals(
            WriteResult.STALE,
            repository.saveFinalTranscript(spokenCapture.captureId, "Different final transcript"),
        )
        val approval = approval(
            spokenCapture.id,
            changes = listOf(
                newQuestion(),
                newQuestion(id = "second-question").copy(initialDueEpochDay = 20_790),
            ),
        )
        assertEquals(WriteResult.APPLIED, repository.approveDraft(approval))
        assertNull(dao.getDraft(spokenCapture.id))
        repository.startSession(SESSION, listOf(QUESTION, "second-question"))
        val review = review(session = SessionAdvance(SESSION, expectedVersion = 0, nextCursor = 1))
        assertEquals(WriteResult.APPLIED, repository.recordReview(review))
        assertEquals(WriteResult.APPLIED, repository.saveSetting("session-size", "12"))

        val unfinished = createDraft("unfinished", original = "A typed capture")
        val edited = unfinished.copy(
            text = "Corrected capture",
            proposalTitle = "A suggested title",
            proposalBody = "An edited proposal",
        )
        val proposedQuestion = draftQuestion(unfinished.id)
        assertEquals(
            WriteResult.APPLIED,
            repository.saveDraft(edited, expectedVersion = 0, questions = listOf(proposedQuestion)),
        )

        val approved = checkNotNull(repository.loadCurrentConceptRevision(CONCEPT))
        val firstQuestion = checkNotNull(repository.loadQuestion(QUESTION))
        val secondQuestion = checkNotNull(repository.loadQuestion("second-question"))
        val history = repository.reviewHistory(QUESTION)
        val session = checkNotNull(repository.loadSession(SESSION))
        assertEquals("First final transcript", approved.capture.originalText)
        assertEquals(listOf(source), approved.sources)
        assertEquals(20_786L, firstQuestion.schedule.dueEpochDay)
        assertEquals(20_790L, secondQuestion.schedule.dueEpochDay)
        assertEquals(REVIEW, history.single().id)
        assertEquals(1, session.session.cursor)
        assertEquals(listOf(QUESTION, "second-question"), session.questionIds)

        reopenDatabase()

        assertEquals(approved, repository.loadCurrentConceptRevision(CONCEPT))
        assertEquals(firstQuestion, repository.loadQuestion(QUESTION))
        assertEquals(secondQuestion, repository.loadQuestion("second-question"))
        assertEquals(history, repository.reviewHistory(QUESTION))
        assertEquals(session, repository.loadSession(SESSION))
        assertEquals("12", repository.loadSetting("session-size")?.value)
        val recovered = checkNotNull(repository.loadDraft(unfinished.id))
        assertEquals("A typed capture", recovered.capture.originalText)
        assertEquals(edited.copy(version = 1), recovered.draft)
        assertEquals(listOf(proposedQuestion), recovered.questions)
        assertEquals(listOf(recovered.draft), repository.drafts())
    }

    @Test
    fun failedApprovalLeavesEditedDraftIntactAndRollsBackApprovedRecords() = runBlocking {
        val draft = createDraft("draft")
        val edited = draft.copy(text = "An edited draft")
        val question = draftQuestion(draft.id)
        assertEquals(WriteResult.APPLIED, repository.saveDraft(edited, 0, listOf(question)))
        val saved = checkNotNull(dao.getDraft(draft.id))
        val approval = approval(draft.id, draftVersion = 1)

        execSql(
            """
            CREATE TRIGGER abort_question_insert BEFORE INSERT ON question_revisions
            BEGIN SELECT RAISE(ABORT, 'forced question write failure'); END
            """.trimIndent(),
        )
        val failure = runCatching { repository.approveDraft(approval) }.exceptionOrNull()
        assertTrue("Expected a SQLite constraint failure, got $failure", failure is SQLiteConstraintException)

        reopenDatabase()

        assertEquals(saved, dao.getDraft(draft.id))
        assertEquals(listOf(question), dao.draftQuestions(draft.id))
        assertNull(dao.getConcept(CONCEPT))
        assertNull(dao.getConceptRevision(CONCEPT_REVISION))
        assertNull(dao.getQuestion(QUESTION))
        assertNull(dao.getSchedule(QUESTION))

        execSql("DROP TRIGGER abort_question_insert")
        assertEquals(WriteResult.APPLIED, repository.approveDraft(approval))
        assertEquals(WriteResult.STALE, repository.approveDraft(approval))
        assertEquals(1, dao.conceptRevisions(CONCEPT).size)
        assertEquals(1, dao.conceptQuestions(CONCEPT).size)
        assertNull(dao.getDraft(draft.id))
    }

    @Test
    fun failedScheduleWriteRollsBackReviewAndSessionAdvance() = runBlocking {
        createApprovedConcept()
        repository.startSession(SESSION, listOf(QUESTION))
        val initialSchedule = checkNotNull(dao.getSchedule(QUESTION))
        val initialSession = checkNotNull(dao.getSession(SESSION))
        val review = review(session = SessionAdvance(SESSION, expectedVersion = 0, nextCursor = 1))
        execSql(
            """
            CREATE TRIGGER abort_schedule_update BEFORE UPDATE ON question_schedules
            BEGIN SELECT RAISE(ABORT, 'forced schedule write failure'); END
            """.trimIndent(),
        )

        val failure = runCatching { repository.recordReview(review) }.exceptionOrNull()
        assertTrue("Expected a SQLite constraint failure, got $failure", failure is SQLiteConstraintException)
        assertNull(dao.getReviewEvent(REVIEW))
        assertEquals(initialSchedule, dao.getSchedule(QUESTION))
        assertEquals(initialSession, dao.getSession(SESSION))

        execSql("DROP TRIGGER abort_schedule_update")
        assertEquals(WriteResult.APPLIED, repository.recordReview(review))
        assertEquals(20_786L, dao.getSchedule(QUESTION)?.dueEpochDay)
        assertEquals(1, dao.getSession(SESSION)?.cursor)
    }

    @Test
    fun duplicateReviewRetriesAreIdempotentAndStaleDraftAndScheduleWritesAreRejected() = runBlocking {
        val draft = createDraft("draft")
        assertEquals(WriteResult.APPLIED, repository.saveDraft(draft.copy(text = "First edit"), 0, emptyList()))
        assertEquals(WriteResult.STALE, repository.saveDraft(draft.copy(text = "Stale edit"), 0, emptyList()))
        assertEquals("First edit", dao.getDraft(draft.id)?.text)
        assertEquals(WriteResult.APPLIED, repository.approveDraft(approval(draft.id, draftVersion = 1)))
        val accepted = review()
        assertEquals(WriteResult.APPLIED, repository.recordReview(accepted))
        val savedSchedule = checkNotNull(dao.getSchedule(QUESTION))
        assertEquals(WriteResult.ALREADY_APPLIED, repository.recordReview(accepted))

        val conflicting = runCatching { repository.recordReview(accepted.copy(rating = ReviewRating.HARD)) }
        assertTrue(conflicting.exceptionOrNull() is IllegalArgumentException)
        val stale = accepted.copy(id = "stale-review", schedule = accepted.schedule.copy(dueEpochDay = 20_800))
        assertEquals(WriteResult.STALE, repository.recordReview(stale))
        assertEquals(savedSchedule, dao.getSchedule(QUESTION))
        assertEquals(listOf(REVIEW), dao.reviewEvents(QUESTION).map { it.id })
    }

    @Test
    fun wordingEditsKeepScheduleAndHistoryAndChangedTargetGetsItsOwnSchedule() = runBlocking {
        createApprovedConcept()
        assertEquals(WriteResult.APPLIED, repository.recordReview(review()))
        val original = checkNotNull(dao.currentQuestionRevision(QUESTION))
        val originalConcept = checkNotNull(dao.currentConceptRevision(CONCEPT))
        val reviewedSchedule = checkNotNull(dao.getSchedule(QUESTION))
        val reviewEvent = checkNotNull(dao.getReviewEvent(REVIEW))

        val rewording = createDraft("rewording")
        val reword = approval(
            rewording.id,
            baseRevision = CONCEPT_REVISION,
            revisionId = "concept-wording",
            changes = listOf(
                QuestionChange.EditWording(QUESTION, "question-wording", "Reworded prompt", "A clearer answer"),
            ),
        )
        assertEquals(WriteResult.APPLIED, repository.approveDraft(reword))
        assertEquals(QUESTION, dao.getQuestion(QUESTION)?.id)
        assertEquals(reviewedSchedule, dao.getSchedule(QUESTION))
        assertEquals("question-wording", dao.currentQuestionRevision(QUESTION)?.id)
        assertEquals(original, dao.getQuestionRevision(original.id))
        assertEquals(reviewEvent, dao.getReviewEvent(REVIEW))
        val staleReview = review().copy(id = "outdated-wording", expectedScheduleVersion = reviewedSchedule.version)
        assertEquals(WriteResult.STALE, repository.recordReview(staleReview))
        assertNull(dao.getReviewEvent(staleReview.id))

        val draft = createDraft("changed-target")
        val replacement = newQuestion("replacement").copy(initialDueEpochDay = 20_797)
        val change = approval(
            draft.id,
            baseRevision = reword.revisionId,
            revisionId = "concept-replacement",
            changes = listOf(QuestionChange.ReplaceTarget(QUESTION, replacement, retireOriginal = true)),
        )
        assertEquals(WriteResult.APPLIED, repository.approveDraft(change))
        assertEquals(setOf(QUESTION, replacement.id), dao.conceptQuestions(CONCEPT).map { it.id }.toSet())
        assertEquals(true, dao.getQuestion(QUESTION)?.retired)
        assertEquals(false, dao.getQuestion(replacement.id)?.retired)
        assertEquals(reviewedSchedule, dao.getSchedule(QUESTION))
        assertEquals(20_797L, dao.getSchedule(replacement.id)?.dueEpochDay)
        assertEquals(originalConcept, dao.getConceptRevision(originalConcept.id))
        assertEquals(3, dao.conceptRevisions(CONCEPT).size)
        assertEquals(2, dao.questionRevisions(QUESTION).size)
        assertEquals(listOf(reviewEvent), dao.reviewEvents(QUESTION))
        assertTrue(dao.reviewEvents(replacement.id).isEmpty())
    }

    @Test
    fun staleConceptApprovalKeepsNewerRevisionAndLosingDraft() = runBlocking {
        createApprovedConcept()
        val first = createDraft("first-edit")
        val obsolete = createDraft("obsolete-edit")
        val newer = approval(
            first.id,
            baseRevision = CONCEPT_REVISION,
            revisionId = "new-revision",
            changes = emptyList(),
        )
        val stale = approval(
            obsolete.id,
            baseRevision = CONCEPT_REVISION,
            revisionId = "obsolete-revision",
            changes = emptyList(),
        )

        assertEquals(WriteResult.APPLIED, repository.approveDraft(newer))
        assertEquals(WriteResult.STALE, repository.approveDraft(stale))
        assertEquals(newer.revisionId, dao.currentConceptRevision(CONCEPT)?.id)
        assertNull(dao.getConceptRevision(stale.revisionId))
        assertEquals(obsolete, dao.getDraft(obsolete.id))
    }

    @Test
    fun replacingAndDiscardingDraftSourcesRemovesOnlyUnreferencedData() = runBlocking {
        val publishedSource = SourceEntity("published", "Study notes", null, "Section 3")
        val first = createDraft("published-capture", source = publishedSource)
        assertEquals(WriteResult.APPLIED, repository.approveDraft(approval(first.id)))

        val temporarySource = SourceEntity("temporary", "An abandoned reference", null, null)
        val draft = createDraft("unfinished", source = temporarySource)
        assertEquals(WriteResult.APPLIED, repository.setDraftSource(draft.id, 0, publishedSource))
        assertNull(dao.getSource(temporarySource.id))
        assertEquals(publishedSource, repository.loadDraft(draft.id)?.source)

        assertEquals(WriteResult.STALE, repository.discardDraft(draft.id, 0))
        assertEquals(WriteResult.APPLIED, repository.discardDraft(draft.id, 1))
        assertNull(repository.loadDraft(draft.id))
        assertNull(dao.getCapture(draft.captureId))
        val retained = checkNotNull(repository.loadConceptRevision(CONCEPT_REVISION))
        assertEquals(first.captureId, retained.capture.id)
        assertEquals(listOf(publishedSource), retained.sources)
    }

    @Test
    fun currentSchemaIsVersionTwoAndValidatesOnReopen() = runBlocking {
        withContext(Dispatchers.IO) {
            val sqlite = database.openHelper.writableDatabase
            assertEquals(2, sqlite.version)
            sqlite.query("PRAGMA foreign_keys").use { result ->
                assertTrue(result.moveToFirst())
                assertEquals(1, result.getInt(0))
            }
            sqlite.query("PRAGMA foreign_key_check").use { result ->
                assertFalse(result.moveToFirst())
            }
            // Force Room to validate the table layout instead of trusting its identity hash.
            sqlite.execSQL("DROP TABLE room_master_table")
        }

        reopenDatabase()

        withContext(Dispatchers.IO) {
            val sqlite = database.openHelper.writableDatabase
            assertEquals(2, sqlite.version)
            sqlite.query("PRAGMA quick_check").use { result ->
                assertTrue(result.moveToFirst())
                assertEquals("ok", result.getString(0))
            }
            sqlite.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { result ->
                assertTrue(result.moveToFirst())
                assertFalse(result.getString(0).isBlank())
            }
        }
    }

    @Test
    fun unsupportedFutureVersionLeavesExistingDataIntact() = runBlocking {
        val saved = createDraft("saved-on-newer-version")
        execSql("PRAGMA user_version = 3")
        reopenDatabase()

        withContext(Dispatchers.IO) {
            val error = assertThrows(IllegalStateException::class.java) {
                database.openHelper.writableDatabase
            }
            assertTrue(error.message.orEmpty().contains("migration", ignoreCase = true))
            database.close()
            val path = context.getDatabasePath(TEST_DATABASE).absolutePath
            SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
                assertEquals(3, sqlite.version)
                sqlite.rawQuery("SELECT text FROM drafts WHERE id = ?", arrayOf(saved.id)).use { result ->
                    assertTrue(result.moveToFirst())
                    assertEquals(saved.text, result.getString(0))
                }
            }
        }
    }

    private suspend fun createDraft(
        id: String,
        kind: String = "typed",
        original: String? = "Original capture for $id",
        source: SourceEntity? = null,
    ): DraftEntity {
        val capture = CaptureEntity(
            id = "capture-$id",
            kind = kind,
            originalText = original,
            createdAt = APPROVED_AT - 1_000,
        )
        val draft = DraftEntity(
            id = id,
            captureId = capture.id,
            sourceId = source?.id,
            text = original ?: "Recoverable partial transcript",
        )
        repository.createDraft(capture, draft, source)
        return draft
    }

    private suspend fun createApprovedConcept() {
        val draft = createDraft("initial")
        assertEquals(WriteResult.APPLIED, repository.approveDraft(approval(draft.id)))
    }

    private fun approval(
        draftId: String,
        draftVersion: Long = 0,
        baseRevision: String? = null,
        revisionId: String = CONCEPT_REVISION,
        changes: List<QuestionChange> = listOf(newQuestion()),
    ) = DraftApproval(
        draftId = draftId,
        expectedDraftVersion = draftVersion,
        conceptId = CONCEPT,
        expectedConceptRevisionId = baseRevision,
        revisionId = revisionId,
        title = "An approved note",
        body = "An explanation worth remembering",
        approvedAt = APPROVED_AT,
        questionChanges = changes,
    )

    private fun newQuestion(id: String = QUESTION) = QuestionChange.NewQuestion(
        id = id,
        revisionId = "initial-$id",
        prompt = "What does this example show?",
        answer = "It tests persistence of related records.",
        initialDueEpochDay = 20_783,
    )

    private fun draftQuestion(draftId: String) = DraftQuestionEntity(
        draftId = draftId,
        position = 0,
        prompt = "What did the draft preserve?",
        answer = "The first capture and its edited text.",
    )

    private fun review(session: SessionAdvance? = null) = ReviewWrite(
        id = REVIEW,
        questionId = QUESTION,
        expectedQuestionRevisionId = "initial-$QUESTION",
        expectedScheduleVersion = 0,
        rating = ReviewRating.GOOD,
        hinted = false,
        reviewedAt = APPROVED_AT + 1_000,
        policyVersion = 1,
        schedule = ScheduleUpdate(20_786, intervalStep = 1, lastSuccessfulGapDays = 3, retryAtEpochMillis = null),
        session = session,
    )

    private suspend fun execSql(sql: String) = withContext(Dispatchers.IO) {
        database.openHelper.writableDatabase.execSQL(sql)
    }

    private fun openDatabase(): MnemeDatabase = MnemeDatabase.open(context, TEST_DATABASE)

    private fun reopenDatabase() {
        database.close()
        database = openDatabase()
    }

    private companion object {
        const val TEST_DATABASE = "learning-persistence-test.db"
        const val APPROVED_AT = 1_795_651_200_000L
        const val CONCEPT = "concept"
        const val CONCEPT_REVISION = "concept-initial"
        const val QUESTION = "question"
        const val REVIEW = "review"
        const val SESSION = "session"
    }
}
