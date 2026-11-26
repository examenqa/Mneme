package com.mneme.android.backup

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import com.mneme.android.data.BackupFormat
import com.mneme.android.data.BackupFormatException
import com.mneme.android.data.CaptureEntity
import com.mneme.android.data.DraftApproval
import com.mneme.android.data.DraftEntity
import com.mneme.android.data.DraftQuestionEntity
import com.mneme.android.data.LearningRepository
import com.mneme.android.data.LibraryEdit
import com.mneme.android.data.LibraryRepository
import com.mneme.android.data.MnemeDatabase
import com.mneme.android.data.QuestionChange
import com.mneme.android.data.ReviewRating
import com.mneme.android.data.ReviewWrite
import com.mneme.android.data.ScheduleUpdate
import com.mneme.android.data.SessionAdvance
import com.mneme.android.data.SourceEntity
import com.mneme.android.data.WriteResult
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
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BackupRestoreTest {
    private lateinit var context: Context
    private lateinit var source: MnemeDatabase
    private lateinit var target: MnemeDatabase
    private lateinit var recovery: RecoveryStore
    private val targetBackup get() = BackupRepository(target, recovery)

    @Before
    fun openDatabases() {
        context = ApplicationProvider.getApplicationContext()
        source = MnemeDatabase.open(context, SOURCE_DB)
        target = MnemeDatabase.open(context, TARGET_DB)
        recovery = RecoveryStore(context, fixedClock(NOW), scheduleCleanup = {})
    }

    @After
    fun closeDatabases() {
        recovery.list().forEach(recovery::delete)
        source.close()
        target.close()
        context.deleteDatabase(SOURCE_DB)
        context.deleteDatabase(TARGET_DB)
    }

    @Test
    fun completeRoundTripRestoresReopenedStateAndRepeatedImportKeepsSingleRecords() = runBlocking {
        seedLearning(source)
        seedPreviousTarget()
        val exported = exportBytes
        assertFalse(exported.toString(Charsets.UTF_8).contains("local-credential"))
        assertFalse(exported.toString(Charsets.UTF_8).contains("source-private-value"))
        val preview = targetBackup.preview { exported.inputStream() }
        assertEquals(BackupCounts(0, 1, 0, 0), preview.current)
        assertEquals(BackupCounts(1, 1, 1, 1), preview.incoming)
        assertEquals("Previous draft", LearningRepository(target).loadDraft("previous")?.draft?.text)
        assertEquals(RestoreResult.REPLACED, targetBackup.restore(preview))

        reopenTarget()

        val restored = LearningRepository(target)
        val detail = checkNotNull(LibraryRepository(target).load("concept"))
        assertEquals("Updated title", detail.item.revision.title)
        assertEquals(listOf("biology", "study"), detail.item.tags)
        assertTrue(detail.item.concept.referenceOnly)
        assertEquals(listOf("revision-2", "revision-1"), detail.history.map { it.revision.id })
        assertTrue(detail.history.all { it.capture.originalText == "Original input" && it.sources.single().locator == "Page 7" })
        assertEquals("Adjusted wording?", detail.questions.single().revision.prompt)
        assertEquals(20_797L, detail.questions.single().schedule.dueEpochDay)
        assertEquals("question-rev-1", restored.reviewHistory("question").single().questionRevisionId)
        assertEquals(1, restored.loadSession("session")?.session?.cursor)
        assertEquals(listOf("question"), restored.loadSession("session")?.questionIds)
        val draft = checkNotNull(restored.loadDraft("unsaved"))
        assertNull(draft.capture.originalText)
        assertEquals("Recoverable partial text", draft.draft.text)
        assertEquals("Draft proposal", draft.draft.proposalTitle)
        assertEquals("Question in progress?", draft.questions.single().prompt)
        assertEquals("12", restored.loadSetting("session-size")?.value)
        assertEquals("target-private-value", restored.loadSetting("local-credential")?.value)
        assertNull(restored.loadDraft("previous"))

        val again = targetBackup.preview { exported.inputStream() }
        assertEquals(RestoreResult.ALREADY_CURRENT, targetBackup.restore(again))
        val snapshot = BackupFormat.decode(exported.inputStream())
        val reordered = BackupFormat.encode(snapshot.copy(conceptRevisions = snapshot.conceptRevisions.reversed()))
        assertEquals(RestoreResult.ALREADY_CURRENT, targetBackup.restore(targetBackup.preview { reordered.inputStream() }))
        assertEquals(listOf("concept"), restored.concepts().map { it.id })
        assertEquals(listOf("review-event"), restored.reviewHistory("question").map { it.id })
        assertEquals(1, targetBackup.recoveryCopies().size)

        val previous = targetBackup.previewRecovery(targetBackup.recoveryCopies().single())
        assertEquals(BackupCounts(0, 1, 0, 0), previous.incoming)
        assertEquals(RestoreResult.REPLACED, targetBackup.restore(previous))
        reopenTarget()
        assertEquals("Previous draft", LearningRepository(target).loadDraft("previous")?.draft?.text)
        assertEquals("4", LearningRepository(target).loadSetting("session-size")?.value)
    }

    @Test
    fun malformedFileAndInterveningWriteCannotReplaceExistingLearningData() = runBlocking {
        seedLearning(source)
        seedPreviousTarget()
        val malformed = runCatching { targetBackup.preview { "{\"formatVersion\":1".byteInputStream() } }
        assertTrue(malformed.exceptionOrNull() is BackupFormatException)
        val preview = targetBackup.preview { exportBytes.inputStream() }
        val existing = LearningRepository(target)
        assertEquals(WriteResult.APPLIED, existing.saveSetting("session-size", "9", expectedVersion = 0))
        val conflict = runCatching { targetBackup.restore(preview) }
        assertTrue(conflict.exceptionOrNull() is RestoreConflict)
        reopenTarget()
        assertEquals("9", LearningRepository(target).loadSetting("session-size")?.value)
        assertEquals("Previous draft", LearningRepository(target).loadDraft("previous")?.draft?.text)
        assertTrue(LearningRepository(target).concepts().isEmpty())
        assertTrue(targetBackup.recoveryCopies().isEmpty())
    }

    @Test
    fun databaseFailureAfterDeletingOldRowsRollsBackReplacementAcrossReopen() = runBlocking {
        seedLearning(source)
        seedPreviousTarget()
        val preview = targetBackup.preview { exportBytes.inputStream() }
        withContext(Dispatchers.IO) {
            target.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER fail_last_restore_insert BEFORE INSERT ON settings
                WHEN NEW.`key` = 'session-size'
                BEGIN SELECT RAISE(ABORT, 'forced restore write failure'); END
                """.trimIndent(),
            )
        }
        val failure = runCatching { targetBackup.restore(preview) }
        assertTrue(failure.exceptionOrNull() is SQLiteConstraintException)

        reopenTarget()

        val previous = LearningRepository(target)
        assertEquals("Previous draft", previous.loadDraft("previous")?.draft?.text)
        assertEquals("4", previous.loadSetting("session-size")?.value)
        assertEquals("target-private-value", previous.loadSetting("local-credential")?.value)
        assertTrue(previous.concepts().isEmpty())
        assertNull(previous.loadDraft("unsaved"))
        assertEquals(BackupCounts(0, 1, 0, 0), targetBackup.previewRecovery(targetBackup.recoveryCopies().single()).incoming)
    }

    @Test
    fun recoveryPreparationFailureAbortsBeforeReplacement() = runBlocking {
        seedLearning(source)
        seedPreviousTarget()
        val rejectingStore = RecoveryStore(context, fixedClock(NOW)) { throw IOException("forced recovery failure") }
        val repository = BackupRepository(target, rejectingStore)
        val preview = repository.preview { exportBytes.inputStream() }
        val failure = runCatching { repository.restore(preview) }
        assertTrue(failure.exceptionOrNull() is IOException)

        reopenTarget()

        assertEquals("Previous draft", LearningRepository(target).loadDraft("previous")?.draft?.text)
        assertTrue(LearningRepository(target).concepts().isEmpty())
        assertTrue(targetBackup.recoveryCopies().isEmpty())
    }

    @Test
    fun checkedAndExpiredRecoveryCopiesAreRemoved() {
        val scheduled = mutableListOf<String>()
        val store = RecoveryStore(context, fixedClock(NOW), scheduleCleanup = { scheduled.add(it) })
        store.save("first".toByteArray())
        val checked = store.list().single()
        assertEquals(listOf(checked.id), scheduled)
        assertEquals("first", store.open(checked).bufferedReader().use { it.readText() })
        store.delete(checked)
        assertTrue(store.list().isEmpty())
        store.save("second".toByteArray())
        val future = RecoveryStore(context, fixedClock(NOW.plus(Duration.ofDays(7))), scheduleCleanup = {})
        assertTrue(future.list().isEmpty())
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun privateRecoveryPreviewCannotBeConfirmedAfterItsCopyExpires() = runBlocking {
        seedLearning(source)
        seedPreviousTarget()
        val imported = targetBackup.preview { exportBytes.inputStream() }
        assertEquals(RestoreResult.REPLACED, targetBackup.restore(imported))
        val cached = targetBackup.previewRecovery(targetBackup.recoveryCopies().single())
        val afterExpiry = RecoveryStore(context, fixedClock(NOW.plus(Duration.ofDays(7))), scheduleCleanup = {})
        val failure = runCatching { BackupRepository(target, afterExpiry).restore(cached) }
        assertTrue(failure.exceptionOrNull() is IOException)

        reopenTarget()

        assertEquals(listOf("concept"), LearningRepository(target).concepts().map { it.id })
        assertNull(LearningRepository(target).loadDraft("previous"))
    }

    private lateinit var exportBytes: ByteArray

    private suspend fun seedLearning(database: MnemeDatabase) {
        val learning = LearningRepository(database)
        val source = SourceEntity("citation", "My study guide", null, "Page 7")
        learning.createDraft(
            CaptureEntity("capture", "typed", "Original input", 100L),
            DraftEntity("first-draft", "capture", "citation", "Editable input"),
            source,
        )
        assertEquals(
            WriteResult.APPLIED,
            learning.approveDraft(
                DraftApproval(
                    "first-draft", 0, "concept", null, "revision-1", "Original title", "Saved text", 101L,
                    listOf(QuestionChange.NewQuestion("question", "question-rev-1", "Original wording?", "Answer", 20_794L)),
                ),
            ),
        )
        learning.startSession("session", listOf("question"))
        assertEquals(
            WriteResult.APPLIED,
            learning.recordReview(
                ReviewWrite(
                    "review-event", "question", "question-rev-1", 0,
                    ReviewRating.GOOD, false, 200L, 1, ScheduleUpdate(20_797L, 1, 3, null),
                    SessionAdvance("session", 0, 1),
                ),
            ),
        )
        val library = LibraryRepository(database)
        assertEquals(
            WriteResult.APPLIED,
            library.save(
                LibraryEdit(
                    "concept", "revision-1", 0, "revision-2", "Updated title", "Updated note",
                    listOf("Study", "biology"), 300L,
                    listOf(QuestionChange.EditWording("question", "question-rev-2", "Adjusted wording?", "Answer")),
                ),
            ),
        )
        val libraryVersion = checkNotNull(library.load("concept")).item.concept.libraryVersion
        assertEquals(WriteResult.APPLIED, library.setLibraryState("concept", libraryVersion, false, true))
        val draft = DraftEntity("unsaved", "partial-capture", null, "Recoverable partial text")
        learning.createDraft(CaptureEntity("partial-capture", "speech", null, 400L), draft)
        assertEquals(
            WriteResult.APPLIED,
            learning.saveDraft(draft.copy(proposalTitle = "Draft proposal"), 0, listOf(
                DraftQuestionEntity("unsaved", 0, "Question in progress?", "Draft answer"),
            )),
        )
        learning.saveSetting("session-size", "12")
        learning.saveSetting("local-credential", "source-private-value")
        exportBytes = exportSource()
    }

    private suspend fun seedPreviousTarget() {
        val learning = LearningRepository(target)
        learning.createDraft(
            CaptureEntity("existing-capture", "typed", "Previous input", 100L),
            DraftEntity("previous", "existing-capture", null, "Previous draft"),
        )
        learning.saveSetting("session-size", "4")
        learning.saveSetting("local-credential", "target-private-value")
    }

    private suspend fun exportSource(): ByteArray {
        val output = ByteArrayOutputStream()
        BackupRepository(source, recovery).export { output }
        return output.toByteArray()
    }

    private fun reopenTarget() {
        target.close()
        target = MnemeDatabase.open(context, TARGET_DB)
    }

    private fun fixedClock(instant: Instant): Clock = Clock.fixed(instant, ZoneOffset.UTC)

    private companion object {
        const val SOURCE_DB = "source-backup-test.db"
        const val TARGET_DB = "target-backup-test.db"
        val NOW: Instant = Instant.parse("2026-11-26T00:00:00Z")
    }
}
