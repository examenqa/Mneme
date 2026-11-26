package com.mneme.android.capture

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mneme.android.R
import com.mneme.android.data.CaptureForm
import com.mneme.android.data.CaptureQuestion
import com.mneme.android.data.CaptureValidationProblem
import com.mneme.android.data.MAX_CAPTURE_QUESTIONS

private val CapturePadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp)

@Composable
internal fun CaptureScreen(model: CaptureViewModel, modifier: Modifier = Modifier) {
    val state = model.state
    val focus = LocalFocusManager.current
    val isEditor = state.page != CapturePage.DRAFTS
    val back = {
        if (!model.state.working && model.state.problem != CaptureProblem.STALE) {
            focus.clearFocus()
            model.back()
        }
    }
    LaunchedEffect(model) { model.enterCapture() }
    BackHandler(enabled = isEditor, onBack = back)

    key(state.page, state.draftId) {
        if (isEditor) {
            DraftEditor(state, model, back, modifier.imePadding())
        } else {
            CaptureDraftList(state, model, modifier)
        }
    }
}

@Composable
private fun CaptureDraftList(state: CaptureViewState, model: CaptureViewModel, modifier: Modifier) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = CapturePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            CaptureHeading(R.string.capture)
        }
        if (state.approvalReceipt) {
            item { StatusText(R.string.capture_approved) }
        }
        item {
            Button(onClick = model::startDraft, enabled = !state.working && !state.loading) {
                Text(stringResource(R.string.capture_new_draft))
            }
        }
        if (state.loading || state.working) {
            item {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                StatusText(R.string.capture_loading)
            }
        } else if (state.problem != null) {
            item {
                StatusText(state.problem.message(), isError = true)
                TextButton(onClick = model::retry) { Text(stringResource(R.string.capture_retry)) }
            }
        } else if (state.drafts.isEmpty()) {
            item { SupportingText(R.string.capture_no_drafts) }
        }
        if (state.drafts.isNotEmpty()) {
            item { SectionTitle(R.string.capture_saved_drafts) }
            items(state.drafts, key = { it.id }) { draft ->
                Card(
                    onClick = { model.openDraft(draft.id) },
                    enabled = !state.working && !state.loading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            draft.label.ifBlank { stringResource(R.string.capture_draft_untitled) },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (draft.previewReady) SupportingText(R.string.capture_draft_ready)
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftEditor(
    state: CaptureViewState,
    model: CaptureViewModel,
    back: () -> Unit,
    modifier: Modifier,
) {
    val preview = state.page == CapturePage.PREVIEW
    val focus = LocalFocusManager.current
    val canLeave = !state.working && state.problem != CaptureProblem.STALE
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var confirmReload by rememberSaveable { mutableStateOf(false) }
    val edit: ((CaptureForm) -> CaptureForm) -> Unit = { update ->
        val current = model.state
        if (current.draftId == state.draftId && current.page == state.page) {
            model.edit(update(current.form))
        }
    }

    Column(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = CapturePadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                TextButton(onClick = back, enabled = canLeave) {
                    Text(stringResource(if (preview) R.string.capture_back_to_input else R.string.capture_back_to_drafts))
                }
                CaptureHeading(if (preview) R.string.capture_preview else R.string.capture_input_heading)
            }
            if (preview) {
                previewFields(state, edit)
            } else {
                explanationFields(state, edit)
            }
            if (state.problem != CaptureProblem.STALE &&
                (state.saveState != CaptureSaveState.NOT_SAVED || state.hasChanges)
            ) {
                item {
                    TextButton(onClick = { confirmDiscard = true }, enabled = !state.working) {
                        Text(stringResource(R.string.capture_discard), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        HorizontalDivider()
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DraftStatus(state, model::retry, { confirmReload = true })
            Button(
                onClick = {
                    focus.clearFocus()
                    if (preview) model.approve() else model.preview()
                },
                enabled = canLeave,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (preview) R.string.capture_approve else R.string.capture_preview))
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.capture_discard_heading)) },
            text = { Text(stringResource(R.string.capture_discard_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    focus.clearFocus()
                    model.discard()
                }, enabled = canLeave) {
                    Text(stringResource(R.string.capture_discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(stringResource(R.string.capture_keep_draft))
                }
            },
        )
    }
    if (confirmReload) {
        AlertDialog(
            onDismissRequest = { confirmReload = false },
            title = { Text(stringResource(R.string.capture_reload)) },
            text = { Text(stringResource(R.string.capture_reload_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReload = false
                    model.reloadSavedDraft()
                }, enabled = !state.working) {
                    Text(stringResource(R.string.capture_reload))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReload = false }) {
                    Text(stringResource(R.string.capture_keep_editing))
                }
            },
        )
    }
}

private fun LazyListScope.explanationFields(
    state: CaptureViewState,
    edit: ((CaptureForm) -> CaptureForm) -> Unit,
) {
    val form = state.form
    val original = state.originalExplanation
    if (original == null) {
        item {
            SupportingText(R.string.capture_original_boundary)
            CaptureField(
                value = form.explanation,
                onChange = { value -> edit { it.copy(explanation = value) } },
                label = stringResource(R.string.capture_explanation_field),
                enabled = !state.working,
                isError = state.validation == CaptureValidationProblem.EXPLANATION_REQUIRED,
                minLines = 5,
            )
        }
    } else {
        item {
            SectionTitle(R.string.capture_original_heading)
            SelectionContainer { Text(original, style = MaterialTheme.typography.bodyLarge) }
        }
    }
    item {
        SectionTitle(R.string.capture_source_heading)
    }
    val sourceEnabled = !state.working &&
        (form.explanation.isNotBlank() || state.saveState != CaptureSaveState.NOT_SAVED)
    item {
        CaptureField(
            form.sourceTitle,
            { value -> edit { it.copy(sourceTitle = value) } },
            stringResource(R.string.capture_source_title),
            sourceEnabled,
            singleLine = true,
        )
    }
    item {
        CaptureField(
            form.sourceLink,
            { value -> edit { it.copy(sourceLink = value) } },
            stringResource(R.string.capture_source_link),
            sourceEnabled,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
    }
    item {
        CaptureField(
            form.sourceLocator,
            { value -> edit { it.copy(sourceLocator = value) } },
            stringResource(R.string.capture_source_locator),
            sourceEnabled,
            singleLine = true,
        )
    }
}

private fun LazyListScope.previewFields(
    state: CaptureViewState,
    edit: ((CaptureForm) -> CaptureForm) -> Unit,
) {
    val form = state.form
    state.originalExplanation?.let { original ->
        item {
            var showingOriginal by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { showingOriginal = !showingOriginal }) {
                Text(stringResource(if (showingOriginal) R.string.capture_preview_hide_original else R.string.capture_preview_original))
            }
            if (showingOriginal) SelectionContainer { Text(original, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    item {
        CaptureField(
            value = form.noteTitle.orEmpty(),
            onChange = { value -> edit { it.copy(noteTitle = value) } },
            label = stringResource(R.string.capture_note_title),
            enabled = !state.working,
            isError = state.validation == CaptureValidationProblem.TITLE_REQUIRED,
            singleLine = true,
        )
    }
    item {
        CaptureField(
            value = form.noteBody.orEmpty(),
            onChange = { value -> edit { it.copy(noteBody = value) } },
            label = stringResource(R.string.capture_note_body),
            enabled = !state.working,
            isError = state.validation == CaptureValidationProblem.NOTE_REQUIRED,
            minLines = 5,
        )
    }
    val source = listOf(form.sourceTitle, form.sourceLink, form.sourceLocator).filter(String::isNotBlank)
    if (source.isNotEmpty()) {
        item {
            SectionTitle(R.string.capture_source_heading)
            SelectionContainer { Text(source.joinToString("\n"), style = MaterialTheme.typography.bodyMedium) }
        }
    }
    item {
        SectionTitle(R.string.capture_questions_heading)
        if (form.questions.isEmpty()) SupportingText(R.string.capture_questions_empty)
    }
    itemsIndexed(form.questions) { index, question ->
        val focus = LocalFocusManager.current
        val incomplete = state.validation == CaptureValidationProblem.INCOMPLETE_QUESTION
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CaptureField(
                value = question.prompt,
                onChange = { value ->
                    edit { it.updateQuestion(index, form.questions.size) { row -> row.copy(prompt = value) } }
                },
                label = stringResource(R.string.capture_question_number, index + 1),
                enabled = !state.working,
                isError = incomplete && question.prompt.isBlank(),
                minLines = 2,
            )
            CaptureField(
                value = question.answer,
                onChange = { value ->
                    edit { it.updateQuestion(index, form.questions.size) { row -> row.copy(answer = value) } }
                },
                label = stringResource(R.string.capture_answer_field),
                enabled = !state.working,
                isError = incomplete && question.answer.isBlank(),
                minLines = 2,
            )
            TextButton(
                onClick = {
                    focus.clearFocus()
                    edit { current ->
                        if (current.questions.size != form.questions.size) current
                        else current.copy(questions = current.questions.toMutableList().apply { removeAt(index) })
                    }
                },
                enabled = !state.working,
            ) {
                Text(stringResource(R.string.capture_remove_question, index + 1))
            }
        }
    }
    item {
        OutlinedButton(
            onClick = {
                edit {
                    if (it.questions.size >= MAX_CAPTURE_QUESTIONS) it
                    else it.copy(questions = it.questions + CaptureQuestion())
                }
            },
            enabled = !state.working && form.questions.size < MAX_CAPTURE_QUESTIONS,
        ) {
            Text(stringResource(R.string.capture_add_question))
        }
    }
}

private fun CaptureForm.updateQuestion(
    index: Int,
    displayedCount: Int,
    update: (CaptureQuestion) -> CaptureQuestion,
): CaptureForm {
    if (questions.size != displayedCount) return this
    return copy(questions = questions.toMutableList().apply { this[index] = update(this[index]) })
}

@Composable
private fun DraftStatus(state: CaptureViewState, retry: () -> Unit, reload: () -> Unit) {
    val problem = state.problem
    val validation = state.validation
    val saving = state.working || state.saveState == CaptureSaveState.SAVING
    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())

    if (validation != null) {
        StatusText(validation.message(), isError = true)
    } else if (problem != null) {
        StatusText(problem.message(), isError = true)
    } else {
        val status = when {
            state.working -> R.string.capture_applying
            saving -> R.string.capture_saving
            state.saveState == CaptureSaveState.SAVED -> R.string.capture_saved
            else -> R.string.capture_not_saved
        }
        StatusText(status)
    }
    val canRetrySave = problem == CaptureProblem.WRITE_FAILED && state.hasChanges
    if (!state.working && (problem == CaptureProblem.STALE || canRetrySave)) {
        TextButton(onClick = if (problem == CaptureProblem.STALE) reload else retry) {
            Text(stringResource(if (problem == CaptureProblem.STALE) R.string.capture_reload else R.string.capture_retry))
        }
    }
}

@Composable
private fun CaptureField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    isError: Boolean = false,
    singleLine: Boolean = false,
    minLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        enabled = enabled,
        isError = isError,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = if (singleLine) 1 else 10,
        keyboardOptions = keyboardOptions,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CaptureHeading(@StringRes title: Int) {
    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
}

@Composable
private fun SectionTitle(@StringRes title: Int) {
    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun SupportingText(@StringRes message: Int) {
    Text(
        stringResource(message),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun StatusText(@StringRes message: Int, isError: Boolean = false) {
    Text(
        stringResource(message),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@StringRes
private fun CaptureProblem.message() = when (this) {
    CaptureProblem.READ_FAILED -> R.string.capture_load_failed
    CaptureProblem.WRITE_FAILED -> R.string.capture_write_failed
    CaptureProblem.STALE -> R.string.capture_stale
    CaptureProblem.MISSING -> R.string.capture_missing
}

@StringRes
private fun CaptureValidationProblem.message() = when (this) {
    CaptureValidationProblem.EXPLANATION_REQUIRED -> R.string.capture_explanation_required
    CaptureValidationProblem.TITLE_REQUIRED -> R.string.capture_title_required
    CaptureValidationProblem.NOTE_REQUIRED -> R.string.capture_note_required
    CaptureValidationProblem.INCOMPLETE_QUESTION -> R.string.capture_question_incomplete
    CaptureValidationProblem.LIMITS -> R.string.capture_input_limits
}
