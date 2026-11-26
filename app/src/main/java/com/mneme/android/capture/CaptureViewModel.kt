package com.mneme.android.capture

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mneme.android.data.CaptureDraftSummary
import com.mneme.android.data.CaptureForm
import com.mneme.android.data.CaptureQuestion
import com.mneme.android.data.CaptureValidationException
import com.mneme.android.data.CaptureValidationProblem
import com.mneme.android.data.SavedCaptureDraft
import com.mneme.android.data.TypedCaptureStore
import com.mneme.android.data.WriteResult
import com.mneme.android.proposal.DisabledProposalGateway
import com.mneme.android.proposal.ProposalGateway
import com.mneme.android.proposal.ProposalRequest
import com.mneme.android.proposal.ProposalResult
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

internal enum class CapturePage { DRAFTS, INPUT, PREVIEW }
internal enum class CaptureSaveState { NOT_SAVED, SAVING, SAVED }
internal enum class CaptureProblem { READ_FAILED, WRITE_FAILED, STALE, MISSING }

internal data class CaptureViewState(
    val page: CapturePage = CapturePage.DRAFTS,
    val drafts: List<CaptureDraftSummary> = emptyList(),
    val draftId: String? = null,
    val form: CaptureForm = CaptureForm(),
    val originalExplanation: String? = null,
    val isSpeech: Boolean = false,
    val previewReady: Boolean = false,
    val speechSaving: Boolean = false,
    val speechSaveFailed: Boolean = false,
    val unsavedSpeechText: String? = null,
    val loading: Boolean = true,
    val working: Boolean = false,
    val saveState: CaptureSaveState = CaptureSaveState.NOT_SAVED,
    val hasChanges: Boolean = false,
    val problem: CaptureProblem? = null,
    val validation: CaptureValidationProblem? = null,
    val approvedConceptId: String? = null,
    val approvalReceipt: Boolean = false,
    val proposal: CaptureProposal = CaptureProposal.Idle,
)

internal class CaptureViewModel(
    private val store: TypedCaptureStore,
    private val proposalGateway: ProposalGateway = DisabledProposalGateway,
) : ViewModel() {
    var state by mutableStateOf(CaptureViewState())
        private set

    private val writes = Mutex()
    private var persisted: SavedCaptureDraft? = null
    private var draftsLoad: Job? = null
    private var autosave: Job? = null
    private var action: Job? = null
    private var editorGeneration = 0L
    private var failedOpenId: String? = null
    private var speechDraft: SpeechDraft? = null
    private var speechWrite: Job? = null
    private var lastSpeechAttemptId: String? = null
    private var proposalJob: Job? = null
    private var proposalGeneration = 0L
    private var proposalAttempt: ProposalAttempt? = null
    private var proposalSending = false

    val proposalsAvailable: Boolean
        get() = proposalGateway.available

    private data class Transcript(val text: String, val final: Boolean)

    private class SpeechDraft(val id: String) {
        var queued: Transcript? = null
        var saved: SavedCaptureDraft? = null
        var finished: Boolean = false
    }

    fun beginSpeechDraft(attemptId: String) {
        if (state.page != CapturePage.DRAFTS || state.working || speechDraft != null ||
            lastSpeechAttemptId == attemptId
        ) return
        lastSpeechAttemptId = attemptId
        speechDraft = SpeechDraft(attemptId)
    }

    fun receiveSpeechTranscript(attemptId: String, text: String, final: Boolean) {
        if (text.isBlank()) return
        val draft = speechDraft ?: return
        if (draft.id != attemptId || draft.finished) return
        draft.queued = Transcript(text, final)
        persistSpeech(draft)
    }

    fun finishSpeechDraft(attemptId: String) {
        val draft = speechDraft?.takeIf { it.id == attemptId } ?: return
        draft.finished = true
        if (!state.speechSaving && draft.queued == null) openFinishedSpeechDraft(draft)
    }

    fun retrySpeechSave() {
        speechDraft?.let(::persistSpeech)
    }

    fun discardUnsavedSpeech() {
        val draft = speechDraft?.takeIf { it.finished && state.speechSaveFailed } ?: return
        state = state.copy(speechSaveFailed = false, unsavedSpeechText = null)
        openFinishedSpeechDraft(draft)
    }

    private fun persistSpeech(draft: SpeechDraft) {
        if (speechWrite?.isActive == true || draft.queued == null) return
        state = state.copy(speechSaving = true, speechSaveFailed = false, unsavedSpeechText = null, approvalReceipt = false)
        speechWrite = viewModelScope.launch {
            while (true) {
                val transcript = draft.queued ?: break
                val saved = try {
                    writes.withLock {
                        store.saveSpeech(draft.id, draft.saved?.version, transcript.text, transcript.final)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (draft.queued !== transcript) continue
                    state = state.copy(speechSaving = false, speechSaveFailed = true, unsavedSpeechText = transcript.text)
                    return@launch
                }
                currentCoroutineContext().ensureActive()
                if (saved == null) {
                    // A stale callback cannot replace a draft somebody else has edited or approved.
                    speechDraft = null
                    state = state.copy(speechSaving = false, problem = CaptureProblem.STALE)
                    return@launch
                }
                draft.saved = saved
                if (draft.queued === transcript) draft.queued = null
            }
            state = state.copy(speechSaving = false)
            if (draft.finished) openFinishedSpeechDraft(draft)
        }
    }

    private fun openFinishedSpeechDraft(draft: SpeechDraft) {
        speechDraft = null
        val saved = draft.saved ?: return
        draftsLoad?.cancel()
        showDraft(saved, working = false)
    }

    fun enterCapture() {
        if (state.page == CapturePage.DRAFTS && !state.working) refreshDrafts()
    }

    fun startDraft() {
        if (state.page != CapturePage.DRAFTS || state.working || speechDraft != null) return
        draftsLoad?.cancel()
        persisted = null
        failedOpenId = null
        state = CaptureViewState(
            page = CapturePage.INPUT,
            drafts = state.drafts,
            draftId = UUID.randomUUID().toString(),
            loading = false,
        )
    }

    fun openDraft(id: String) {
        if (state.page != CapturePage.DRAFTS || state.working || speechDraft != null) return
        draftsLoad?.cancel()
        failedOpenId = id
        state = state.copy(loading = false, approvalReceipt = false)
        perform(CaptureProblem.READ_FAILED) { showSavedDraft(id) }
    }

    fun edit(form: CaptureForm) {
        if (state.draftId == null || state.working || state.form == form) return
        cancelProposal()
        val hasChanges = form != (persisted?.form ?: CaptureForm())
        state = state.copy(
            form = form,
            hasChanges = hasChanges,
            saveState = when {
                autosave?.isActive == true -> CaptureSaveState.SAVING
                !hasChanges && persisted != null -> CaptureSaveState.SAVED
                else -> CaptureSaveState.NOT_SAVED
            },
            validation = null,
            problem = state.problem.takeIf { it == CaptureProblem.STALE },
        )
        flush()
    }

    fun flush() {
        if (!state.hasChanges || state.working || state.problem == CaptureProblem.STALE ||
            autosave?.isActive == true || (persisted == null && state.form.explanation.isBlank())
        ) return

        state = state.copy(saveState = CaptureSaveState.SAVING)
        autosave = viewModelScope.launch {
            writes.withLock { persistEdits(yieldToAction = true) }
        }
    }

    fun preview() {
        if (state.page != CapturePage.INPUT || state.problem == CaptureProblem.STALE) return
        perform(CaptureProblem.WRITE_FAILED) {
            if (!persistEdits()) return@perform
            val draft = persisted
            if (draft == null) {
                saveFailed(validation = CaptureValidationProblem.EXPLANATION_REQUIRED)
                return@perform
            }
            val prepared = store.preparePreview(draft.id, draft.version)
            currentCoroutineContext().ensureActive()
            if (prepared == null) return@perform markStale()
            persisted = prepared
            state = state.copy(
                page = CapturePage.PREVIEW,
                form = prepared.form,
                originalExplanation = prepared.originalExplanation,
                previewReady = prepared.previewReady,
                saveState = CaptureSaveState.SAVED,
                hasChanges = false,
            )
        }
    }

    fun approve() {
        if (state.page != CapturePage.PREVIEW || state.working || state.problem == CaptureProblem.STALE) return
        cancelProposal()
        perform(CaptureProblem.WRITE_FAILED) {
            if (!persistEdits()) return@perform
            val draft = checkNotNull(persisted)
            val conceptId = store.approve(draft.id, draft.version)
            currentCoroutineContext().ensureActive()
            if (conceptId == null) return@perform markStale()
            persisted = null
            state = CaptureViewState(working = true, approvedConceptId = conceptId, approvalReceipt = true)
            refreshDrafts()
        }
    }

    fun acknowledgeApproval() {
        state = state.copy(approvedConceptId = null)
    }

    fun back() {
        val page = state.page
        if (page == CapturePage.DRAFTS || state.working || state.problem == CaptureProblem.STALE) return
        cancelProposal()
        perform(CaptureProblem.WRITE_FAILED) {
            if (!persistEdits()) return@perform
            if (page == CapturePage.PREVIEW) {
                state = state.copy(page = CapturePage.INPUT)
            } else {
                returnToDrafts()
            }
        }
    }

    fun leaveCapture(onSaved: () -> Unit) {
        if (state.working) return
        cancelProposal()
        if (!state.hasChanges && autosave?.isActive != true) {
            onSaved()
            return
        }
        if (state.problem == CaptureProblem.STALE) return
        perform(CaptureProblem.WRITE_FAILED) {
            if (persistEdits()) onSaved()
        }
    }

    fun discard() {
        if (state.draftId == null || state.working || state.problem == CaptureProblem.STALE) return
        cancelProposal()
        perform(CaptureProblem.WRITE_FAILED) {
            val draft = persisted
            if (draft != null) {
                val discarded = store.discard(draft.id, draft.version)
                currentCoroutineContext().ensureActive()
                if (discarded == WriteResult.STALE) return@perform markStale()
            }
            returnToDrafts()
        }
    }

    fun retry() {
        if (state.working) return
        if (state.page == CapturePage.DRAFTS) {
            val failedId = failedOpenId
            if (failedId == null) refreshDrafts() else openDraft(failedId)
        } else {
            flush()
        }
    }

    // The screen offers this after explaining that it replaces unsaved edits.
    fun reloadSavedDraft() {
        val id = state.draftId ?: return
        if (state.working) return
        cancelProposal()
        perform(CaptureProblem.STALE) { showSavedDraft(id) }
    }

    fun onLibraryReplaced() {
        // The shell drains Capture before starting a replacement.
        cancelProposal()
        editorGeneration++
        action?.cancel()
        draftsLoad?.cancel()
        autosave?.cancel()
        speechWrite?.cancel()
        speechDraft = null
        persisted = null
        failedOpenId = null
        state = CaptureViewState()
        refreshDrafts()
    }

    private suspend fun persistEdits(yieldToAction: Boolean = false): Boolean {
        if (state.problem == CaptureProblem.STALE) return false
        val id = state.draftId ?: return true

        while (state.form != (persisted?.form ?: CaptureForm())) {
            val sent = state.form
            state = state.copy(saveState = CaptureSaveState.SAVING)
            val saved = try {
                store.save(id, persisted?.version, sent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                currentCoroutineContext().ensureActive()
                if (state.form != sent) {
                    if (yieldToAction && state.working) break
                    continue
                }
                if (failed is CaptureValidationException) {
                    saveFailed(validation = failed.problem)
                } else {
                    saveFailed(problem = CaptureProblem.WRITE_FAILED)
                }
                return false
            }
            currentCoroutineContext().ensureActive()
            if (saved == null) {
                markStale()
                return false
            }
            persisted = saved
            val latest = if (state.form == sent) saved.form else state.form
            state = state.copy(
                form = latest,
                originalExplanation = saved.originalExplanation,
                isSpeech = saved.isSpeech,
                previewReady = saved.previewReady,
                hasChanges = latest != saved.form,
                problem = null,
                validation = null,
            )
            // A waiting explicit action owns any remaining edits. Discard deliberately skips them.
            if (yieldToAction && state.working) break
        }
        val saveState = if (state.hasChanges || persisted == null) CaptureSaveState.NOT_SAVED else CaptureSaveState.SAVED
        state = state.copy(saveState = saveState)
        return true
    }

    private fun perform(fallback: CaptureProblem, operation: suspend () -> Unit) {
        if (state.working) return
        state = state.copy(working = true)
        val generation = editorGeneration
        action = viewModelScope.launch {
            try {
                writes.withLock {
                    state = state.copy(problem = state.problem.takeIf { it == CaptureProblem.STALE }, validation = null)
                    operation()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: CaptureValidationException) {
                currentCoroutineContext().ensureActive()
                state = state.copy(validation = invalid.problem)
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                state = state.copy(problem = fallback)
            } finally {
                if (generation == editorGeneration) state = state.copy(working = false)
            }
        }
    }

    private suspend fun showSavedDraft(id: String) {
        val draft = store.loadDraft(id)
        currentCoroutineContext().ensureActive()
        failedOpenId = null
        if (draft == null) {
            returnToDrafts()
            state = state.copy(problem = CaptureProblem.MISSING)
            return
        }
        showDraft(draft, working = true)
    }

    private fun showDraft(draft: SavedCaptureDraft, working: Boolean) {
        persisted = draft
        state = CaptureViewState(
            page = if (draft.previewReady) CapturePage.PREVIEW else CapturePage.INPUT,
            drafts = state.drafts,
            draftId = draft.id,
            form = draft.form,
            originalExplanation = draft.originalExplanation,
            isSpeech = draft.isSpeech,
            previewReady = draft.previewReady,
            loading = false,
            working = working,
            saveState = CaptureSaveState.SAVED,
        )
    }

    private fun returnToDrafts() {
        persisted = null
        state = CaptureViewState(drafts = state.drafts, working = true)
        refreshDrafts()
    }

    private fun refreshDrafts() {
        if (draftsLoad?.isActive == true) return
        state = state.copy(loading = true, problem = null)
        draftsLoad = viewModelScope.launch {
            try {
                val drafts = store.listDrafts()
                currentCoroutineContext().ensureActive()
                state = state.copy(drafts = drafts, loading = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                state = state.copy(loading = false, problem = CaptureProblem.READ_FAILED)
            }
        }
    }

    private fun markStale() {
        saveFailed(problem = CaptureProblem.STALE)
    }

    private fun saveFailed(problem: CaptureProblem? = null, validation: CaptureValidationProblem? = null) {
        state = state.copy(saveState = CaptureSaveState.NOT_SAVED, problem = problem, validation = validation)
    }

    fun showProposalConsent() {
        if (!proposalsAvailable || state.page != CapturePage.PREVIEW || state.working ||
            state.problem == CaptureProblem.STALE || state.proposal != CaptureProposal.Idle
        ) return
        val text = state.form.explanation
        state = state.copy(proposal = CaptureProposal.Consent(if (isValidProposalSelection(text, text)) text else ""))
    }

    fun changeProposalSelection(text: String) {
        val consent = state.proposal as? CaptureProposal.Consent ?: return
        if (!consent.retry) state = state.copy(proposal = consent.copy(selectedText = text))
    }

    fun showProposalRetryConsent() {
        val failure = state.proposal as? CaptureProposal.Failed ?: return
        val prior = proposalAttempt ?: return
        if (!failure.canRetry || prior.request.attempt != 1 || !proposalsAvailable) return
        state = state.copy(proposal = CaptureProposal.Consent(prior.request.captureText, retryCode = failure.code))
    }

    fun cancelProposalConsent() {
        val consent = state.proposal as? CaptureProposal.Consent ?: return
        if (consent.retry) {
            state = state.copy(proposal = CaptureProposal.Failed(checkNotNull(consent.retryCode), canRetry = true))
        } else {
            cancelProposal()
        }
    }

    fun confirmProposal() {
        val consent = state.proposal as? CaptureProposal.Consent ?: return
        val prior = proposalAttempt
        if (!proposalsAvailable || state.page != CapturePage.PREVIEW || state.working ||
            !isValidProposalSelection(consent.selectedText, state.form.explanation) ||
            (consent.retry && (prior == null || prior.request.attempt != 1 || prior.request.captureText != consent.selectedText))
        ) return
        val generation = ++proposalGeneration
        state = state.copy(proposal = CaptureProposal.Generating)
        proposalJob = viewModelScope.launch {
            try {
                val attempt = writes.withLock {
                    if (!persistEdits()) return@withLock null
                    val draft = persisted ?: return@withLock null
                    if (store.loadDraft(draft.id) != draft) return@withLock null
                    ProposalAttempt(
                        ProposalRequest(
                            operationId = if (consent.retry) checkNotNull(prior).request.operationId else UUID.randomUUID().toString(),
                            requestId = UUID.randomUUID().toString(),
                            attempt = if (consent.retry) 2 else 1,
                            captureText = consent.selectedText,
                        ),
                        draft.id,
                        draft.version,
                        draft.form,
                    )
                }
                if (generation != proposalGeneration) return@launch
                if (attempt == null) {
                    state = state.copy(proposal = CaptureProposal.Failed("save_required", canRetry = false))
                    return@launch
                }
                proposalAttempt = attempt
                proposalSending = true
                val result = try {
                    withTimeout(30_000) { proposalGateway.generate(attempt.request) }
                } finally {
                    if (generation == proposalGeneration) proposalSending = false
                }
                writes.withLock {
                    if (generation != proposalGeneration) return@withLock
                    val matches = matchesProposalDraft(attempt)
                    if (generation != proposalGeneration) return@withLock
                    if (!matches) {
                        state = state.copy(proposal = CaptureProposal.Failed("stale", canRetry = false))
                        return@withLock
                    }
                    state = state.copy(proposal = when (result) {
                        is ProposalResult.Success -> CaptureProposal.Ready(result.proposal)
                        is ProposalResult.Failure -> CaptureProposal.Failed(
                            result.code,
                            result.code == "temporary" && result.retryable && attempt.request.attempt == 1,
                        )
                    })
                }
            } catch (_: TimeoutCancellationException) {
                failProposal(generation, "timeout")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failProposal(generation, "temporary")
            }
        }
    }

    private suspend fun matchesProposalDraft(attempt: ProposalAttempt): Boolean {
        val draft = store.loadDraft(attempt.draftId) ?: return false
        return state.page == CapturePage.PREVIEW && state.draftId == attempt.draftId &&
            state.form == attempt.form && draft.version == attempt.draftVersion && draft.form == attempt.form
    }

    private fun failProposal(generation: Long, code: String) {
        if (generation != proposalGeneration) return
        state = state.copy(proposal = CaptureProposal.Failed(code, canRetry = false))
    }

    fun cancelProposal() {
        proposalGeneration++
        // Let a local Room save finish and update its version before cancelling a send.
        if (proposalSending) proposalJob?.cancel()
        proposalSending = false
        proposalJob = null
        proposalAttempt = null
        state = state.copy(proposal = CaptureProposal.Idle)
    }

    fun stopProposalGeneration() {
        if (state.proposal != CaptureProposal.Generating) return
        val attempted = proposalAttempt != null
        cancelProposal()
        if (attempted) {
            state = state.copy(proposal = CaptureProposal.Failed("cancelled", canRetry = false))
        }
    }

    fun useProposal() {
        val proposal = (state.proposal as? CaptureProposal.Ready)?.proposal ?: return
        val attempt = proposalAttempt ?: return
        perform(CaptureProblem.WRITE_FAILED) {
            val matches = matchesProposalDraft(attempt)
            currentCoroutineContext().ensureActive()
            if (!matches) {
                cancelProposal()
                return@perform markStale()
            }
            val form = attempt.form.copy(
                noteTitle = proposal.title,
                noteBody = buildString {
                    append(proposal.core)
                    if (proposal.addedExplanation.isNotBlank()) {
                        append("\n\nAdded explanation (beyond the selected text)\n")
                        append(proposal.addedExplanation)
                    }
                    if (proposal.contradictions.isNotBlank()) {
                        append("\n\nPossible contradictions to check\n")
                        append(proposal.contradictions)
                    }
                    if (proposal.mnemonic.isNotBlank()) {
                        append("\n\nSuggested mnemonic\n")
                        append(proposal.mnemonic)
                    }
                },
                questions = proposal.questions.map { CaptureQuestion(it.prompt, it.answer) },
            )
            val saved = store.save(attempt.draftId, attempt.draftVersion, form)
            currentCoroutineContext().ensureActive()
            if (saved == null) {
                cancelProposal()
                return@perform markStale()
            }
            persisted = saved
            cancelProposal()
            state = state.copy(
                form = saved.form,
                saveState = CaptureSaveState.SAVED,
                hasChanges = false,
            )
        }
    }
}
