package com.mneme.android.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mneme.android.data.LibraryDetail
import com.mneme.android.data.LibraryEdit
import com.mneme.android.data.LibraryItem
import com.mneme.android.data.LibraryRepository
import com.mneme.android.data.QuestionChange
import com.mneme.android.data.WriteResult
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal sealed interface LibraryLoad<out T> {
    data object Loading : LibraryLoad<Nothing>
    data object Failed : LibraryLoad<Nothing>
    data object Missing : LibraryLoad<Nothing>
    data class Loaded<T>(val value: T) : LibraryLoad<T>
}

internal enum class LibraryProblem {
    WRITE_FAILED,
    INVALID_EDIT,
    STALE,
}

internal data class LibraryQuestionEdit(
    val id: String,
    val prompt: String,
    val answer: String,
)

internal data class LibraryEditor(
    val title: String,
    val body: String,
    val tags: String,
    val questions: List<LibraryQuestionEdit>,
) {
    companion object {
        fun from(note: LibraryDetail) = LibraryEditor(
            title = note.item.revision.title,
            body = note.item.revision.body,
            tags = note.item.tags.joinToString(", "),
            questions = note.questions.filterNot { it.question.retired }.map {
                LibraryQuestionEdit(it.question.id, it.revision.prompt, it.revision.answer)
            },
        )
    }
}

internal data class LibraryViewState(
    val search: String = "",
    val archived: Boolean = false,
    val tag: String? = null,
    val tags: List<String> = emptyList(),
    val notes: LibraryLoad<List<LibraryItem>> = LibraryLoad.Loading,
    val selectedId: String? = null,
    val detail: LibraryLoad<LibraryDetail> = LibraryLoad.Loading,
    val editor: LibraryEditor? = null,
    val working: Boolean = false,
    val problem: LibraryProblem? = null,
)

internal class LibraryViewModel(private val repository: LibraryRepository) : ViewModel() {
    var state by mutableStateOf(LibraryViewState())
        private set

    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var tagsLoaded = false

    fun enterLibrary() {
        refreshList()
        if (state.editor == null && !state.working) state.selectedId?.let(::loadDetail)
    }

    fun onLibraryReplaced() {
        detailJob?.cancel()
        tagsLoaded = false
        state = LibraryViewState()
        refreshList()
    }

    fun setSearch(search: String) {
        state = state.copy(search = search)
        refreshList(reloadTags = false, typing = true)
    }

    fun showArchived(archived: Boolean) {
        if (archived == state.archived) return
        tagsLoaded = false
        state = state.copy(archived = archived, tag = null, tags = emptyList())
        refreshList()
    }

    fun filterTag(tag: String?) {
        state = state.copy(tag = tag)
    }

    fun retryList() = refreshList()

    fun openNote(id: String) {
        state = state.copy(selectedId = id, editor = null, problem = null)
        loadDetail(id)
    }

    fun retryNote() {
        state.selectedId?.let(::openNote)
    }

    fun closeNote() {
        if (state.working) return
        detailJob?.cancel()
        state = state.copy(
            selectedId = null,
            detail = LibraryLoad.Loading,
            editor = null,
            problem = null,
        )
    }

    fun startEditing(note: LibraryDetail) {
        state = state.copy(editor = LibraryEditor.from(note), problem = null)
    }

    fun changeEditor(editor: LibraryEditor) {
        state = state.copy(editor = editor)
    }

    fun cancelEditing() {
        val reload = state.problem == LibraryProblem.STALE
        state = state.copy(editor = null, problem = null)
        if (reload) state.selectedId?.let(::loadDetail)
    }

    fun saveNote(note: LibraryDetail, editor: LibraryEditor) {
        val concept = note.item.concept
        val originalQuestions = note.questions.associateBy { it.question.id }
        val wordingChanges = editor.questions.mapNotNull {
            val original = originalQuestions.getValue(it.id).revision
            if (it.prompt == original.prompt && it.answer == original.answer) null
            else QuestionChange.EditWording(it.id, newId(), it.prompt, it.answer)
        }
        val edit = LibraryEdit(
            conceptId = concept.id,
            expectedRevisionId = note.item.revision.id,
            expectedLibraryVersion = concept.libraryVersion,
            revisionId = newId(),
            title = editor.title,
            body = editor.body,
            tags = editor.tags.split(',').map(String::trim).filter(String::isNotEmpty),
            editedAt = System.currentTimeMillis(),
            wordingChanges = wordingChanges,
        )
        write(concept.id) { repository.save(edit) }
    }

    fun setStatus(note: LibraryDetail, archived: Boolean, referenceOnly: Boolean) {
        val concept = note.item.concept
        write(concept.id) {
            repository.setLibraryState(concept.id, concept.libraryVersion, archived, referenceOnly)
        }
    }

    private fun refreshList(reloadTags: Boolean = true, typing: Boolean = false) {
        searchJob?.cancel()
        val search = state.search
        val archived = state.archived
        state = state.copy(notes = LibraryLoad.Loading)
        searchJob = viewModelScope.launch {
            try {
                if (typing) delay(150)
                val notes = repository.search(search, archived)
                val catalog = when {
                    search.isBlank() -> notes
                    reloadTags || !tagsLoaded -> repository.search("", archived)
                    else -> null
                }
                val tags = catalog?.flatMap(LibraryItem::tags)?.distinct()?.sorted() ?: state.tags
                tagsLoaded = true
                state = state.copy(notes = LibraryLoad.Loaded(notes), tags = tags)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                state = state.copy(notes = LibraryLoad.Failed)
            }
        }
    }

    private fun loadDetail(id: String) {
        detailJob?.cancel()
        state = state.copy(detail = LibraryLoad.Loading)
        detailJob = viewModelScope.launch {
            val detail = try {
                repository.load(id)?.let { LibraryLoad.Loaded(it) } ?: LibraryLoad.Missing
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                LibraryLoad.Failed
            }
            state = state.copy(detail = detail)
        }
    }

    private fun write(conceptId: String, operation: suspend () -> WriteResult) {
        if (state.working) return
        state = state.copy(working = true, problem = null)
        viewModelScope.launch {
            val problem = try {
                if (operation() == WriteResult.STALE) LibraryProblem.STALE else null
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: IllegalArgumentException) {
                LibraryProblem.INVALID_EDIT
            } catch (_: Exception) {
                LibraryProblem.WRITE_FAILED
            }
            if (problem == null) {
                state = state.copy(working = false, editor = null)
                refreshList()
                if (state.selectedId == conceptId) loadDetail(conceptId)
            } else {
                state = state.copy(working = false, problem = problem)
            }
        }
    }

    private fun newId(): String = UUID.randomUUID().toString()
}
