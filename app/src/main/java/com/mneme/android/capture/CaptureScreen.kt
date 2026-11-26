package com.mneme.android.capture

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import com.mneme.android.proposal.NoteProposal
import com.mneme.android.proposal.ProposalEvidence
import com.mneme.android.speech.SpeechOutcome
import com.mneme.android.speech.SpeechPhase
import com.mneme.android.speech.SpeechState
import java.util.Locale

private val CapturePadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp)

@Composable
internal fun CaptureScreen(
    model: CaptureViewModel,
    modifier: Modifier = Modifier,
    speech: SpeechState,
    onStartSpeech: () -> Unit,
    onStopSpeech: () -> Unit,
    onCancelSpeech: () -> Unit,
) {
    val state = model.state
    val focus = LocalFocusManager.current
    val isEditor = state.page != CapturePage.DRAFTS
    val speechActive = speech.phase != SpeechPhase.IDLE
    var confirmUnsavedDiscard by rememberSaveable { mutableStateOf(false) }
    val back = {
        if (!model.state.working && model.state.problem != CaptureProblem.STALE) {
            focus.clearFocus()
            model.back()
        }
    }
    LaunchedEffect(model) { model.enterCapture() }
    BackHandler(enabled = isEditor || speechActive || state.speechSaving || state.speechSaveFailed) {
        when {
            speechActive -> onCancelSpeech()
            state.speechSaveFailed -> confirmUnsavedDiscard = true
            !state.speechSaving -> back()
        }
    }

    key(state.page, state.draftId) {
        if (isEditor) {
            DraftEditor(state, model, back, modifier.imePadding())
        } else {
            CaptureDraftList(state, model, speech, onStartSpeech, onStopSpeech, onCancelSpeech, {
                confirmUnsavedDiscard = true
            }, modifier)
        }
    }
    if (confirmUnsavedDiscard && state.speechSaveFailed) {
        AlertDialog(
            onDismissRequest = { confirmUnsavedDiscard = false },
            title = { Text(stringResource(R.string.capture_speech_discard_unsaved)) },
            text = { Text(stringResource(R.string.capture_speech_discard_unsaved_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnsavedDiscard = false
                    model.discardUnsavedSpeech()
                }) { Text(stringResource(R.string.capture_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnsavedDiscard = false }) {
                    Text(stringResource(R.string.capture_keep_editing))
                }
            },
        )
    }
}

@Composable
private fun CaptureDraftList(
    state: CaptureViewState,
    model: CaptureViewModel,
    speech: SpeechState,
    onStartSpeech: () -> Unit,
    onStopSpeech: () -> Unit,
    onCancelSpeech: () -> Unit,
    onDiscardUnsaved: () -> Unit,
    modifier: Modifier,
) {
    val speechActive = speech.phase != SpeechPhase.IDLE
    val speechNotice = speech.outcome?.message()
    val canOpenDraft = !state.working && !state.loading &&
        !speechActive && !state.speechSaving && !state.speechSaveFailed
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!speechActive && !state.speechSaving && !state.speechSaveFailed) {
                    speechNotice?.let { StatusText(it) }
                    if (speech.outcome == SpeechOutcome.LANGUAGE_UNAVAILABLE) {
                        SpeechLanguage(speech.languageTag)
                    }
                    Button(onClick = model::startDraft, enabled = canOpenDraft) {
                        Text(stringResource(
                            if (speechNotice == null) R.string.capture_new_draft else R.string.capture_speech_type_instead,
                        ))
                    }
                    OutlinedButton(onClick = onStartSpeech, enabled = canOpenDraft) {
                        Text(stringResource(R.string.capture_new_spoken_draft))
                    }
                    SupportingText(R.string.capture_speech_privacy)
                } else {
                    SpeechCaptureStatus(
                        speech, state.unsavedSpeechText, onStopSpeech, onCancelSpeech,
                        model::retrySpeechSave, onDiscardUnsaved,
                    )
                }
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
        } else if (state.drafts.isEmpty() && speechNotice == null &&
            !speechActive && !state.speechSaving && !state.speechSaveFailed
        ) {
            item { SupportingText(R.string.capture_no_drafts) }
        }
        if (state.drafts.isNotEmpty()) {
            item { SectionTitle(R.string.capture_saved_drafts) }
            items(state.drafts, key = { it.id }) { draft ->
                Card(
                    onClick = { model.openDraft(draft.id) },
                    enabled = canOpenDraft,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            draft.label.ifBlank { stringResource(R.string.capture_draft_untitled) },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (draft.speechIncomplete) SupportingText(R.string.capture_spoken_draft_incomplete)
                        if (draft.previewReady) SupportingText(R.string.capture_draft_ready)
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeechCaptureStatus(
    speech: SpeechState,
    unsavedText: String?,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDiscardUnsaved: () -> Unit,
) {
    val activeStatus = speech.phase.message()
    if (activeStatus != null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        StatusText(activeStatus)
        SpeechLanguage(speech.languageTag)
        if (speech.phase == SpeechPhase.LISTENING) {
            SupportingText(R.string.capture_speech_listening_limit)
            Button(onClick = onStop) { Text(stringResource(R.string.capture_speech_stop)) }
        }
        OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.capture_speech_cancel)) }
        if (speech.phase == SpeechPhase.LISTENING || speech.phase == SpeechPhase.TRANSCRIBING) {
            SupportingText(R.string.capture_speech_cancel_hint)
        }
    } else if (unsavedText != null) {
        StatusText(R.string.capture_speech_save_failed, isError = true)
        SelectionContainer { Text(unsavedText) }
        TextButton(onClick = onRetry) { Text(stringResource(R.string.capture_retry)) }
        TextButton(onClick = onDiscardUnsaved) { Text(stringResource(R.string.capture_speech_discard_unsaved)) }
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        StatusText(R.string.capture_speech_saving)
    }
}

@Composable
private fun SpeechLanguage(languageTag: String?) {
    if (languageTag == null) return
    val language = Locale.forLanguageTag(languageTag).displayName.ifBlank { languageTag }
    Text(
        stringResource(R.string.capture_speech_language, language),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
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
                CaptureHeading(
                    when {
                        preview -> R.string.capture_preview
                        state.isSpeech -> R.string.capture_speech_transcript
                        else -> R.string.capture_input_heading
                    },
                )
            }
            if (preview) {
                item { ProposalControls(state, model) }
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
    when (val proposal = state.proposal) {
        is CaptureProposal.Consent -> ProposalConsentDialog(proposal, state.form.explanation, model)
        is CaptureProposal.Ready -> ProposalReviewDialog(proposal.proposal, state.working, state.problem, model)
        else -> Unit
    }
}

@Composable
private fun ProposalControls(state: CaptureViewState, model: CaptureViewModel) {
    when (val proposal = state.proposal) {
        CaptureProposal.Idle -> {
            if (model.proposalsAvailable) {
                OutlinedButton(
                    onClick = model::showProposalConsent,
                    enabled = !state.working && state.problem != CaptureProblem.STALE && state.form.explanation.isNotBlank(),
                ) { Text(stringResource(R.string.capture_proposal_generate)) }
            }
        }
        CaptureProposal.Generating -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            StatusText(R.string.capture_proposal_generating)
            TextButton(onClick = model::stopProposalGeneration) { Text(stringResource(R.string.capture_proposal_cancel)) }
        }
        is CaptureProposal.Failed -> {
            StatusText(proposal.failureMessage(), isError = true)
            if (proposal.canRetry && model.proposalsAvailable) {
                TextButton(onClick = model::showProposalRetryConsent, enabled = !state.working) {
                    Text(stringResource(R.string.capture_proposal_retry))
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun ProposalConsentDialog(consent: CaptureProposal.Consent, capture: String, model: CaptureViewModel) {
    var showCapture by rememberSaveable { mutableStateOf(false) }
    val valid = isValidProposalSelection(consent.selectedText, capture)
    AlertDialog(
        onDismissRequest = model::cancelProposalConsent,
        title = { Text(stringResource(R.string.capture_proposal_consent_title)) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SupportingText(R.string.capture_proposal_consent_disclosure)
                if (!consent.retry) {
                    SupportingText(R.string.capture_proposal_selection_help)
                    TextButton(onClick = { showCapture = !showCapture }) {
                        Text(stringResource(if (showCapture) R.string.capture_proposal_hide_text else R.string.capture_proposal_show_text))
                    }
                    if (showCapture) SelectionContainer { Text(capture) }
                }
                OutlinedTextField(
                    value = consent.selectedText,
                    onValueChange = model::changeProposalSelection,
                    label = { Text(stringResource(R.string.capture_proposal_selected_text)) },
                    readOnly = consent.retry,
                    isError = consent.selectedText.isNotEmpty() && !valid,
                    minLines = 3,
                    maxLines = 7,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = model::confirmProposal, enabled = valid) {
                Text(stringResource(if (consent.retry) R.string.capture_proposal_consent_retry else R.string.capture_proposal_consent_send))
            }
        },
        dismissButton = {
            TextButton(onClick = model::cancelProposalConsent) { Text(stringResource(R.string.capture_proposal_keep_draft)) }
        },
    )
}

@Composable
private fun ProposalReviewDialog(
    proposal: NoteProposal,
    saving: Boolean,
    problem: CaptureProblem?,
    model: CaptureViewModel,
) {
    val dismiss = { if (!saving) model.cancelProposal() }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.capture_proposal_review_title)) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SupportingText(R.string.capture_proposal_review_help)
                if (problem == CaptureProblem.WRITE_FAILED) StatusText(R.string.capture_write_failed, isError = true)
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(proposal.title, style = MaterialTheme.typography.titleMedium)
                        Text(proposal.core)
                        ProposalEvidenceText(proposal.evidence)
                        if (proposal.addedExplanation.isNotBlank()) {
                            Text(stringResource(R.string.capture_proposal_added), style = MaterialTheme.typography.titleSmall)
                            Text(proposal.addedExplanation)
                        }
                        if (proposal.contradictions.isNotBlank()) {
                            Text(stringResource(R.string.capture_proposal_contradictions), style = MaterialTheme.typography.titleSmall)
                            Text(proposal.contradictions)
                        }
                        if (proposal.mnemonic.isNotBlank()) {
                            Text(stringResource(R.string.capture_proposal_mnemonic), style = MaterialTheme.typography.titleSmall)
                            Text(proposal.mnemonic)
                        }
                        for (question in proposal.questions) {
                            Text(question.prompt, style = MaterialTheme.typography.titleSmall)
                            Text(question.answer)
                            ProposalEvidenceText(question.evidence)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = model::useProposal, enabled = !saving) {
                Text(stringResource(R.string.capture_proposal_use))
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss, enabled = !saving) { Text(stringResource(R.string.capture_proposal_keep_draft)) }
        },
    )
}

@Composable
private fun ProposalEvidenceText(evidence: List<ProposalEvidence>) {
    if (evidence.isEmpty()) return
    Text(stringResource(R.string.capture_proposal_evidence), style = MaterialTheme.typography.labelMedium)
    for (item in evidence) Text(item.quote, style = MaterialTheme.typography.bodySmall)
}

@StringRes
private fun CaptureProposal.Failed.failureMessage(): Int = when (code) {
    "save_required" -> R.string.capture_proposal_save_required
    "stale" -> R.string.capture_proposal_stale
    "timeout" -> R.string.capture_proposal_timeout
    "cancelled" -> R.string.capture_proposal_cancelled
    "unauthorized" -> R.string.capture_proposal_unauthorized
    "quota_exhausted", "budget_exhausted", "rate_limit", "quota" -> R.string.capture_proposal_quota
    "refused", "refusal" -> R.string.capture_proposal_refusal
    else -> R.string.capture_proposal_failed
}

private fun LazyListScope.explanationFields(
    state: CaptureViewState,
    edit: ((CaptureForm) -> CaptureForm) -> Unit,
) {
    val form = state.form
    val original = state.originalExplanation
    if (state.isSpeech && original == null) {
        item { SupportingText(R.string.capture_speech_incomplete) }
    }
    if (!state.previewReady) {
        item {
            if (state.isSpeech) {
                if (original != null) SupportingText(R.string.capture_speech_edit_hint)
            } else {
                SupportingText(R.string.capture_original_boundary)
            }
            CaptureField(
                value = form.explanation,
                onChange = { value -> edit { it.copy(explanation = value) } },
                label = stringResource(
                    if (state.isSpeech) R.string.capture_speech_transcript else R.string.capture_explanation_field,
                ),
                enabled = !state.working,
                isError = state.validation == CaptureValidationProblem.EXPLANATION_REQUIRED,
                minLines = 5,
            )
        }
    } else if (state.isSpeech || original != null) {
        item {
            if (!state.isSpeech) SectionTitle(R.string.capture_original_heading)
            SelectionContainer {
                Text(if (state.isSpeech) form.explanation else original.orEmpty(), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    if (state.isSpeech && original != null) {
        item { ShowOriginal(original, isSpeech = true) }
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
    val original = state.originalExplanation
    if (original != null) {
        item { ShowOriginal(original, state.isSpeech) }
    } else if (state.isSpeech) {
        item { SupportingText(R.string.capture_speech_preview_incomplete) }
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

@Composable
private fun ShowOriginal(original: String, isSpeech: Boolean) {
    var showingOriginal by rememberSaveable { mutableStateOf(false) }
    val label = when {
        isSpeech && showingOriginal -> R.string.capture_speech_hide_original
        isSpeech -> R.string.capture_speech_show_original
        showingOriginal -> R.string.capture_preview_hide_original
        else -> R.string.capture_preview_original
    }
    TextButton(onClick = { showingOriginal = !showingOriginal }) { Text(stringResource(label)) }
    if (showingOriginal) SelectionContainer { Text(original, style = MaterialTheme.typography.bodyMedium) }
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

@StringRes
private fun SpeechPhase.message() = when (this) {
    SpeechPhase.IDLE -> null
    SpeechPhase.AWAITING_PERMISSION -> R.string.capture_speech_permission
    SpeechPhase.CHECKING -> R.string.capture_speech_checking
    SpeechPhase.LISTENING -> R.string.capture_speech_listening
    SpeechPhase.TRANSCRIBING -> R.string.capture_speech_transcribing
}

@StringRes
private fun SpeechOutcome.message() = when (this) {
    SpeechOutcome.COMPLETED -> null
    SpeechOutcome.PERMISSION_DENIED -> R.string.capture_speech_permission_denied
    SpeechOutcome.UNAVAILABLE -> R.string.capture_speech_unavailable
    SpeechOutcome.LANGUAGE_UNAVAILABLE -> R.string.capture_speech_language_unavailable
    SpeechOutcome.NO_SPEECH -> R.string.capture_speech_empty
    SpeechOutcome.FAILED -> R.string.capture_speech_failed
    SpeechOutcome.CANCELLED -> R.string.capture_speech_cancelled
    SpeechOutcome.INTERRUPTED -> R.string.capture_speech_interrupted
    SpeechOutcome.TIMED_OUT -> R.string.capture_speech_timed_out
}
