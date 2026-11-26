package com.mneme.android.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mneme.android.R
import com.mneme.android.data.ConceptRevisionSnapshot
import com.mneme.android.data.LibraryDetail
import com.mneme.android.data.LibraryItem
import java.text.DateFormat
import java.util.Date

private val PagePadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp)

@Composable
internal fun LibraryScreen(model: LibraryViewModel, modifier: Modifier = Modifier) {
    val state = model.state
    val listPosition = rememberLazyListState()
    val note = (state.detail as? LibraryLoad.Loaded)?.value
    val editor = state.editor
    var discardEdits by rememberSaveable { mutableStateOf(false) }
    val leaveEditor = {
        if (editor != null && note != null && editor != LibraryEditor.from(note)) {
            discardEdits = true
        } else {
            model.cancelEditing()
        }
    }

    LaunchedEffect(model) { model.enterLibrary() }
    BackHandler(enabled = state.selectedId != null) {
        when {
            state.working -> Unit
            editor != null -> leaveEditor()
            else -> model.closeNote()
        }
    }

    Box(modifier) {
        if (state.selectedId == null) {
            LibraryList(state, model, listPosition)
        } else {
            key(state.selectedId, editor != null) {
                when {
                    note != null && editor != null -> NoteEditor(note, editor, state, model, leaveEditor)
                    note != null -> NoteDetail(note, state, model)
                    else -> NoteUnavailable(state.detail, model)
                }
            }
        }
    }

    if (discardEdits && editor != null) {
        AlertDialog(
            onDismissRequest = { discardEdits = false },
            title = { Text(stringResource(R.string.library_discard_title)) },
            text = { Text(stringResource(R.string.library_discard_message)) },
            confirmButton = {
                TextButton(onClick = {
                    discardEdits = false
                    model.cancelEditing()
                }) { Text(stringResource(R.string.library_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { discardEdits = false }) {
                    Text(stringResource(R.string.library_continue_editing))
                }
            },
        )
    }
}

@Composable
private fun LibraryList(state: LibraryViewState, model: LibraryViewModel, position: LazyListState) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = position,
        contentPadding = PagePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            LibraryHeading(stringResource(R.string.library))
        }
        item {
            OutlinedTextField(
                value = state.search,
                onValueChange = model::setSearch,
                label = { Text(stringResource(R.string.library_search)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !state.archived,
                    onClick = { model.showArchived(false) },
                    label = { Text(stringResource(R.string.library_active)) },
                )
                FilterChip(
                    selected = state.archived,
                    onClick = { model.showArchived(true) },
                    label = { Text(stringResource(R.string.library_archived)) },
                )
            }
        }
        if (state.tags.isNotEmpty() || state.tag != null) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = state.tag == null,
                            onClick = { model.filterTag(null) },
                            label = { Text(stringResource(R.string.library_all_tags)) },
                        )
                    }
                    items(state.tags, key = { it }) { tag ->
                        FilterChip(
                            selected = state.tag == tag,
                            onClick = { model.filterTag(if (tag == state.tag) null else tag) },
                            label = { Text(tag, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        }
        when (val results = state.notes) {
            LibraryLoad.Loading -> item { LoadingLabel() }
            LibraryLoad.Failed, LibraryLoad.Missing -> item {
                FailureNotice(stringResource(R.string.library_load_failed), model::retryList)
            }
            is LibraryLoad.Loaded -> {
                val notes = results.value.filter { state.tag == null || state.tag in it.tags }
                if (notes.isEmpty()) {
                    item {
                        val message = when {
                            state.search.isNotBlank() || state.tag != null -> R.string.library_no_matches
                            state.archived -> R.string.library_no_archived
                            else -> R.string.library_no_notes
                        }
                        SupportingText(stringResource(message))
                    }
                }
                items(notes, key = { it.concept.id }) { note ->
                    NoteSummary(note, onOpen = { model.openNote(note.concept.id) })
                }
            }
        }
    }
}

@Composable
private fun NoteSummary(note: LibraryItem, onOpen: () -> Unit) {
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                note.revision.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                note.revision.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (note.tags.isNotEmpty()) {
                Text(
                    note.tags.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (note.concept.referenceOnly) {
                SupportingText(stringResource(R.string.library_reference_only))
            }
        }
    }
}

@Composable
private fun NoteDetail(note: LibraryDetail, state: LibraryViewState, model: LibraryViewModel) {
    val item = note.item
    val concept = item.concept
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PagePadding,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            TextButton(onClick = model::closeNote, enabled = !state.working) {
                Text(stringResource(R.string.library_back))
            }
            LibraryHeading(item.revision.title)
        }
        item {
            SelectionContainer {
                Text(item.revision.body, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (item.tags.isNotEmpty()) {
            item {
                SectionHeading(stringResource(R.string.library_tags))
                SupportingText(item.tags.joinToString(" · "))
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { model.startEditing(note) }, enabled = !state.working) {
                    Text(stringResource(R.string.library_edit))
                }
                OutlinedButton(
                    onClick = { model.setStatus(note, !concept.archived, concept.referenceOnly) },
                    enabled = !state.working,
                ) {
                    Text(stringResource(if (concept.archived) R.string.library_unarchive else R.string.library_archive))
                }
            }
        }
        item {
            val studyEnabled = !concept.referenceOnly
            Row(
                Modifier.fillMaxWidth().toggleable(
                    value = studyEnabled,
                    enabled = !state.working,
                    role = Role.Switch,
                    onValueChange = { model.setStatus(note, concept.archived, !it) },
                ).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.library_study_this_note), style = MaterialTheme.typography.titleMedium)
                    val status = when {
                        concept.archived -> R.string.library_archived_status
                        studyEnabled -> R.string.library_study_status
                        else -> R.string.library_reference_status
                    }
                    SupportingText(stringResource(status))
                }
                Switch(checked = studyEnabled, onCheckedChange = null, enabled = !state.working)
            }
        }
        if (state.working || state.problem != null) {
            item {
                WriteFeedback(state)
                if (state.problem == LibraryProblem.STALE) {
                    TextButton(onClick = model::retryNote) { Text(stringResource(R.string.library_reload_note)) }
                }
            }
        }
        note.history.firstOrNull()?.let { current ->
            item {
                HorizontalDivider(Modifier.padding(bottom = 16.dp))
                SourceEvidence(current)
            }
        }
        if (note.questions.isNotEmpty()) {
            item { SectionHeading(stringResource(R.string.library_questions)) }
            items(note.questions, key = { "question-${it.question.id}" }) { question ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(question.revision.prompt, style = MaterialTheme.typography.titleSmall)
                            Text(question.revision.answer, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (question.question.retired) SupportingText(stringResource(R.string.library_retired))
                }
            }
        }
        item {
            HorizontalDivider(Modifier.padding(bottom = 16.dp))
            SectionHeading(stringResource(R.string.library_history))
        }
        items(note.history, key = { "revision-${it.revision.id}" }) { snapshot ->
            RevisionEntry(snapshot, snapshot.revision.id == item.revision.id)
        }
    }
}

@Composable
private fun NoteEditor(
    note: LibraryDetail,
    editor: LibraryEditor,
    state: LibraryViewState,
    model: LibraryViewModel,
    onCancel: () -> Unit,
) {
    val editable = !state.working
    val validQuestions = editor.questions.all { it.prompt.isNotBlank() && it.answer.isNotBlank() }
    val changed = editor != LibraryEditor.from(note)
    val valid = editor.title.isNotBlank() && editor.body.isNotBlank() && validQuestions
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PagePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            TextButton(onClick = onCancel, enabled = editable) { Text(stringResource(R.string.library_cancel_edit)) }
            LibraryHeading(stringResource(R.string.library_edit))
        }
        item {
            OutlinedTextField(
                value = editor.title,
                onValueChange = { model.changeEditor(editor.copy(title = it)) },
                label = { Text(stringResource(R.string.library_title_field)) },
                singleLine = true,
                enabled = editable,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = editor.body,
                onValueChange = { model.changeEditor(editor.copy(body = it)) },
                label = { Text(stringResource(R.string.library_body_field)) },
                minLines = 4,
                maxLines = 12,
                enabled = editable,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = editor.tags,
                onValueChange = { model.changeEditor(editor.copy(tags = it)) },
                label = { Text(stringResource(R.string.library_tags)) },
                supportingText = { Text(stringResource(R.string.library_tag_hint)) },
                maxLines = 3,
                enabled = editable,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (editor.questions.isNotEmpty()) {
            item {
                SectionHeading(stringResource(R.string.library_question_wording))
                SupportingText(stringResource(R.string.library_question_wording_hint))
            }
            items(editor.questions, key = { it.id }) { question ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = question.prompt,
                        onValueChange = { changeQuestion(model, editor, question.copy(prompt = it)) },
                        label = { Text(stringResource(R.string.library_question_field)) },
                        maxLines = 6,
                        enabled = editable,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = question.answer,
                        onValueChange = { changeQuestion(model, editor, question.copy(answer = it)) },
                        label = { Text(stringResource(R.string.library_answer_field)) },
                        maxLines = 6,
                        enabled = editable,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WriteFeedback(state, editing = true)
                Button(
                    enabled = editable && valid && changed && state.problem != LibraryProblem.STALE,
                    onClick = { model.saveNote(note, editor) },
                ) { Text(stringResource(R.string.library_save)) }
            }
        }
    }
}

private fun changeQuestion(model: LibraryViewModel, editor: LibraryEditor, question: LibraryQuestionEdit) {
    model.changeEditor(editor.copy(questions = editor.questions.map { if (it.id == question.id) question else it }))
}

@Composable
private fun NoteUnavailable(detail: LibraryLoad<LibraryDetail>, model: LibraryViewModel) {
    Column(
        Modifier.fillMaxSize().padding(PagePadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = model::closeNote) { Text(stringResource(R.string.library_back)) }
        when (detail) {
            LibraryLoad.Failed -> FailureNotice(stringResource(R.string.library_note_failed), model::retryNote)
            LibraryLoad.Missing -> SupportingText(stringResource(R.string.library_note_missing))
            else -> LoadingLabel()
        }
    }
}

@Composable
private fun SourceEvidence(snapshot: ConceptRevisionSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeading(stringResource(R.string.library_original))
        val original = snapshot.capture.originalText
        if (original != null) {
            SelectionContainer { Text(original) }
        } else {
            SupportingText(stringResource(R.string.library_original_unavailable))
        }
        if (snapshot.sources.isNotEmpty()) {
            SectionHeading(stringResource(R.string.library_sources))
            snapshot.sources.forEach { source ->
                val lines = listOfNotNull(source.title, source.link, source.locator).filter(String::isNotBlank)
                if (lines.isNotEmpty()) {
                    SelectionContainer { Text(lines.joinToString("\n")) }
                }
            }
        }
    }
}

@Composable
private fun RevisionEntry(snapshot: ConceptRevisionSnapshot, current: Boolean) {
    var expanded by rememberSaveable(snapshot.revision.id) { mutableStateOf(false) }
    val time = remember(snapshot.revision.createdAt) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(snapshot.revision.createdAt))
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.padding(horizontal = 8.dp)) {
                Text(
                    stringResource(
                        if (current) R.string.library_revision_current else R.string.library_revision_number,
                        snapshot.revision.revisionNumber,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
                SupportingText(time)
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.library_hide_revision else R.string.library_show_revision))
            }
            if (expanded) {
                Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(snapshot.revision.title, style = MaterialTheme.typography.titleMedium)
                            Text(snapshot.revision.body)
                        }
                    }
                    SourceEvidence(snapshot)
                }
            }
        }
    }
}

@Composable
private fun WriteFeedback(state: LibraryViewState, editing: Boolean = false) {
    val message = when {
        state.working -> R.string.library_saving
        state.problem == LibraryProblem.STALE -> {
            if (editing) R.string.library_stale_edit else R.string.library_stale_status
        }
        state.problem == LibraryProblem.INVALID_EDIT -> R.string.library_invalid_edit
        state.problem == LibraryProblem.WRITE_FAILED -> R.string.library_write_failed
        else -> return
    }
    Text(
        stringResource(message),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (state.working) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun FailureNotice(message: String, onRetry: () -> Unit) {
    Text(
        message,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
    )
    OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.library_retry)) }
}

@Composable
private fun LoadingLabel() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        SupportingText(stringResource(R.string.library_loading))
    }
}

@Composable
private fun LibraryHeading(text: String) {
    Text(text, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
}

@Composable
private fun SectionHeading(text: String) {
    Text(text, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun SupportingText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
