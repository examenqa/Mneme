import { createProposalWorker, QuotaLedger as ProductionLedger } from "../dist/index.js";

export class QuotaLedger extends ProductionLedger {
    async expireForTest(requestId) {
        this.ctx.storage.sql.exec(
            "UPDATE proposal_attempts_v1 SET purge_at = ? WHERE request_id = ?", Date.now() - 1, requestId,
        );
        await this.ctx.storage.setAlarm(Date.now());
    }

    async retentionPlanForTest() {
        const alarm = await this.ctx.storage.getAlarm();
        const entries = this.ctx.storage.sql.exec(
            "SELECT request_id, purge_at FROM proposal_attempts_v1 ORDER BY request_id",
        ).toArray();
        return { alarm, entries };
    }
}

// Used only by the isolated simulator. The deployed entry point always uses the provider adapter.
export default createProposalWorker(async (request, _apiKey, signal) => {
    if (request.captureText === "Local case: deadline") {
        await new Promise((_, reject) => {
            signal.addEventListener("abort", () => reject(signal.reason), { once: true });
        });
    }
    if (request.captureText === "Local case: slow") {
        await new Promise((resolve, reject) => {
            const timer = setTimeout(resolve, 300);
            signal.addEventListener("abort", () => {
                clearTimeout(timer);
                reject(signal.reason);
            }, { once: true });
        });
    }
    if (request.captureText === "Local case: temporary" && request.attempt === 1) {
        return { status: "temporary" };
    }
    if (request.captureText === "Local case: ambiguous") return { status: "ambiguous" };
    if (request.captureText === "Local case: refused") return { status: "refused" };
    if (request.captureText === "Local case: incomplete") return { status: "incomplete" };

    const evidence = [{ sourceId: "capture", quote: request.captureText }];
    return {
        status: "succeeded",
        inputTokens: 100,
        outputTokens: 50,
        proposal: {
            title: "Local fixture",
            core: request.captureText,
            addedExplanation: "",
            contradictions: "",
            mnemonic: "",
            evidence,
            questions: [{ prompt: "What did the sample say?", answer: request.captureText, evidence }],
        },
    };
});
