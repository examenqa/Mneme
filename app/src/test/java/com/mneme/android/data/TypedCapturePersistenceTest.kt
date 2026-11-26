package com.mneme.android.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import com.mneme.android.backup.BackupRepository
import com.mneme.android.backup.RecoveryStore
import com.mneme.android.backup.RestoreResult
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
class TypedCapturePersistenceTest {
    private lateinit var context: Context
    private lateinit var database: MnemeDatabase
    private val capture get() = TypedCaptureRepository(database, CLOCK)
    private val learning get() = LearningRepository(database)

    @Before
    fun openDatabase() {
        context = ApplicationProvider.getApplicationContext()
        database = MnemeDatabase.open(context, DATABASE)
    }

    @After
    fun closeDatabase() {
        database.close()
        context.deleteDatabase(DATABASE)
    }

    @Test
    fun reopenRecoversInputAndOnlyFirstPreviewFreezesTheOriginal() = runBlocking {
        val first = checkNotNull(capture.save("draft", null, CaptureForm(explanation = "Partial")))
        val complete = first.form.copy(
            explanation = "  The complete explanation.\nSecond line.  ",
            sourceTitle = " My notes ",
            sourceLink = "https://example.invalid/reference",
            sourceLocator = "p. 12",
        )
        val edited = checkNotNull(capture.save(first.id, first.version, complete))
        assertNull(edited.originalExplanation)
        assertTrue(learning.eligibleQuestionIds().isEmpty())
        assertTrue(learning.concepts().isEmpty())

        reopen()
        assertEquals(listOf(edited.id), capture.listDrafts().map { it.id })
        assertFalse(capture.listDrafts().single().previewReady)
        val resumed = checkNotNull(capture.loadDraft(edited.id))
        assertEquals(complete, resumed.form)
        assertNull(capture.preparePreview(first.id, first.version))
        val preview = checkNotNull(capture.preparePreview(resumed.id, resumed.version))
        assertEquals(complete.explanation, preview.originalExplanation)
        assertEquals(complete.explanation, preview.form.noteBody)
        val proposed = preview.form.copy(
            noteTitle = "A clearer title",
            noteBody = "An edited note body",
            sourceLocator = "p. 13",
            questions = listOf(CaptureQuestion("Edited question?", "Edited answer.")),
        )
        checkNotNull(capture.save(preview.id, preview.version, proposed))

        reopen()
        val recovered = checkNotNull(capture.loadDraft(preview.id))
        assertEquals(complete.explanation, recovered.originalExplanation)
        assertEquals(proposed, recovered.form)
        assertTrue(capture.listDrafts().single().previewReady)
        assertTrue(learning.concepts().isEmpty())
        assertTrue(learning.eligibleQuestionIds().isEmpty())
    }

    @Test
    fun repeatedApprovalAndLateSavesLeaveExactlyOneApprovedConcept() = runBlocking {
        val draft = prepared("approve", questions = listOf(
            CaptureQuestion("What did you learn?", "An explanation."),
            CaptureQuestion("Where is the source?", "The original reading."),
        ))
        val conceptId = checkNotNull(capture.approve(draft.id, draft.version))

        reopen()
        assertEquals(conceptId, capture.approve(draft.id, draft.version))
        val changed = draft.form.copy(noteBody = "Late edit")
        assertNull(capture.save(draft.id, draft.version, changed))
        assertNull(capture.save(draft.id, null, CaptureForm(explanation = "Late create request")))
        assertNull(capture.loadDraft(draft.id))
        assertEquals(listOf(conceptId), learning.concepts().map { it.id })
        val detail = checkNotNull(LibraryRepository(database).load(conceptId))
        assertEquals("Typed explanation for approve", detail.history.single().capture.originalText)
        assertEquals("Chapter 4", detail.history.single().sources.single().locator)
        assertEquals("Manual note body", detail.item.revision.body)
        assertEquals(draft.form.questions.map { it.prompt }.toSet(), detail.questions.map { it.revision.prompt }.toSet())
        val dueDay = LocalDate.now(CLOCK).toEpochDay()
        assertTrue(detail.questions.all { it.schedule.dueEpochDay == dueDay })
        assertEquals(2, learning.eligibleQuestionIds().size)
    }

    @Test
    fun failedApprovalRollsBackAndKeepsTheExactDraftForRetry() = runBlocking {
        val draft = prepared("recover", questions = listOf(CaptureQuestion("Question?", "Answer.")))
        execSql(
            """
            CREATE TRIGGER fail_capture_approval BEFORE INSERT ON question_revisions
            BEGIN SELECT RAISE(ABORT, 'forced capture approval failure'); END
            """.trimIndent(),
        )
        val failure = runCatching { capture.approve(draft.id, draft.version) }
        assertTrue(failure.exceptionOrNull() is SQLiteConstraintException)

        reopen()
        assertEquals(draft, capture.loadDraft(draft.id))
        assertTrue(learning.concepts().isEmpty())
        assertTrue(learning.eligibleQuestionIds().isEmpty())
        execSql("DROP TRIGGER fail_capture_approval")
        val saved = checkNotNull(capture.approve(draft.id, draft.version))
        assertEquals(listOf(saved), learning.concepts().map { it.id })
        assertNull(capture.loadDraft(draft.id))
    }

    @Test
    fun editingConflictsAndInvalidApprovalLeaveCurrentDraftRecoverable() = runBlocking {
        val blank = runCatching { capture.save("blank", null, CaptureForm(sourceTitle = "Optional metadata")) }
        assertEquals(CaptureValidationProblem.EXPLANATION_REQUIRED, blank.problem())
        assertNull(capture.loadDraft("blank"))
        val first = checkNotNull(capture.save("edit", null, CaptureForm(explanation = "Original text")))
        val current = checkNotNull(capture.save(first.id, first.version, first.form.copy(explanation = "Latest input")))
        assertNull(capture.save(first.id, first.version, first.form.copy(explanation = "Outdated input")))
        val preview = checkNotNull(capture.preparePreview(current.id, current.version))
        assertEquals("Latest input", preview.originalExplanation)
        val missingTitle = runCatching { capture.approve(preview.id, preview.version) }
        assertEquals(CaptureValidationProblem.TITLE_REQUIRED, missingTitle.problem())
        val invalidQuestion = checkNotNull(
            capture.save(preview.id, preview.version, preview.form.copy(
                noteTitle = "Title",
                questions = listOf(CaptureQuestion(prompt = "Unanswered?")),
            )),
        )
        val missingAnswer = runCatching { capture.approve(invalidQuestion.id, invalidQuestion.version) }
        assertEquals(CaptureValidationProblem.INCOMPLETE_QUESTION, missingAnswer.problem())

        reopen()
        assertEquals(invalidQuestion, capture.loadDraft(invalidQuestion.id))
        assertTrue(learning.concepts().isEmpty())

        val noteOnly = checkNotNull(capture.save(invalidQuestion.id, invalidQuestion.version, invalidQuestion.form.copy(
            questions = emptyList(),
        )))
        val concept = checkNotNull(capture.approve(noteOnly.id, noteOnly.version))
        assertEquals(listOf(concept), learning.concepts().map { it.id })
        assertTrue(learning.eligibleQuestionIds().isEmpty())
    }

    @Test
    fun previewOfAnOlderTypedDraftPreservesItsExistingOriginal() = runBlocking {
        learning.createDraft(
            CaptureEntity("older-capture", "typed", "Previously saved original", CLOCK.millis()),
            DraftEntity("older-draft", "older-capture", null, "Editable explanation from older backup"),
        )
        val draft = checkNotNull(capture.loadDraft("older-draft"))
        val preview = checkNotNull(capture.preparePreview(draft.id, draft.version))
        assertEquals("Previously saved original", preview.originalExplanation)
        assertEquals("Editable explanation from older backup", preview.form.noteBody)
    }

    @Test
    fun backupV1RestoresDraftsAndApprovedNotesWithoutAFormatChange() = runBlocking {
        val pending = prepared("pending", questions = listOf(CaptureQuestion("Unapproved question?", "Saved answer.")))
        val typed = checkNotNull(capture.save("typing", null, CaptureForm(explanation = "Early text")))
        val partial = checkNotNull(capture.save(typed.id, typed.version, typed.form.copy(explanation = "Newest text")))
        val ready = prepared("completed", questions = listOf(CaptureQuestion("Approved question?", "Approved answer.")))
        val concept = checkNotNull(capture.approve(ready.id, ready.version))
        val recovery = RecoveryStore(context, CLOCK, scheduleCleanup = {})
        val output = ByteArrayOutputStream()
        BackupRepository(database, recovery).export { output }
        val bytes = output.toByteArray()
        assertEquals(1, BackupFormat.decode(bytes.inputStream()).formatVersion)

        val restoredName = "typed-capture-restored-test.db"
        var target = MnemeDatabase.open(context, restoredName)
        try {
            val backup = BackupRepository(target, recovery)
            assertEquals(RestoreResult.REPLACED, backup.restore(backup.preview { bytes.inputStream() }))
            target.close()
            target = MnemeDatabase.open(context, restoredName)

            val restored = TypedCaptureRepository(target, CLOCK)
            assertEquals(pending, restored.loadDraft(pending.id))
            assertEquals(partial, restored.loadDraft(partial.id))
            val reopenedInput = checkNotNull(restored.preparePreview(partial.id, partial.version))
            assertEquals("Newest text", reopenedInput.originalExplanation)
            val note = checkNotNull(LibraryRepository(target).load(concept))
            assertEquals("Typed explanation for completed", note.history.single().capture.originalText)
            assertEquals("Chapter 4", note.history.single().sources.single().locator)
            assertEquals("Approved question?", note.questions.single().revision.prompt)
            assertEquals(1, LearningRepository(target).eligibleQuestionIds().size)
        } finally {
            target.close()
            recovery.list().forEach(recovery::delete)
            context.deleteDatabase(restoredName)
        }
    }

    private suspend fun prepared(id: String, questions: List<CaptureQuestion>): SavedCaptureDraft {
        val input = checkNotNull(capture.save(id, null, CaptureForm(
            explanation = "Typed explanation for $id",
            sourceTitle = "Book",
            sourceLocator = "Chapter 4",
        )))
        val preview = checkNotNull(capture.preparePreview(id, input.version))
        return checkNotNull(capture.save(id, preview.version, preview.form.copy(
            noteTitle = "Manual note",
            noteBody = "Manual note body",
            questions = questions,
        )))
    }

    private fun Result<*>.problem(): CaptureValidationProblem? =
        (exceptionOrNull() as? CaptureValidationException)?.problem

    private fun reopen() {
        database.close()
        database = MnemeDatabase.open(context, DATABASE)
    }

    private suspend fun execSql(sql: String) = withContext(Dispatchers.IO) {
        database.openHelper.writableDatabase.execSQL(sql)
    }

    private companion object {
        const val DATABASE = "typed-capture-test.db"
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-26T19:00:00Z"), ZoneId.of("Asia/Kolkata"))
    }
}
