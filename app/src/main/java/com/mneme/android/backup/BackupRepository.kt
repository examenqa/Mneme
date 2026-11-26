package com.mneme.android.backup

import androidx.room.withTransaction
import com.mneme.android.data.BackupFormat
import com.mneme.android.data.BackupSnapshot
import com.mneme.android.data.MnemeDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal data class BackupCounts(
    val concepts: Int,
    val drafts: Int,
    val questions: Int,
    val reviews: Int,
)

internal class RestorePreview(
    val current: BackupCounts,
    val incoming: BackupCounts,
    internal val snapshot: BackupSnapshot,
    internal val expectedDigest: ByteArray,
    internal val recoveryCopy: RecoveryCopy?,
)

internal class RestoreConflict : IllegalStateException()

internal enum class RestoreResult { REPLACED, ALREADY_CURRENT }

internal class BackupRepository(
    private val database: MnemeDatabase,
    private val recovery: RecoveryStore,
) {
    private val dao = database.backupDao()

    suspend fun export(openDocument: () -> OutputStream) = withContext(Dispatchers.IO) {
        val snapshot = database.withTransaction { readSnapshot() }
        val bytes = BackupFormat.encode(snapshot)
        openDocument().use { it.write(bytes) }
    }

    suspend fun preview(openDocument: () -> InputStream): RestorePreview = preparePreview(null, openDocument)

    suspend fun previewRecovery(copy: RecoveryCopy): RestorePreview = preparePreview(copy) { recovery.open(copy) }

    suspend fun restore(preview: RestorePreview): RestoreResult = withContext(Dispatchers.IO) {
        database.withTransaction {
            preview.recoveryCopy?.let { recovery.requireAvailable(it) }
            val current = readSnapshot()
            val recoveryBytes = BackupFormat.encode(current)
            if (!MessageDigest.isEqual(recoveryBytes.sha256(), preview.expectedDigest)) {
                throw RestoreConflict()
            }
            if (current.hasSameRecords(preview.snapshot)) return@withTransaction RestoreResult.ALREADY_CURRENT

            // Finish and sync the private file before deleting any database rows.
            recovery.save(recoveryBytes)
            replace(preview.snapshot)
            RestoreResult.REPLACED
        }
    }

    suspend fun recoveryCopies(): List<RecoveryCopy> = withContext(Dispatchers.IO) { recovery.list() }

    suspend fun deleteRecovery(copy: RecoveryCopy) = withContext(Dispatchers.IO) { recovery.delete(copy) }

    private suspend fun preparePreview(copy: RecoveryCopy?, open: () -> InputStream): RestorePreview =
        withContext(Dispatchers.IO) {
            val imported = open().use { BackupFormat.decode(it) }
            val current = database.withTransaction { readSnapshot() }
            RestorePreview(current.counts(), imported.counts(), imported, BackupFormat.encode(current).sha256(), copy)
        }

    private suspend fun readSnapshot() = BackupSnapshot(
        sources = dao.readSources(),
        captures = dao.readCaptures(),
        drafts = dao.readDrafts(),
        draftQuestions = dao.readDraftQuestions(),
        concepts = dao.readConcepts(),
        conceptRevisions = dao.readConceptRevisions(),
        revisionSources = dao.readRevisionSources(),
        questions = dao.readQuestions(),
        questionRevisions = dao.readQuestionRevisions(),
        schedules = dao.readSchedules(),
        reviewEvents = dao.readReviewEvents(),
        sessions = dao.readSessions(),
        sessionQuestions = dao.readSessionQuestions(),
        conceptTags = dao.readConceptTags(),
        settings = dao.readSettings(BackupFormat.portableSettingKeys),
    )

    private suspend fun replace(snapshot: BackupSnapshot) {
        dao.deleteReviewEvents()
        dao.deleteSessionQuestions()
        dao.deleteSessions()
        dao.deleteSchedules()
        dao.deleteQuestionRevisions()
        dao.deleteQuestions()
        dao.deleteConceptTags()
        dao.deleteRevisionSources()
        dao.deleteConceptRevisions()
        dao.deleteConcepts()
        dao.deleteDrafts()
        dao.deleteCaptures()
        dao.deleteSources()
        dao.deleteSettings(BackupFormat.portableSettingKeys)

        dao.insertSources(snapshot.sources)
        dao.insertCaptures(snapshot.captures)
        dao.insertDrafts(snapshot.drafts)
        dao.insertDraftQuestions(snapshot.draftQuestions)
        dao.insertConcepts(snapshot.concepts)
        dao.insertConceptRevisions(snapshot.conceptRevisions)
        dao.insertRevisionSources(snapshot.revisionSources)
        dao.insertQuestions(snapshot.questions)
        dao.insertQuestionRevisions(snapshot.questionRevisions)
        dao.insertSchedules(snapshot.schedules)
        dao.insertSessions(snapshot.sessions)
        dao.insertSessionQuestions(snapshot.sessionQuestions)
        dao.insertReviewEvents(snapshot.reviewEvents)
        dao.insertConceptTags(snapshot.conceptTags)
        dao.insertSettings(snapshot.settings)
    }

    private fun BackupSnapshot.counts() = BackupCounts(concepts.size, drafts.size, questions.size, reviewEvents.size)

    // Array order in a portable file is immaterial. The decoder rejects duplicate record keys.
    private fun BackupSnapshot.hasSameRecords(other: BackupSnapshot): Boolean =
        sources.sameRecords(other.sources) && captures.sameRecords(other.captures) &&
            drafts.sameRecords(other.drafts) && draftQuestions.sameRecords(other.draftQuestions) &&
            concepts.sameRecords(other.concepts) && conceptRevisions.sameRecords(other.conceptRevisions) &&
            revisionSources.sameRecords(other.revisionSources) && questions.sameRecords(other.questions) &&
            questionRevisions.sameRecords(other.questionRevisions) && schedules.sameRecords(other.schedules) &&
            reviewEvents.sameRecords(other.reviewEvents) && sessions.sameRecords(other.sessions) &&
            sessionQuestions.sameRecords(other.sessionQuestions) && conceptTags.sameRecords(other.conceptTags) &&
            settings.sameRecords(other.settings)

    private fun <T> List<T>.sameRecords(other: List<T>): Boolean =
        this == other || (size == other.size && toSet() == other.toSet())

    private fun ByteArray.sha256(): ByteArray = MessageDigest.getInstance("SHA-256").digest(this)
}
