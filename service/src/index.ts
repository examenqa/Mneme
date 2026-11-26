import { authenticate, retryFingerprint } from "./auth.js";
import { BODY_LIMIT_BYTES, BodyLimitError, parseRequest, readJson } from "./protocol.js";
import { generateProposal, type ProviderResult } from "./provider.js";
import {
    MAX_BUDGET_MICRO_USD,
    QuotaLedger,
    SERVICE_DEADLINE_MS,
    type Settlement,
} from "./quota.js";

export { QuotaLedger };

interface Env {
    MNEME_AI_ENABLED?: string;
    MNEME_ACCOUNTING_VERIFIED?: string;
    MNEME_APPROVED_BUDGET_MICRO_USD?: string;
    MNEME_INSTALLATIONS?: string;
    OPENAI_API_KEY?: string;
    MNEME_QUOTAS?: DurableObjectNamespace<QuotaLedger>;
}

type ErrorCode = "disabled" | "unauthorized" | "quota" | "busy" | "duplicate" | "invalid" |
    "oversized" | "temporary" | "timeout" | "refused" | "invalid_output" | "quota_unavailable";
type Generator = typeof generateProposal;

const responseHeaders = { "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" };

const errorStatus: Record<ErrorCode, number> = {
    disabled: 503,
    unauthorized: 401,
    quota: 429,
    busy: 409,
    duplicate: 409,
    invalid: 400,
    oversized: 413,
    temporary: 503,
    timeout: 504,
    refused: 422,
    invalid_output: 502,
    quota_unavailable: 503,
};

function error(code: ErrorCode, retryable = false, status = errorStatus[code]): Response {
    return Response.json({ version: 1, error: code, retryable }, { status, headers: responseHeaders });
}

function availability(env: Env): { apiKey: string; budget: number } | null {
    if (env.MNEME_AI_ENABLED !== "true" || env.MNEME_ACCOUNTING_VERIFIED !== "true") return null;
    const amount = env.MNEME_APPROVED_BUDGET_MICRO_USD;
    const key = env.OPENAI_API_KEY;
    if (!amount || !/^[1-9][0-9]{0,6}$/.test(amount) || !key || !/^[A-Za-z0-9_-]{16,512}$/.test(key)) {
        return null;
    }
    const budget = Number(amount);
    return budget <= MAX_BUDGET_MICRO_USD ? { apiKey: key, budget } : null;
}

function abortable<T>(signal: AbortSignal, work: () => Promise<T>): Promise<T> {
    signal.throwIfAborted();
    return new Promise((resolve, reject) => {
        const abort = () => reject(signal.reason);
        signal.addEventListener("abort", abort, { once: true });
        Promise.resolve().then(() => {
            signal.throwIfAborted();
            return work();
        }).then(resolve, reject).finally(() => signal.removeEventListener("abort", abort));
    });
}

function disposition(result: ProviderResult): Settlement {
    switch (result.status) {
        case "succeeded":
        case "temporary":
            return result.status;
        case "ambiguous":
        case "cancelled":
            return "unknown";
        default:
            return "rejected";
    }
}

export function createProposalWorker(generate: Generator): ExportedHandler<Env> {
    return {
        async fetch(request, env, ctx) {
            const url = new URL(request.url);
            if (url.pathname !== "/v1/proposals" || url.search || request.method !== "POST") {
                return error("invalid", false, 404);
            }
            const config = availability(env);
            if (!config) return error("disabled");

            const deadlineAt = Date.now() + SERVICE_DEADLINE_MS;
            const signal = AbortSignal.any([request.signal, AbortSignal.timeout(SERVICE_DEADLINE_MS)]);
            let identity: Awaited<ReturnType<typeof authenticate>>;
            try {
                identity = await abortable(signal, () => authenticate(
                    request.headers.get("authorization"),
                    env.MNEME_INSTALLATIONS,
                ));
            } catch {
                return error(signal.aborted ? "timeout" : "disabled");
            }
            if (!identity) return error("unauthorized");
            if (request.headers.get("content-type")?.split(";")[0]?.trim().toLowerCase() !== "application/json") {
                return error("invalid");
            }
            const contentLength = request.headers.get("content-length");
            if (contentLength !== null && Number(contentLength) > BODY_LIMIT_BYTES) return error("oversized");

            let proposalRequest: ReturnType<typeof parseRequest>;
            try {
                const json = await abortable(signal, () => readJson(request.body, BODY_LIMIT_BYTES, signal));
                proposalRequest = parseRequest(json);
            } catch (failure) {
                if (signal.aborted) return error("timeout");
                return error(failure instanceof BodyLimitError ? "oversized" : "invalid");
            }
            if (!proposalRequest) return error("invalid");
            const requestData = proposalRequest;

            let quotas: DurableObjectStub<QuotaLedger>;
            let reservation: Awaited<ReturnType<QuotaLedger["reserve"]>>;
            try {
                if (!env.MNEME_QUOTAS) return error("quota_unavailable");
                quotas = env.MNEME_QUOTAS.getByName("mneme-proposals-v1");
                const fingerprint = await abortable(signal, () => retryFingerprint(
                    identity.token,
                    JSON.stringify([requestData.captureText, [...requestData.excerpts].sort((a, b) => a.id.localeCompare(b.id))]),
                ));
                reservation = await abortable(signal, async () => await quotas.reserve({
                    installId: identity.id,
                    operationId: requestData.operationId,
                    requestId: requestData.requestId,
                    attempt: requestData.attempt,
                    fingerprint,
                    deadlineAt,
                    approvedBudgetMicroUsd: config.budget,
                }));
            } catch {
                return error(signal.aborted ? "timeout" : "quota_unavailable");
            }
            if (!reservation.ok) return error(reservation.code);

            let result: ProviderResult;
            try {
                if (Date.now() >= deadlineAt) throw new Error("Request deadline");
                result = await abortable(signal, () => generate(requestData, config.apiKey, signal));
            } catch {
                result = { status: "ambiguous" };
            }
            const state = signal.aborted ? "unknown" : disposition(result);
            const settlement = Promise.resolve()
                .then(() => quotas.settle(reservation.lease, state))
                .catch(() => false);
            ctx.waitUntil(settlement.then(() => undefined));
            try {
                if (!await abortable(signal, () => settlement)) return error("quota_unavailable");
            } catch {
                return error("timeout");
            }

            switch (result.status) {
                case "succeeded":
                    return Response.json({
                        version: 1,
                        operationId: requestData.operationId,
                        requestId: requestData.requestId,
                        proposal: result.proposal,
                    }, { headers: responseHeaders });
                case "input_too_large":
                    return error("oversized");
                case "refused":
                    return error("refused");
                case "temporary":
                    return error("temporary", requestData.attempt === 1);
                case "ambiguous":
                case "cancelled":
                    return error("timeout");
                default:
                    return error("invalid_output");
            }
        },
    };
}

export default createProposalWorker(generateProposal);
