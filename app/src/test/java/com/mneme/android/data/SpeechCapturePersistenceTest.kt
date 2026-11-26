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
import java.time.ZoneOffset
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
class SpeechCapturePersistenceTest {
    private lateinit var context: Context
    private lateinit var database: MnemeDatabase
    private val capture get() = TypedCaptureRepository(database, CLOCK)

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
    fun firstFinalTranscriptSurvivesCorrectionsMadeBeforePreviewAndApproval() = runBlocking {
        val partial = checkNotNull(capture.saveSpeech("recorded", null, "Early recognition", final = false))
        val recognized = checkNotNull(
            capture.saveSpeech(partial.id, partial.version, "First final transcript", final = true),
        )
        assertEquals("First final transcript", recognized.originalExplanation)
        assertFalse(recognized.previewReady)
        assertTrue(recognized.isSpeech)
        assertFalse(capture.listDrafts().single().speechIncomplete)

        val edited = checkNotNull(capture.save(recognized.id, recognized.version, recognized.form.copy(
            explanation = "Transcript with corrections",
            sourceTitle = "Study session",
        )))
        reopen()
        val reopened = checkNotNull(capture.loadDraft(edited.id))
        assertEquals("First final transcript", reopened.originalExplanation)
        assertEquals("Transcript with corrections", reopened.form.explanation)
        val preview = checkNotNull(capture.preparePreview(reopened.id, reopened.version))
        assertEquals("Transcript with corrections", preview.form.noteBody)
        val conceptId = approve(preview, "Corrected speech")

        val note = checkNotNull(LibraryRepository(database).load(conceptId))
        assertEquals("First final transcript", note.history.single().capture.originalText)
        assertEquals("speech", note.history.single().capture.kind)
        assertEquals("Study session", note.history.single().sources.single().title)
        assertEquals("Transcript with corrections", note.item.revision.body)
        assertEquals("What should you remember?", note.questions.single().revision.prompt)
        assertNull(capture.loadDraft(edited.id))
    }

    @Test
    fun partialDraftReopensAndCanBeCompletedManuallyWithoutInventingAnOriginal() = runBlocking {
        val pending = checkNotNull(capture.saveSpeech("interrupted", null, "Recoverable words", final = false))
        reopen()
        assertTrue(capture.listDrafts().single().speechIncomplete)
        assertEquals(pending, capture.loadDraft(pending.id))
        val corrected = checkNotNull(capture.save(pending.id, pending.version, pending.form.copy(
            explanation = "Recoverable words completed by typing",
        )))
        val preview = checkNotNull(capture.preparePreview(corrected.id, corrected.version))
        assertTrue(preview.previewReady)
        assertNull(preview.originalExplanation)
        assertTrue(capture.listDrafts().single().speechIncomplete)
        assertNull(capture.saveSpeech(preview.id, preview.version, "Too late", final = true))
        val note = checkNotNull(LibraryRepository(database).load(approve(preview, "Recovered speech")))
        assertEquals("Recoverable words completed by typing", note.item.revision.body)
        assertNull(note.history.single().capture.originalText)
    }

    @Test
    fun staleAndDuplicateResultsCannotChangeNewerDraftsOrCreateDuplicateRecords() = runBlocking {
        assertNull(capture.saveSpeech("empty", null, "  ", final = true))
        assertTrue(capture.listDrafts().isEmpty())
        val typed = checkNotNull(capture.save("typed", null, CaptureForm(explanation = "Existing words")))
        assertNull(capture.saveSpeech(typed.id, typed.version, "Unexpected words", final = true))
        assertEquals(typed, capture.loadDraft(typed.id))

        val partial = checkNotNull(capture.saveSpeech("speech", null, "First part", final = false))
        val latest = checkNotNull(capture.saveSpeech(partial.id, partial.version, "More words", final = false))
        assertNull(capture.saveSpeech(partial.id, partial.version, "Stale final", final = true))
        assertNull(capture.saveSpeech(partial.id, null, "Stale create", final = true))
        assertEquals(latest, capture.loadDraft(partial.id))

        val final = checkNotNull(capture.saveSpeech(latest.id, latest.version, "Final words", final = true))
        assertNull(capture.saveSpeech(final.id, final.version, "Unexpected later final", final = true))
        assertNull(capture.saveSpeech(final.id, final.version, "Unexpected later partial", final = false))
        val preview = checkNotNull(capture.preparePreview(final.id, final.version))
        val conceptId = approve(preview, "Approved once")
        assertNull(capture.saveSpeech(final.id, final.version, "Late result", final = true))
        assertNull(capture.saveSpeech(final.id, null, "Late replay", final = false))
        assertNull(capture.loadDraft(final.id))
        assertEquals(listOf(conceptId), LearningRepository(database).concepts().map { it.id })
        assertEquals(1, LearningRepository(database).eligibleQuestionIds().size)
    }

    @Test
    fun failedDraftUpdateRollsBackTheFinalOriginalAndLeavesThePartialRecoverable() = runBlocking {
        val partial = checkNotNull(capture.saveSpeech("rollback", null, "Last durable partial", final = false))
        withContext(Dispatchers.IO) {
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER fail_speech_draft_update BEFORE UPDATE OF text ON drafts
                BEGIN SELECT RAISE(ABORT, 'forced transcript write failure'); END
                """.trimIndent(),
            )
        }
        val failed = runCatching {
            capture.saveSpeech(partial.id, partial.version, "Uncommitted final", final = true)
        }
        assertTrue(failed.exceptionOrNull() is SQLiteConstraintException)

        reopen()
        assertEquals(partial, capture.loadDraft(partial.id))
        assertTrue(capture.listDrafts().single().speechIncomplete)
    }

    @Test
    fun portableBackupRestoresFinalProvenanceAndIncompleteSpeechWithoutChangingItsFormat() = runBlocking {
        val finalized = checkNotNull(capture.saveSpeech("spoken", null, "Literal transcript", final = true))
        val corrected = checkNotNull(capture.save(finalized.id, finalized.version, finalized.form.copy(
            explanation = "Corrected transcript",
        )))
        val conceptId = approve(checkNotNull(capture.preparePreview(corrected.id, corrected.version)), "Spoken note")
        val incomplete = checkNotNull(capture.saveSpeech("incomplete", null, "Partial continuation", final = false))
        val pending = checkNotNull(capture.preparePreview(incomplete.id, incomplete.version))
        val recovery = RecoveryStore(context, CLOCK, scheduleCleanup = {})
        val output = ByteArrayOutputStream()
        BackupRepository(database, recovery).export { output }
        val bytes = output.toByteArray()
        assertEquals(1, BackupFormat.decode(bytes.inputStream()).formatVersion)

        val restoredName = "speech-capture-restored-test.db"
        var target = MnemeDatabase.open(context, restoredName)
        try {
            val backup = BackupRepository(target, recovery)
            assertEquals(RestoreResult.REPLACED, backup.restore(backup.preview { bytes.inputStream() }))
            target.close()
            target = MnemeDatabase.open(context, restoredName)

            val restoredNote = checkNotNull(LibraryRepository(target).load(conceptId))
            assertEquals("Literal transcript", restoredNote.history.single().capture.originalText)
            assertEquals("Corrected transcript", restoredNote.item.revision.body)
            val restoredCapture = TypedCaptureRepository(target, CLOCK)
            assertEquals(pending, restoredCapture.loadDraft(incomplete.id))
            val summary = restoredCapture.listDrafts().single()
            assertTrue(summary.speechIncomplete)
            assertTrue(summary.previewReady)
        } finally {
            target.close()
            recovery.list().forEach(recovery::delete)
            context.deleteDatabase(restoredName)
        }
    }

    private suspend fun approve(preview: SavedCaptureDraft, title: String): String {
        val ready = checkNotNull(capture.save(preview.id, preview.version, preview.form.copy(
            noteTitle = title,
            questions = listOf(CaptureQuestion("What should you remember?", "The key point.")),
        )))
        return checkNotNull(capture.approve(ready.id, ready.version))
    }

    private fun reopen() {
        database.close()
        database = MnemeDatabase.open(context, DATABASE)
    }

    private companion object {
        const val DATABASE = "speech-capture-test.db"
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-26T19:00:00Z"), ZoneOffset.UTC)
    }
}
