package com.mneme.android.proposal

import com.mneme.android.data.isValidLearningText
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.nio.charset.CharacterCodingException

internal interface ProposalGateway {
    val available: Boolean
    suspend fun generate(request: ProposalRequest): ProposalResult
}

internal object DisabledProposalGateway : ProposalGateway {
    override val available = false
    override suspend fun generate(request: ProposalRequest) = ProposalResult.Failure("disabled")
}

@Serializable
internal data class ProposalRequest(
    val operationId: String,
    val requestId: String,
    val attempt: Int,
    val captureText: String,
    val excerpts: List<ProposalExcerpt> = emptyList(),
    val version: Int = 1,
)

@Serializable
internal data class ProposalExcerpt(val id: String, val text: String)

@Serializable
internal data class ProposalEvidence(val sourceId: String, val quote: String)

@Serializable
internal data class ProposalQuestion(
    val prompt: String,
    val answer: String,
    val evidence: List<ProposalEvidence>,
)

@Serializable
internal data class NoteProposal(
    val title: String,
    val core: String,
    val addedExplanation: String,
    val contradictions: String,
    val mnemonic: String,
    val evidence: List<ProposalEvidence>,
    val questions: List<ProposalQuestion>,
)

internal sealed interface ProposalResult {
    data class Success(val proposal: NoteProposal) : ProposalResult
    data class Failure(val code: String, val retryable: Boolean = false) : ProposalResult
}

@Serializable
private data class ProposalEnvelope(
    val version: Int,
    val operationId: String,
    val requestId: String,
    val proposal: NoteProposal,
)

@Serializable
private data class ProposalError(val version: Int, val error: String, val retryable: Boolean)

internal const val PROPOSAL_HTTP_BYTES = 16 * 1024
private val json = Json { encodeDefaults = true }
private val identifier = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private val excerptIds = setOf("related-1", "related-2")
private val errorCodes = setOf(
    "disabled", "unauthorized", "quota", "busy", "duplicate", "invalid", "oversized",
    "temporary", "timeout", "refused", "invalid_output", "quota_unavailable",
)

internal fun encodeProposalRequest(request: ProposalRequest): ByteArray? {
    if (request.version != 1 || request.attempt !in 1..2 ||
        !identifier.matches(request.operationId) || !identifier.matches(request.requestId) ||
        request.operationId == request.requestId ||
        !request.captureText.proposalText(6_000) || request.excerpts.size > 2
    ) return null
    if (request.excerpts.distinctBy(ProposalExcerpt::id).size != request.excerpts.size ||
        request.excerpts.any { it.id !in excerptIds || !it.text.proposalText(1_000) }
    ) return null
    val textBytes = request.captureText.encodeToByteArray().size +
        request.excerpts.sumOf { it.text.encodeToByteArray().size }
    if (textBytes > 8 * 1024) return null
    return json.encodeToString(request).encodeToByteArray().takeIf { it.size <= PROPOSAL_HTTP_BYTES }
}

internal fun decodeProposalReply(request: ProposalRequest, status: Int, body: ByteArray): ProposalResult {
    val invalid = ProposalResult.Failure("invalid_output")
    if (body.size > PROPOSAL_HTTP_BYTES) return invalid
    return try {
        val input = body.decodeToString(throwOnInvalidSequence = true)
        if (status == 200) {
            val response = json.decodeFromString<ProposalEnvelope>(input)
            if (response.version != 1 || response.operationId != request.operationId ||
                response.requestId != request.requestId || !response.proposal.validFor(request)
            ) invalid else ProposalResult.Success(response.proposal)
        } else {
            if (status !in 400..599) return invalid
            val error = json.decodeFromString<ProposalError>(input)
            if (error.version != 1 || error.error !in errorCodes) invalid
            else ProposalResult.Failure(
                error.error,
                error.retryable && request.attempt == 1 && error.error == "temporary",
            )
        }
    } catch (_: SerializationException) {
        invalid
    } catch (_: CharacterCodingException) {
        invalid
    }
}

private fun NoteProposal.validFor(request: ProposalRequest): Boolean {
    if (!title.proposalText(120) || !core.proposalText(1_200) ||
        !addedExplanation.proposalText(1_200, optional = true) ||
        !contradictions.proposalText(1_200, optional = true) ||
        !mnemonic.proposalText(240, optional = true) || questions.size !in 1..5 ||
        core.characters() + addedExplanation.characters() + contradictions.characters() > 1_200
    ) return false
    val sources = request.excerpts.associate { it.id to it.text } + ("capture" to request.captureText)
    fun grounded(spans: List<ProposalEvidence>): Boolean =
        spans.size in 1..3 && spans.distinct().size == spans.size && spans.all { span ->
            span.quote.proposalText(240) && sources[span.sourceId]?.contains(span.quote) == true
        }
    return grounded(evidence) && questions.all {
        it.prompt.proposalText(240) && it.answer.proposalText(480) && grounded(it.evidence)
    }
}

private fun String.characters(): Int = codePointCount(0, length)

private fun String.proposalText(limit: Int, optional: Boolean = false): Boolean =
    (any { !it.isWhitespace() && it != '\uFEFF' } || (optional && isEmpty())) &&
        isValidLearningText(this, limit * 2) && characters() <= limit
