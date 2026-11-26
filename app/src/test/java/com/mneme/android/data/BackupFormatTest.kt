package com.mneme.android.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupFormatTest {
    @Test
    fun acceptsPortableSnapshotWithUnicodeAndPartialSpeech() {
        val snapshot = snapshot()
        val encoded = BackupFormat.encode(snapshot)

        assertEquals(snapshot, BackupFormat.decode(encoded.inputStream()))
        assertTrue(encoded.decodeToString().contains("geo"))
    }

    @Test
    fun rejectsMalformedTruncatedAndInvalidUtf8Documents() {
        val valid = payload(snapshot())
        val invalidUtf8 = valid.toByteArray().apply { this[lastIndex] = 0xc3.toByte() }

        reject("not JSON")
        reject(valid.dropLast(1))
        reject("$valid{}")
        reject(valid.replace("\"formatVersion\":1,", "\"formatVersion\":1,\"formatVersion\":1,"))
        assertThrows(BackupFormatException::class.java) { BackupFormat.decode(invalidUtf8.inputStream()) }
    }

    @Test
    fun rejectsUnsupportedAndMissingFormatVersionsBeforePreview() {
        val valid = payload(snapshot())
        val unsupported = reject(valid.replace("\"formatVersion\":1", "\"formatVersion\":2"))

        assertEquals(UNSUPPORTED_BACKUP, unsupported.message)
        reject(valid.replace("\"formatVersion\":1,", ""))
        reject(valid.replace("\"formatVersion\":1", "\"formatVersion\":\"1\""))
    }

    @Test
    fun rejectsOversizedAndExcessivelyNestedOrLargeRecordCollections() {
        var remaining = BackupFormat.MAX_BYTES + 1
        val oversized = object : InputStream() {
            override fun read() = if (remaining-- > 0) ' '.code else -1

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(length, remaining)
                buffer.fill(' '.code.toByte(), offset, offset + count)
                remaining -= count
                return count
            }
        }
        val failure = assertThrows(BackupFormatException::class.java) { BackupFormat.decode(oversized) }
        assertTrue(failure.message.orEmpty().contains("25 MiB"))

        val deep = "[".repeat(12) + "]".repeat(12)
        reject("""{"formatVersion":1,"sources":$deep}""")
        val excess = "[{}" + ",{}".repeat(BACKUP_RECORD_LIMIT) + "]"
        assertEquals(TOO_MANY_RECORDS, reject("""{"formatVersion":1,"sources":$excess}""").message)

        val giantText = "x".repeat(BACKUP_FIELD_LIMIT * 6 + 1)
        assertTrue(reject("""{"formatVersion":1,"sources":[{"title":"$giantText"}]}""")
            .message.orEmpty().contains("oversized field"))
    }

    @Test
    fun rejectsDuplicatePrimaryAndCompositeIdentifiers() {
        val snapshot = snapshot()
        reject(payload(snapshot.copy(sources = snapshot.sources + snapshot.sources.single())))
        reject(payload(snapshot.copy(revisionSources = snapshot.revisionSources + snapshot.revisionSources.single())))
        reject(payload(snapshot.copy(conceptTags = snapshot.conceptTags + snapshot.conceptTags.single())))
    }

    @Test
    fun rejectsBrokenAndCrossConceptReferences() {
        val snapshot = snapshot()
        reject(payload(snapshot.copy(sources = emptyList())))
        reject(payload(snapshot.copy(schedules = emptyList())))
        reject(payload(snapshot.copy(conceptTags = listOf(ConceptTagEntity("missing-note", "geo")))))

        val other = ConceptEntity("other-note", TIMESTAMP)
        val unrelated = ConceptRevisionEntity("other-revision", other.id, 1, "capture", "Other", "Other note", TIMESTAMP)
        val crossLink = snapshot.copy(
            concepts = snapshot.concepts + other,
            conceptRevisions = snapshot.conceptRevisions + unrelated,
            questionRevisions = snapshot.questionRevisions.map { it.copy(conceptRevisionId = unrelated.id) },
        )
        reject(payload(crossLink))
    }

    @Test
    fun rejectsUnsafeSettingsAndInvalidLearningFieldsForEitherDirection() {
        val snapshot = snapshot()
        reject(payload(snapshot.copy(settings = listOf(SettingEntity("api-key", "test-fixture")))))
        reject(payload(snapshot.copy(settings = listOf(SettingEntity("session-size", "31")))))
        reject(payload(snapshot.copy(conceptTags = listOf(ConceptTagEntity("note", " Geo ")))))
        reject(payload(snapshot.copy(schedules = snapshot.schedules.map { it.copy(intervalStep = -1) })))
        reject(payload(snapshot.copy(sessions = snapshot.sessions.map { it.copy(cursor = 2) })))
        val bad = snapshot.copy(drafts = snapshot.drafts.map { it.copy(text = "x".repeat(BACKUP_FIELD_LIMIT + 1)) })
        assertThrows(BackupFormatException::class.java) { BackupFormat.encode(bad) }

        val unknown = payload(snapshot).replace("\"formatVersion\":1,", "\"formatVersion\":1,\"credentials\":{},")
        reject(unknown)
    }

    private fun reject(payload: String): BackupFormatException =
        assertThrows(BackupFormatException::class.java) { BackupFormat.decode(payload.byteInputStream()) }

    private val uncheckedJson = Json { encodeDefaults = true }

    private fun payload(snapshot: BackupSnapshot): String = uncheckedJson.encodeToString(snapshot)

    private fun snapshot() = BackupSnapshot(
        sources = listOf(SourceEntity("source", "Geography reference", null, "p. 12")),
        captures = listOf(
            CaptureEntity("capture", "typed", "München in Bavaria 🌍", TIMESTAMP),
            CaptureEntity("speech", "speech", null, TIMESTAMP),
        ),
        drafts = listOf(DraftEntity("draft", "speech", null, "Recovered partial transcript")),
        draftQuestions = listOf(DraftQuestionEntity("draft", 0, "A question in progress?", "")),
        concepts = listOf(ConceptEntity("note", TIMESTAMP, referenceOnly = true)),
        conceptRevisions = listOf(ConceptRevisionEntity("note-revision", "note", 1, "capture", "München", "Bavaria", TIMESTAMP)),
        revisionSources = listOf(RevisionSourceEntity("note-revision", "source")),
        questions = listOf(QuestionEntity("question", "note", TIMESTAMP)),
        questionRevisions = listOf(
            QuestionRevisionEntity("question-revision", "question", 1, "note-revision", "Where is München?", "Bavaria", TIMESTAMP),
        ),
        schedules = listOf(QuestionScheduleEntity("question", 20_001, 1, 3, null, version = 1)),
        reviewEvents = listOf(
            ReviewEventEntity(
                "review", "question", "question-revision", "GOOD", false, TIMESTAMP, 1,
                20_001, 1, 3, null, 1, "session", 1, 1,
            ),
        ),
        sessions = listOf(ReviewSessionEntity("session", cursor = 1, version = 1)),
        sessionQuestions = listOf(ReviewSessionQuestionEntity("session", 0, "question")),
        conceptTags = listOf(ConceptTagEntity("note", "geo")),
        settings = listOf(SettingEntity("session-size", "12")),
    )

    private companion object {
        const val TIMESTAMP = 1_795_651_200_000L
    }
}
