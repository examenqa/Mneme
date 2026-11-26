package com.mneme.android.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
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
class LibraryPersistenceTest {
    private lateinit var context: Context
    private lateinit var database: MnemeDatabase
    private val learning get() = LearningRepository(database)
    private val library get() = LibraryRepository(database)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = MnemeDatabase.open(context, DATABASE_NAME)
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun searchAndEditKeepProvenanceSchedulesAndHistoryAfterReopen() = runBlocking {
        approveNote()
        val initialDetails = checkNotNull(library.load(CONCEPT))
        val initialReview = reviewWrite("initial-review")
        assertEquals(WriteResult.APPLIED, learning.recordReview(initialReview))
        val schedule = checkNotNull(learning.loadQuestion(QUESTION)).schedule
        val edit = LibraryEdit(
            conceptId = CONCEPT,
            expectedRevisionId = REVISION,
            expectedLibraryVersion = 0,
            revisionId = "reworded-note",
            title = "Érosion du littoral",
            body = "Water transports loose sediment.",
            tags = listOf(" Géologie ", "géologie", " revision "),
            editedAt = 200,
            wordingChanges = listOf(
                QuestionChange.EditWording(QUESTION, "reworded-question", "What moves sediment?", "Water"),
            ),
        )
        assertEquals(WriteResult.APPLIED, library.save(edit))
        assertEquals(WriteResult.STALE, library.save(edit.copy(title = "Stale overwrite")))
        val invalid = edit.copy(
            expectedRevisionId = edit.revisionId,
            expectedLibraryVersion = 1,
            revisionId = "invalid-note",
            body = "Contains a NUL: \u0000",
            wordingChanges = emptyList(),
        )
        assertTrue(runCatching { library.save(invalid) }.exceptionOrNull() is IllegalArgumentException)

        reopen()

        assertEquals(listOf(CONCEPT), library.search("ÉROSION", false).map { it.concept.id })
        assertEquals(listOf(CONCEPT), library.search("GÉOLOGIE", false).map { it.concept.id })
        assertEquals(listOf(CONCEPT), library.search("sediment", false).map { it.concept.id })
        assertTrue(library.search("unrelated", false).isEmpty())
        assertTrue(library.search("", true).isEmpty())
        val details = checkNotNull(library.load(CONCEPT))
        assertEquals(listOf("géologie", "revision"), details.item.tags)
        assertEquals(listOf(edit.revisionId, REVISION), details.history.map { it.revision.id })
        assertEquals(initialDetails.history.single(), details.history.last())
        assertEquals(initialDetails.history.single().capture, details.history.first().capture)
        assertEquals(initialDetails.history.single().sources, details.history.first().sources)
        assertEquals(QUESTION, details.questions.single().question.id)
        assertEquals("reworded-question", details.questions.single().revision.id)
        assertEquals(schedule, details.questions.single().schedule)
        assertEquals(QUESTION_REVISION, learning.reviewHistory(QUESTION).single().questionRevisionId)
    }

    @Test
    fun archiveAndReferenceOnlyKeepDataButExcludeNewAndInterruptedReviews() = runBlocking {
        approveNote()
        learning.startSession("existing-session", listOf(QUESTION))
        val acceptedReview = reviewWrite("accepted")
        assertEquals(WriteResult.APPLIED, learning.recordReview(acceptedReview))
        val scheduleBefore = checkNotNull(learning.loadQuestion(QUESTION)).schedule
        assertEquals(listOf(QUESTION), learning.eligibleQuestionIds())

        assertEquals(WriteResult.APPLIED, library.setLibraryState(CONCEPT, 0, archived = true, referenceOnly = false))
        assertEquals(WriteResult.STALE, library.setLibraryState(CONCEPT, 0, archived = false, referenceOnly = false))
        assertEquals(listOf(CONCEPT), library.search("", true).map { it.concept.id })
        assertTrue(library.search("", false).isEmpty())
        assertTrue(learning.eligibleQuestionIds().isEmpty())
        assertEquals(WriteResult.ALREADY_APPLIED, learning.recordReview(acceptedReview))
        val blockedReview = reviewWrite("blocked").copy(
            expectedScheduleVersion = 1,
            session = SessionAdvance("existing-session", 0, 1),
        )
        assertEquals(WriteResult.STALE, learning.recordReview(blockedReview))
        assertTrue(runCatching { learning.startSession("blocked-session", listOf(QUESTION)) }
            .exceptionOrNull() is IllegalArgumentException)
        assertNull(learning.loadSession("blocked-session"))

        assertEquals(WriteResult.APPLIED, library.setLibraryState(CONCEPT, 1, archived = false, referenceOnly = true))
        reopen()
        assertEquals(listOf(CONCEPT), library.search("", false).map { it.concept.id })
        assertTrue(learning.eligibleQuestionIds().isEmpty())
        assertEquals(WriteResult.STALE, learning.recordReview(blockedReview))
        assertEquals(0, learning.loadSession("existing-session")?.session?.cursor)
        assertEquals(listOf(acceptedReview.id), learning.reviewHistory(QUESTION).map { it.id })
        assertEquals(scheduleBefore, learning.loadQuestion(QUESTION)?.schedule)

        assertEquals(WriteResult.APPLIED, library.setLibraryState(CONCEPT, 2, archived = false, referenceOnly = false))
        assertEquals(listOf(QUESTION), learning.eligibleQuestionIds())
        assertEquals(scheduleBefore, learning.loadQuestion(QUESTION)?.schedule)
        assertEquals(WriteResult.APPLIED, learning.recordReview(blockedReview))
    }

    @Test
    fun versionOneUpgradePreservesLearningRecordsAndAddsWritableLibraryState() = runBlocking {
        database.close()
        withContext(Dispatchers.IO) { createLegacyDatabase() }
        database = MnemeDatabase.open(context, DATABASE_NAME)

        val original = checkNotNull(library.load(CONCEPT))
        assertFalse(original.item.concept.archived)
        assertFalse(original.item.concept.referenceOnly)
        assertEquals(0L, original.item.concept.libraryVersion)
        assertEquals("Legacy original", original.history.single().capture.originalText)
        assertEquals("Legacy reference", original.history.single().sources.single().title)
        assertEquals("Legacy concept", original.item.revision.title)
        assertTrue(original.item.tags.isEmpty())
        assertEquals(QUESTION, original.questions.single().question.id)
        assertEquals(22_000L, original.questions.single().schedule.dueEpochDay)
        assertEquals("legacy-review", learning.reviewHistory(QUESTION).single().id)
        assertEquals("Unfinished note", learning.loadDraft("legacy-draft")?.draft?.text)
        assertEquals("Draft prompt", learning.loadDraft("legacy-draft")?.questions?.single()?.prompt)
        assertEquals("20", learning.loadSetting("session-size")?.value)
        assertEquals(listOf(QUESTION), learning.loadSession("legacy-session")?.questionIds)
        assertEquals(1, learning.loadSession("legacy-session")?.session?.cursor)
        withContext(Dispatchers.IO) {
            val sqlite = database.openHelper.writableDatabase
            assertEquals(2, sqlite.version)
            sqlite.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        }

        val edit = LibraryEdit(
            CONCEPT, REVISION, 0, "tag-update", "Legacy concept", "Legacy body", listOf("Legacy"), 500,
        )
        assertEquals(WriteResult.APPLIED, library.save(edit))
        assertEquals(WriteResult.APPLIED, library.setLibraryState(CONCEPT, 1, archived = true, referenceOnly = false))

        reopen()

        val archived = library.search("legacy", archived = true).single()
        assertEquals(listOf("legacy"), archived.tags)
        assertEquals(REVISION, archived.revision.id)
        assertTrue(learning.eligibleQuestionIds().isEmpty())
        assertEquals("legacy-review", learning.reviewHistory(QUESTION).single().id)
    }

    private suspend fun approveNote() {
        val source = SourceEntity("textbook", "The field guide", null, "Chapter 2")
        val capture = CaptureEntity("capture", "typed", "Original study notes", 10)
        learning.createDraft(capture, DraftEntity("draft", capture.id, source.id, "Edited draft"), source)
        assertEquals(
            WriteResult.APPLIED,
            learning.approveDraft(
                DraftApproval(
                    "draft", 0, CONCEPT, null, REVISION, "Study note", "A first explanation", 20,
                    listOf(QuestionChange.NewQuestion(QUESTION, QUESTION_REVISION, "What moves?", "Sediment", 21_000)),
                ),
            ),
        )
    }

    private fun reviewWrite(id: String) = ReviewWrite(
        id, QUESTION, QUESTION_REVISION, 0, ReviewRating.GOOD, false, 30, 1,
        ScheduleUpdate(21_003, 1, 3, null),
    )

    private fun reopen() {
        database.close()
        database = MnemeDatabase.open(context, DATABASE_NAME)
    }

    private fun createLegacyDatabase() {
        val path = context.getDatabasePath(DATABASE_NAME)
        path.parentFile?.mkdirs()
        val schema = checkNotNull(javaClass.getResourceAsStream("/com.mneme.android.data.MnemeDatabase/1.json"))
            .bufferedReader()
            .use { JSONObject(it.readText()).getJSONObject("database") }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { sqlite ->
            sqlite.setForeignKeyConstraintsEnabled(true)
            sqlite.beginTransaction()
            try {
                val entities = schema.getJSONArray("entities")
                for (index in 0 until entities.length()) {
                    val entity = entities.getJSONObject(index)
                    val tableName = entity.getString("tableName")
                    sqlite.execSQL(entity.getString("createSql").replace(TABLE_PLACEHOLDER, tableName))
                    val indices = entity.optJSONArray("indices") ?: continue
                    for (i in 0 until indices.length()) {
                        sqlite.execSQL(indices.getJSONObject(i).getString("createSql").replace(TABLE_PLACEHOLDER, tableName))
                    }
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) sqlite.execSQL(setup.getString(i))
                seedLegacyRows(sqlite)
                sqlite.version = schema.getInt("version")
                sqlite.setTransactionSuccessful()
            } finally {
                sqlite.endTransaction()
            }
        }
    }

    private fun seedLegacyRows(sqlite: SQLiteDatabase) {
        sqlite.execSQL("INSERT INTO sources VALUES ('legacy-source', 'Legacy reference', NULL, 'Page 12')")
        sqlite.execSQL("INSERT INTO captures VALUES ('legacy-capture', 'typed', 'Legacy original', 10)")
        sqlite.execSQL("INSERT INTO captures VALUES ('legacy-draft-capture', 'typed', 'Pending original', 20)")
        sqlite.execSQL(
            "INSERT INTO drafts VALUES ('legacy-draft', 'legacy-draft-capture', 'legacy-source', 'Unfinished note', NULL, NULL, 0)",
        )
        sqlite.execSQL("INSERT INTO draft_questions VALUES ('legacy-draft', 0, 'Draft prompt', 'Draft answer')")
        sqlite.execSQL("INSERT INTO concepts VALUES (?, 10)", arrayOf(CONCEPT))
        sqlite.execSQL(
            "INSERT INTO concept_revisions VALUES (?, ?, 1, 'legacy-capture', 'Legacy concept', 'Legacy body', 10)",
            arrayOf(REVISION, CONCEPT),
        )
        sqlite.execSQL("INSERT INTO revision_sources VALUES (?, 'legacy-source')", arrayOf(REVISION))
        sqlite.execSQL("INSERT INTO questions VALUES (?, ?, 10, 0)", arrayOf(QUESTION, CONCEPT))
        sqlite.execSQL(
            "INSERT INTO question_revisions VALUES (?, ?, 1, ?, 'Prompt', 'Answer', 10)",
            arrayOf(QUESTION_REVISION, QUESTION, REVISION),
        )
        sqlite.execSQL("INSERT INTO question_schedules VALUES (?, 22000, 1, 3, NULL, 1)", arrayOf(QUESTION))
        sqlite.execSQL("INSERT INTO review_sessions VALUES ('legacy-session', 1, 1)")
        sqlite.execSQL("INSERT INTO review_session_questions VALUES ('legacy-session', 0, ?)", arrayOf(QUESTION))
        sqlite.execSQL(
            """
            INSERT INTO review_events
            VALUES ('legacy-review', ?, ?, 'GOOD', 0, 30, 1, 22000, 1, 3, NULL, 1, 'legacy-session', 1, 1)
            """.trimIndent(),
            arrayOf(QUESTION, QUESTION_REVISION),
        )
        sqlite.execSQL("INSERT INTO settings VALUES ('session-size', '20', 0)")
    }

    private companion object {
        const val DATABASE_NAME = "library-persistence-test.db"
        const val TABLE_PLACEHOLDER = "\${TABLE_NAME}"
        const val CONCEPT = "concept"
        const val REVISION = "concept-revision"
        const val QUESTION = "question"
        const val QUESTION_REVISION = "question-revision"
    }
}
