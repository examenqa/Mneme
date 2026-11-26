package com.mneme.android.proposal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProposalProtocolTest {
    private val request = ProposalRequest(
        operationId = "37b9e4e6-1bb3-44b6-b6da-73b25d12fd5a",
        requestId = "7acbc3d1-4154-486e-a025-542e839ebf8c",
        attempt = 1,
        captureText = "Pressure usually increases the boiling point.",
    )

    @Test
    fun decodesGroundedProposalWithAddedExplanationSeparate() {
        val outcome = decodeProposalReply(request, 200, success().encodeToByteArray()) as ProposalResult.Success
        assertEquals("Boiling point and pressure", outcome.proposal.title)
        assertEquals("This is a separate example.", outcome.proposal.addedExplanation)
        assertEquals("Pressure usually increases", outcome.proposal.questions.single().evidence.single().quote)
    }

    @Test
    fun failsClosedOnMissingFieldsMismatchesFabricatedEvidenceAndOversizedReply() {
        val replies = listOf(
            success().replace(request.requestId, request.operationId),
            success().replace("Pressure usually increases", "Pressure always increases"),
            success().replace("\"sourceId\":\"capture\"", "\"sourceId\":\"link\""),
            success().replace("\"mnemonic\":\"\",", ""),
            success().dropLast(1),
            success() + " ".repeat(PROPOSAL_HTTP_BYTES),
        )
        for (reply in replies) {
            assertEquals(ProposalResult.Failure("invalid_output"), decodeProposalReply(request, 200, reply.encodeToByteArray()))
        }
    }

    @Test
    fun onlyFirstExplicitlyRetryableTemporaryFailureAllowsRetry() {
        val temporary = """{"version":1,"error":"temporary","retryable":true}""".encodeToByteArray()
        val timeout = """{"version":1,"error":"timeout","retryable":true}""".encodeToByteArray()
        assertEquals(ProposalResult.Failure("temporary", retryable = true), decodeProposalReply(request, 503, temporary))
        assertEquals(ProposalResult.Failure("temporary"), decodeProposalReply(request.copy(attempt = 2), 503, temporary))
        assertEquals(ProposalResult.Failure("timeout"), decodeProposalReply(request, 504, timeout))
    }

    @Test
    fun requestEnforcesBothCharacterAndUtf8Limits() {
        assertNotNull(encodeProposalRequest(request))
        assertNull(encodeProposalRequest(request.copy(captureText = "\uFEFF")))
        assertNull(encodeProposalRequest(request.copy(requestId = request.operationId)))
        assertNull(encodeProposalRequest(request.copy(captureText = "a".repeat(6_001))))
        assertNull(encodeProposalRequest(request.copy(captureText = "😀".repeat(2_049))))
        assertNull(encodeProposalRequest(request.copy(excerpts = listOf(ProposalExcerpt("untrusted", "a")))))
    }

    @Test
    fun acceptsOnlyCanonicalUnpaddedInstallationTokenShape() {
        val encodedShape = "a".repeat(42) + "E"
        assertTrue(isInstallationToken(encodedShape))
        assertFalse(isInstallationToken(encodedShape + "="))
        assertFalse(isInstallationToken(encodedShape.dropLast(1) + "B"))
        assertFalse(isInstallationToken(" " + encodedShape))
    }

    private fun success() = """
        {"version":1,"operationId":"${request.operationId}","requestId":"${request.requestId}","proposal":{
            "title":"Boiling point and pressure","core":"Pressure usually increases boiling point.",
            "addedExplanation":"This is a separate example.","contradictions":"","mnemonic":"",
            "evidence":[{"sourceId":"capture","quote":"Pressure usually increases"}],
            "questions":[{"prompt":"How does pressure usually affect boiling point?","answer":"It increases it.",
            "evidence":[{"sourceId":"capture","quote":"Pressure usually increases"}]}]}}
    """.trimIndent()
}
