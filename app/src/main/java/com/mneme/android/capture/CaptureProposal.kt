package com.mneme.android.capture

import com.mneme.android.data.CaptureForm
import com.mneme.android.data.isValidLearningText
import com.mneme.android.proposal.NoteProposal
import com.mneme.android.proposal.ProposalRequest

internal sealed interface CaptureProposal {
    data object Idle : CaptureProposal
    data class Consent(val selectedText: String, val retryCode: String? = null) : CaptureProposal {
        val retry: Boolean get() = retryCode != null
    }
    data object Generating : CaptureProposal
    data class Ready(val proposal: NoteProposal) : CaptureProposal
    data class Failed(val code: String, val canRetry: Boolean) : CaptureProposal
}

internal data class ProposalAttempt(
    val request: ProposalRequest,
    val draftId: String,
    val draftVersion: Long,
    val form: CaptureForm,
)

internal fun isValidProposalSelection(selection: String, capture: String): Boolean =
    selection.any { !it.isWhitespace() && it != '\uFEFF' } && isValidLearningText(selection, 12_000) &&
        selection.codePointCount(0, selection.length) <= 6_000 &&
        selection.encodeToByteArray().size <= 8 * 1024 && capture.contains(selection)
