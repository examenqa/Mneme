package com.mneme.android.data

import androidx.room.withTransaction

data class LibraryItem(
    val concept: ConceptEntity,
    val revision: ConceptRevisionEntity,
    val tags: List<String>,
)

data class LibraryDetail(
    val item: LibraryItem,
    val history: List<ConceptRevisionSnapshot>,
    val questions: List<QuestionSnapshot>,
)

data class LibraryEdit(
    val conceptId: String,
    val expectedRevisionId: String,
    val expectedLibraryVersion: Long,
    val revisionId: String,
    val title: String,
    val body: String,
    val tags: List<String>,
    val editedAt: Long,
    val wordingChanges: List<QuestionChange.EditWording> = emptyList(),
)

class LibraryRepository(private val database: MnemeDatabase) {
    private val dao = database.learningDao()
    private val learning = LearningRepository(database)

    suspend fun search(query: String, archived: Boolean): List<LibraryItem> = database.withTransaction {
        val term = query.trim()
        val concepts = dao.libraryConcepts(archived).associateBy(ConceptEntity::id)
        val tags = dao.libraryTags(archived).groupBy(ConceptTagEntity::conceptId, ConceptTagEntity::name)
        dao.libraryRevisions(archived)
            .map { revision ->
                LibraryItem(concepts.getValue(revision.conceptId), revision, tags[revision.conceptId].orEmpty())
            }
            .filter { item ->
                term.isEmpty() || item.revision.title.contains(term, ignoreCase = true) ||
                    item.revision.body.contains(term, ignoreCase = true) ||
                    item.tags.any { it.contains(term, ignoreCase = true) }
            }
    }

    suspend fun load(conceptId: String): LibraryDetail? = database.withTransaction {
        val concept = dao.getConcept(conceptId) ?: return@withTransaction null
        val revisions = dao.conceptRevisions(conceptId).asReversed()
        val current = revisions.firstOrNull() ?: return@withTransaction null
        LibraryDetail(
            item = LibraryItem(concept, current, dao.conceptTags(conceptId).map(ConceptTagEntity::name)),
            history = revisions.map { learning.loadRevision(it) },
            questions = dao.conceptQuestions(conceptId).map { learning.loadQuestion(it) },
        )
    }

    suspend fun save(edit: LibraryEdit): WriteResult {
        require(edit.title.isNotBlank() && edit.body.isNotBlank()) { "Enter a title and note before saving." }
        val tags = normalizedLibraryTags(edit.tags)
        require(edit.wordingChanges.distinctBy(QuestionChange.EditWording::questionId).size == edit.wordingChanges.size)
        return database.withTransaction {
            val concept = dao.getConcept(edit.conceptId) ?: return@withTransaction WriteResult.STALE
            val current = dao.currentConceptRevision(edit.conceptId) ?: return@withTransaction WriteResult.STALE
            if (concept.libraryVersion != edit.expectedLibraryVersion || current.id != edit.expectedRevisionId) {
                return@withTransaction WriteResult.STALE
            }

            val wordingChanged = edit.wordingChanges.isNotEmpty()
            val noteChanged = current.title != edit.title || current.body != edit.body
            val tagsChanged = dao.conceptTags(edit.conceptId).map(ConceptTagEntity::name).toSet() != tags.toSet()
            if (!wordingChanged && !noteChanged && !tagsChanged) return@withTransaction WriteResult.ALREADY_APPLIED

            if (wordingChanged || noteChanged) {
                require(isValidLearningText(edit.title, MAX_LEARNING_TITLE_LENGTH) &&
                    isValidLearningText(edit.body, MAX_LEARNING_TEXT_LENGTH)) {
                    "The title or note is too long or contains an unsupported character."
                }
                val revision = current.copy(
                    id = edit.revisionId,
                    revisionNumber = current.revisionNumber + 1,
                    title = edit.title,
                    body = edit.body,
                    createdAt = edit.editedAt,
                )
                dao.insertConceptRevision(revision)
                dao.insertRevisionSources(dao.revisionSources(current.id).map { it.copy(revisionId = revision.id) })
                edit.wordingChanges.forEach { learning.editQuestionWording(revision, it) }
            }
            if (tagsChanged) {
                dao.deleteConceptTags(edit.conceptId)
                dao.insertConceptTags(tags.map { ConceptTagEntity(edit.conceptId, it) })
            }
            check(dao.updateConcept(concept.copy(libraryVersion = concept.libraryVersion + 1)) == 1)
            WriteResult.APPLIED
        }
    }

    suspend fun setLibraryState(
        conceptId: String,
        expectedLibraryVersion: Long,
        archived: Boolean,
        referenceOnly: Boolean,
    ): WriteResult = database.withTransaction {
        val concept = dao.getConcept(conceptId) ?: return@withTransaction WriteResult.STALE
        if (concept.libraryVersion != expectedLibraryVersion) return@withTransaction WriteResult.STALE
        if (concept.archived == archived && concept.referenceOnly == referenceOnly) {
            return@withTransaction WriteResult.ALREADY_APPLIED
        }
        val updated = concept.copy(
            archived = archived,
            referenceOnly = referenceOnly,
            libraryVersion = concept.libraryVersion + 1,
        )
        check(dao.updateConcept(updated) == 1)
        WriteResult.APPLIED
    }
}

internal fun normalizedLibraryTags(values: List<String>): List<String> {
    val tags = values.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().sorted()
    require(tags.size <= 20) { "Use up to 20 tags per note." }
    require(tags.all { tag -> isValidLearningText(tag, 64) && tag.none { it == ',' || it.isISOControl() } }) {
        "Tags can have up to 64 characters. Remove commas or unsupported characters."
    }
    return tags
}

internal const val MAX_LEARNING_TITLE_LENGTH = 16_384
internal const val MAX_LEARNING_TEXT_LENGTH = 262_144
internal const val MAX_LEARNING_ANSWER_LENGTH = 65_536

internal fun isValidLearningText(value: String, maxLength: Int): Boolean {
    if (value.length > maxLength) return false
    var index = 0
    while (index < value.length) {
        val character = value[index++]
        if (character.isHighSurrogate()) {
            if (index == value.length || !value[index++].isLowSurrogate()) return false
        } else {
            val allowedControl = character == '\n' || character == '\r' || character == '\t'
            if (character.isLowSurrogate() || (character.isISOControl() && !allowedControl)) return false
        }
    }
    return true
}
