package com.mneme.android.capture

import android.os.Looper
import com.mneme.android.data.CaptureDraftSummary
import com.mneme.android.data.CaptureForm
import com.mneme.android.data.CaptureQuestion
import com.mneme.android.data.CaptureValidationException
import com.mneme.android.data.CaptureValidationProblem
import com.mneme.android.data.SavedCaptureDraft
import com.mneme.android.data.TypedCaptureStore
import com.mneme.android.data.WriteResult
import com.mneme.android.proposal.DisabledProposalGateway
import com.mneme.android.proposal.NoteProposal
import com.mneme.android.proposal.ProposalEvidence
import com.mneme.android.proposal.ProposalGateway
import com.mneme.android.proposal.ProposalQuestion
import com.mneme.android.proposal.ProposalRequest
import com.mneme.android.proposal.ProposalResult
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class CaptureViewModelTest {
    @Test
    fun proposalSendsOnlyConfirmedExcerptAndRequiresUseThenSeparateApproval() {
        val store = CaptureStoreFixture()
        val gateway = ProposalGatewayFixture { ProposalResult.Success(sampleProposal()) }
        val model = proposalDraft(store, gateway)
        val initial = checkNotNull(store.draft)
        model.showProposalConsent()
        assertTrue(gateway.requests.isEmpty())
        model.changeProposalSelection("Text from somewhere else")
        model.confirmProposal()
        assertTrue(gateway.requests.isEmpty())

        model.changeProposalSelection("Water freezes at 0 °C at normal pressure.")
        model.confirmProposal()
        model.confirmProposal()
        idleMain()

        assertEquals(1, gateway.requests.size)
        assertEquals("Water freezes at 0 °C at normal pressure.", gateway.requests.single().captureText)
        assertTrue(gateway.requests.single().excerpts.isEmpty())
        assertTrue(model.state.proposal is CaptureProposal.Ready)
        assertEquals(initial, store.draft)
        assertEquals(0, store.approvalCalls)

        model.useProposal()
        idleMain()
        assertEquals("Water freezing", model.state.form.noteTitle)
        assertTrue(model.state.form.noteBody.orEmpty().contains("Added explanation (beyond the selected text)"))
        assertEquals(initial.originalExplanation, store.draft?.originalExplanation)
        assertEquals(initial.form.sourceLink, store.draft?.form?.sourceLink)
        assertEquals(0, store.approvalCalls)

        model.edit(model.state.form.copy(noteTitle = "Edited title"))
        model.approve()
        idleMain()
        assertTrue(store.approved)
        assertEquals(1, store.approvalCalls)
    }

    @Test
    fun disabledGatewayKeepsManualApprovalAvailable() {
        val store = CaptureStoreFixture()
        val gateway = ProposalGatewayFixture(available = false) { error("Disabled gateway called") }
        val model = proposalDraft(store, gateway)
        model.showProposalConsent()
        model.confirmProposal()
        assertEquals(CaptureProposal.Idle, model.state.proposal)
        assertFalse(model.proposalsAvailable)
        assertTrue(gateway.requests.isEmpty())
        model.approve()
        idleMain()
        assertTrue(store.approved)
    }

    @Test
    fun temporaryFailureKeepsDraftAndRetryRequiresConsentWithSameOperationId() {
        val store = CaptureStoreFixture()
        val gateway = ProposalGatewayFixture { ProposalResult.Failure("temporary", retryable = true) }
        val model = proposalDraft(store, gateway)
        val initial = store.draft
        model.showProposalConsent()
        model.confirmProposal()
        idleMain()
        assertEquals(CaptureProposal.Failed("temporary", true), model.state.proposal)

        model.showProposalRetryConsent()
        assertTrue((model.state.proposal as CaptureProposal.Consent).retry)
        assertEquals(1, gateway.requests.size)
        model.changeProposalSelection("Edited retry content")
        model.confirmProposal()
        idleMain()

        val (first, second) = gateway.requests
        assertEquals(first.operationId, second.operationId)
        assertTrue(first.requestId != second.requestId)
        assertEquals(first.captureText, second.captureText)
        assertEquals(2, second.attempt)
        assertEquals(CaptureProposal.Failed("temporary", false), model.state.proposal)
        model.showProposalRetryConsent()
        model.confirmProposal()
        assertEquals(2, gateway.requests.size)
        assertEquals(initial, store.draft)
    }

    @Test
    fun externalDraftChangeRejectsResponseAndPreservesNewerDraft() {
        val store = CaptureStoreFixture()
        val response = CompletableDeferred<ProposalResult>()
        val model = proposalDraft(store, ProposalGatewayFixture { response.await() })
        model.showProposalConsent()
        model.confirmProposal()
        idleMain()
        val prior = checkNotNull(store.draft)
        val newer = prior.copy(version = prior.version + 1, form = prior.form.copy(noteTitle = "Newer version"))
        store.draft = newer

        response.complete(ProposalResult.Success(sampleProposal()))
        idleMain()
        assertEquals(CaptureProposal.Failed("stale", false), model.state.proposal)
        model.useProposal()
        idleMain()
        assertEquals(newer, store.draft)
    }

    @Test
    fun lateResponseAfterApprovalCannotReviveDraftEvenIfTransportIgnoresCancellation() {
        val store = CaptureStoreFixture()
        val response = CompletableDeferred<ProposalResult>()
        val model = proposalDraft(store, ProposalGatewayFixture {
            withContext(NonCancellable) { response.await() }
        })
        model.showProposalConsent()
        model.confirmProposal()
        idleMain()
        assertEquals(CaptureProposal.Generating, model.state.proposal)
        model.approve()
        idleMain()
        assertTrue(store.approved)

        response.complete(ProposalResult.Success(sampleProposal()))
        idleMain()
        assertNull(store.draft)
        assertEquals(CaptureProposal.Idle, model.state.proposal)
        assertEquals(1, store.approvalCalls)
    }

    @Test
    fun proposalTimeoutKeepsDraftWithoutOfferingRetryForAnUnknownOutcome() {
        val store = CaptureStoreFixture()
        val response = CompletableDeferred<ProposalResult>()
        val model = proposalDraft(store, ProposalGatewayFixture { response.await() })
        val initial = store.draft
        model.showProposalConsent()
        model.confirmProposal()
        idleMain()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))

        assertEquals(CaptureProposal.Failed("timeout", false), model.state.proposal)
        model.showProposalRetryConsent()
        assertEquals(CaptureProposal.Failed("timeout", false), model.state.proposal)
        assertEquals(initial, store.draft)
        assertFalse(store.approved)
    }

    @Test
    fun transportExceptionDoesNotOfferRetryAndManualApprovalStillWorks() {
        val store = CaptureStoreFixture()
        val gateway = ProposalGatewayFixture { throw IOException("Unknown remote outcome") }
        val model = proposalDraft(store, gateway)
        val initial = store.draft
        model.showProposalConsent()
        model.confirmProposal()
        idleMain()

        model.showProposalRetryConsent()
        assertEquals(CaptureProposal.Failed("temporary", false), model.state.proposal)
        assertEquals(initial, store.draft)
        assertEquals(1, gateway.requests.size)
        model.approve()
        idleMain()
        assertTrue(store.approved)
    }

    @Test
    fun cancellingDuringPostResponseDraftCheckDoesNotShowTheProposalOrRetry() {
        val store = CaptureStoreFixture()
        val response = CompletableDeferred<ProposalResult>()
        val model = proposalDraft(store, ProposalGatewayFixture { response.await() })
        val initial = store.draft
        model.showProposalConsent()
        model.confirmProposal()
        idleMain()

        val gate = CompletableDeferred<Unit>()
        store.nextLoadGate = gate
        response.complete(ProposalResult.Success(sampleProposal()))
        idleMain()
        assertNull(store.nextLoadGate)
        assertEquals(CaptureProposal.Generating, model.state.proposal)
        model.stopProposalGeneration()
        gate.complete(Unit)
        idleMain()

        model.showProposalRetryConsent()
        assertEquals(CaptureProposal.Failed("cancelled", false), model.state.proposal)
        assertEquals(initial, store.draft)
    }

    @Test
    fun speechFinalFollowsQueuedPartialAndLateCallbacksCannotChangeTheEditor() {
        val store = CaptureStoreFixture()
        val model = CaptureViewModel(store)
        model.enterCapture()
        idleMain()
        val gate = CompletableDeferred<Unit>()
        store.nextSaveGate = gate
        model.beginSpeechDraft("attempt")
        model.receiveSpeechTranscript("attempt", "First partial", final = false)
        idleMain()
        model.receiveSpeechTranscript("attempt", "Complete final text", final = true)
        model.finishSpeechDraft("attempt")
        model.receiveSpeechTranscript("attempt", "Late callback", final = false)
        assertTrue(model.state.speechSaving)
        gate.complete(Unit)
        idleMain()

        assertEquals(CapturePage.INPUT, model.state.page)
        assertTrue(model.state.isSpeech)
        assertFalse(model.state.previewReady)
        assertEquals("Complete final text", model.state.originalExplanation)
        model.edit(model.state.form.copy(explanation = "Corrected spoken text"))
        idleMain()
        assertEquals("Corrected spoken text", model.state.form.explanation)
        assertEquals("Complete final text", model.state.originalExplanation)
    }

    @Test
    fun interruptedPartialReopensWithoutAFinalOriginal() {
        val store = CaptureStoreFixture()
        val model = CaptureViewModel(store)
        model.beginSpeechDraft("interrupted")
        model.receiveSpeechTranscript("interrupted", "Recoverable partial", final = false)
        model.finishSpeechDraft("interrupted")
        idleMain()

        val reopened = CaptureViewModel(store)
        reopened.enterCapture()
        idleMain()
        reopened.openDraft("interrupted")
        idleMain()
        assertTrue(reopened.state.isSpeech)
        assertNull(reopened.state.originalExplanation)
        assertEquals("Recoverable partial", reopened.state.form.explanation)
        assertEquals(CapturePage.INPUT, reopened.state.page)
    }

    @Test
    fun speechSaveFailureRetainsUnsavedTextAndDiscardKeepsEarlierPartial() {
        val store = CaptureStoreFixture()
        val model = CaptureViewModel(store)
        model.beginSpeechDraft("failed")
        model.receiveSpeechTranscript("failed", "Earlier saved text", final = false)
        idleMain()
        store.failSpeechSave = true
        model.receiveSpeechTranscript("failed", "Unsaved final text", final = true)
        model.finishSpeechDraft("failed")
        idleMain()
        assertTrue(model.state.speechSaveFailed)
        assertEquals("Unsaved final text", model.state.unsavedSpeechText)

        model.discardUnsavedSpeech()
        assertFalse(model.state.speechSaveFailed)
        assertEquals("Earlier saved text", model.state.form.explanation)
        assertNull(model.state.originalExplanation)
    }

    @Test
    fun previewWaitsForLatestEditAndRecreatedModelResumesCancelledPreview() {
        val store = CaptureStoreFixture()
        val model = newDraft(store)
        val id = checkNotNull(model.state.draftId)
        val gate = CompletableDeferred<Unit>()
        store.nextSaveGate = gate
        model.edit(CaptureForm(explanation = "Partial"))
        idleMain()
        model.edit(CaptureForm(explanation = "A complete explanation", sourceLocator = "Page 9"))
        model.preview()
        idleMain()

        assertEquals(CapturePage.INPUT, model.state.page)
        assertTrue(model.state.working)
        assertEquals(listOf("Partial"), store.writes.map(CaptureForm::explanation))
        assertNull(model.state.originalExplanation)

        gate.complete(Unit)
        idleMain()

        assertEquals(CapturePage.PREVIEW, model.state.page)
        assertEquals("A complete explanation", model.state.originalExplanation)
        assertEquals(listOf("Partial", "A complete explanation"), store.writes.map(CaptureForm::explanation))
        val edited = model.state.form.copy(
            noteTitle = "A title",
            noteBody = "Edited note",
            questions = listOf(CaptureQuestion("What changed?", "The note wording.")),
        )
        model.edit(edited)
        model.back()
        idleMain()
        assertEquals(CapturePage.INPUT, model.state.page)
        model.back()
        idleMain()
        assertEquals(CapturePage.DRAFTS, model.state.page)
        assertFalse(store.approved)

        val recreated = CaptureViewModel(store)
        recreated.enterCapture()
        idleMain()
        assertEquals(id, recreated.state.drafts.single().id)
        recreated.openDraft(id)
        idleMain()
        assertEquals(CapturePage.PREVIEW, recreated.state.page)
        assertEquals("A complete explanation", recreated.state.originalExplanation)
        assertEquals(edited, recreated.state.form)
        assertEquals(CaptureSaveState.SAVED, recreated.state.saveState)
    }

    @Test
    fun leavingDrainsAutosaveEvenIfTheLatestEditRevertsToThePreviousValue() {
        val store = CaptureStoreFixture()
        val model = newDraft(store)
        val form = CaptureForm(explanation = "Saved input")
        model.edit(form)
        idleMain()

        val gate = CompletableDeferred<Unit>()
        store.nextSaveGate = gate
        model.edit(form.copy(explanation = "Unsaved change"))
        idleMain()
        model.edit(form)
        var left = false
        model.leaveCapture { left = true }
        idleMain()
        assertFalse(left)

        gate.complete(Unit)
        idleMain()
        assertTrue(left)
        assertEquals(form, store.draft?.form)
        assertEquals(CaptureSaveState.SAVED, model.state.saveState)
        assertFalse(model.state.working)
    }

    @Test
    fun invalidInputCannotPrepareOrApproveAndRemainsEditable() {
        val store = CaptureStoreFixture()
        val model = newDraft(store)
        model.edit(CaptureForm(sourceTitle = "A private source"))
        model.preview()
        idleMain()
        assertEquals(CapturePage.INPUT, model.state.page)
        assertEquals(CaptureValidationProblem.EXPLANATION_REQUIRED, model.state.validation)
        assertEquals("A private source", model.state.form.sourceTitle)
        assertNull(store.draft)
        assertFalse(store.approved)

        model.edit(model.state.form.copy(explanation = "Explanation"))
        model.preview()
        idleMain()
        model.edit(model.state.form.copy(noteTitle = "Title", questions = listOf(CaptureQuestion(prompt = "Why?"))))
        model.approve()
        idleMain()

        assertEquals(CapturePage.PREVIEW, model.state.page)
        assertEquals(CaptureValidationProblem.INCOMPLETE_QUESTION, model.state.validation)
        assertEquals("Why?", store.draft?.form?.questions?.single()?.prompt)
        assertFalse(store.approved)
    }

    @Test
    fun failedApprovalKeepsPreviewAndDoubleTapDuringRetryPublishesOneReceipt() {
        val store = CaptureStoreFixture()
        val model = newDraft(store)
        model.edit(CaptureForm(explanation = "Original input"))
        model.preview()
        idleMain()
        val edited = model.state.form.copy(
            noteTitle = "Title",
            noteBody = "Reviewed explanation",
            questions = listOf(CaptureQuestion("Why?", "Because.")),
        )
        model.edit(edited)
        store.failApproval = true
        model.approve()
        idleMain()

        assertEquals(CaptureProblem.WRITE_FAILED, model.state.problem)
        assertEquals(CapturePage.PREVIEW, model.state.page)
        assertEquals(edited, store.draft?.form)
        assertFalse(store.approved)
        assertNull(model.state.approvedConceptId)

        val gate = CompletableDeferred<Unit>()
        store.failApproval = false
        store.nextApprovalGate = gate
        model.approve()
        idleMain()
        model.approve()
        model.back()
        idleMain()
        assertEquals(2, store.approvalCalls)
        assertEquals(CapturePage.PREVIEW, model.state.page)

        gate.complete(Unit)
        idleMain()
        assertTrue(store.approved)
        assertNull(store.draft)
        assertEquals(CapturePage.DRAFTS, model.state.page)
        assertEquals("approved-concept", model.state.approvedConceptId)
        model.acknowledgeApproval()
        assertNull(model.state.approvedConceptId)
        assertTrue(model.state.approvalReceipt)
    }

    @Test
    fun staleAutosavePreservesTheNewerStoredDraftUntilExplicitReload() {
        val store = CaptureStoreFixture()
        val model = newDraft(store)
        model.edit(CaptureForm(explanation = "First value"))
        idleMain()
        val previous = checkNotNull(store.draft)
        val newer = previous.copy(version = previous.version + 1, form = CaptureForm(explanation = "Newer saved input"))
        store.draft = newer

        model.edit(CaptureForm(explanation = "Local edits"))
        idleMain()
        model.retry()
        idleMain()

        assertEquals(CaptureProblem.STALE, model.state.problem)
        assertEquals("Local edits", model.state.form.explanation)
        assertEquals(newer, store.draft)
        assertEquals(2, store.writes.size)

        model.reloadSavedDraft()
        idleMain()
        assertNull(model.state.problem)
        assertEquals("Newer saved input", model.state.form.explanation)
        assertEquals(CaptureSaveState.SAVED, model.state.saveState)
    }

    @Test
    fun retryOpensTheDraftThatPreviouslyFailedToLoad() {
        val store = CaptureStoreFixture()
        val model = newDraft(store)
        val form = CaptureForm(explanation = "Saved input")
        model.edit(form)
        model.back()
        idleMain()
        val id = model.state.drafts.single().id

        store.failNextLoad = true
        model.openDraft(id)
        idleMain()
        assertEquals(CaptureProblem.READ_FAILED, model.state.problem)
        assertEquals(CapturePage.DRAFTS, model.state.page)

        model.retry()
        idleMain()
        assertEquals(CapturePage.INPUT, model.state.page)
        assertEquals(form, model.state.form)
        assertNull(model.state.problem)
    }

    @Test
    fun delayedValidationOfAnEarlierEditDoesNotBlockTheLatestValidEdit() {
        val store = CaptureStoreFixture()
        val model = newDraft(store)
        val gate = CompletableDeferred<Unit>()
        store.nextSaveGate = gate
        store.nextSaveFailure = CaptureValidationProblem.LIMITS
        model.edit(CaptureForm(explanation = "Invalid earlier edit"))
        idleMain()
        val valid = CaptureForm(explanation = "Valid current edit")
        model.edit(valid)

        gate.complete(Unit)
        idleMain()
        assertEquals(valid, store.draft?.form)
        assertEquals(CaptureSaveState.SAVED, model.state.saveState)
        assertNull(model.state.validation)
    }

    private fun newDraft(
        store: CaptureStoreFixture,
        gateway: ProposalGateway = DisabledProposalGateway,
    ) = CaptureViewModel(store, gateway).also {
        it.enterCapture()
        idleMain()
        it.startDraft()
    }

    private fun proposalDraft(store: CaptureStoreFixture, gateway: ProposalGateway): CaptureViewModel {
        val model = newDraft(store, gateway)
        model.edit(CaptureForm(
            explanation = "Water freezes at 0 °C at normal pressure. Other conditions may change its freezing point.",
            sourceLink = "https://study.example/notes",
        ))
        model.preview()
        idleMain()
        model.edit(model.state.form.copy(noteTitle = "Manual note"))
        idleMain()
        return model
    }

    private fun sampleProposal() = NoteProposal(
        title = "Water freezing",
        core = "At normal pressure, water freezes at 0 °C.",
        addedExplanation = "Dissolved substances can change the freezing point.",
        contradictions = "",
        mnemonic = "",
        evidence = listOf(ProposalEvidence("capture", "Water freezes at 0 °C at normal pressure.")),
        questions = listOf(ProposalQuestion(
            "At what temperature does water freeze at normal pressure?",
            "0 °C.",
            listOf(ProposalEvidence("capture", "Water freezes at 0 °C at normal pressure.")),
        )),
    )

    private class ProposalGatewayFixture(
        override val available: Boolean = true,
        private val response: suspend (ProposalRequest) -> ProposalResult,
    ) : ProposalGateway {
        val requests = mutableListOf<ProposalRequest>()

        override suspend fun generate(request: ProposalRequest): ProposalResult {
            requests += request
            return response(request)
        }
    }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    private class CaptureStoreFixture : TypedCaptureStore {
        var draft: SavedCaptureDraft? = null
        var nextSaveGate: CompletableDeferred<Unit>? = null
        var nextSaveFailure: CaptureValidationProblem? = null
        var nextApprovalGate: CompletableDeferred<Unit>? = null
        var failSpeechSave = false
        var failApproval = false
        var failNextLoad = false
        var nextLoadGate: CompletableDeferred<Unit>? = null
        var approvalCalls = 0
            private set
        var approved = false
            private set
        val writes = mutableListOf<CaptureForm>()

        override suspend fun listDrafts(): List<CaptureDraftSummary> = draft?.let {
            listOf(CaptureDraftSummary(it.id, it.form.explanation, it.originalExplanation != null))
        }.orEmpty()

        override suspend fun loadDraft(id: String): SavedCaptureDraft? {
            nextLoadGate?.also { nextLoadGate = null }?.await()
            if (failNextLoad) {
                failNextLoad = false
                throw IOException("Draft load failed")
            }
            return draft?.takeIf { it.id == id }
        }

        override suspend fun saveSpeech(id: String, expectedVersion: Long?, text: String, final: Boolean): SavedCaptureDraft? {
            nextSaveGate?.also { nextSaveGate = null }?.await()
            if (failSpeechSave) throw IOException("Speech save failed")
            if (draft?.version != expectedVersion) return null
            return SavedCaptureDraft(
                id,
                (expectedVersion ?: -1) + 1,
                CaptureForm(explanation = text),
                text.takeIf { final },
                isSpeech = true,
                previewReady = false,
            ).also { draft = it }
        }

        override suspend fun save(id: String, expectedVersion: Long?, form: CaptureForm): SavedCaptureDraft? {
            writes += form
            val failure = nextSaveFailure.also { nextSaveFailure = null }
            nextSaveGate?.also { nextSaveGate = null }?.await()
            if (failure != null) throw CaptureValidationException(failure)
            if (draft?.version != expectedVersion) return null
            if (expectedVersion == null && form.explanation.isBlank()) {
                throw CaptureValidationException(CaptureValidationProblem.EXPLANATION_REQUIRED)
            }
            val current = draft
            return SavedCaptureDraft(
                id,
                (expectedVersion ?: -1) + 1,
                form,
                current?.originalExplanation,
                isSpeech = current?.isSpeech == true,
                previewReady = current?.previewReady == true,
            ).also { draft = it }
        }

        override suspend fun preparePreview(id: String, expectedVersion: Long): SavedCaptureDraft? {
            val current = draft?.takeIf { it.id == id && it.version == expectedVersion } ?: return null
            return current.copy(
                version = current.version + 1,
                form = current.form.copy(noteTitle = "", noteBody = current.form.explanation),
                originalExplanation = current.form.explanation,
                previewReady = true,
            ).also { draft = it }
        }

        override suspend fun approve(id: String, expectedVersion: Long): String? {
            approvalCalls++
            val current = draft?.takeIf { it.id == id && it.version == expectedVersion } ?: return null
            nextApprovalGate?.also { nextApprovalGate = null }?.await()
            if (failApproval) throw IOException("Approval failed")
            if (current.form.questions.any { it.prompt.isBlank() || it.answer.isBlank() }) {
                throw CaptureValidationException(CaptureValidationProblem.INCOMPLETE_QUESTION)
            }
            approved = true
            draft = null
            return "approved-concept"
        }

        override suspend fun discard(id: String, expectedVersion: Long): WriteResult {
            if (draft?.takeIf { it.id == id }?.version != expectedVersion) return WriteResult.STALE
            draft = null
            return WriteResult.APPLIED
        }
    }
}
