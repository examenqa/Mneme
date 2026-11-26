import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { Miniflare } from "miniflare";

const modulesRoot = fileURLToPath(new URL("../", import.meta.url));
const scriptPath = fileURLToPath(new URL("./fixture-worker.mjs", import.meta.url));
const requestUrl = "http://localhost/v1/proposals";

function installation(id = "local-install") {
    const token = randomBytes(32).toString("base64url");
    return { token, entry: { id, sha256: createHash("sha256").update(token).digest("hex") } };
}

function runtime(t, { installations = [installation()], bindings = {}, quotas = true } = {}) {
    const worker = new Miniflare({
        modules: true,
        scriptPath,
        modulesRoot,
        modulesRules: [{ type: "ESModule", include: ["**/*.js"] }],
        compatibilityDate: "2026-07-30",
        compatibilityFlags: ["enable_request_signal"],
        cf: false,
        durableObjects: quotas ? { MNEME_QUOTAS: { className: "QuotaLedger", useSQLite: true } } : undefined,
        bindings: {
            MNEME_AI_ENABLED: "true",
            MNEME_ACCOUNTING_VERIFIED: "true",
            MNEME_APPROVED_BUDGET_MICRO_USD: "2000000",
            MNEME_INSTALLATIONS: JSON.stringify(installations.map(({ entry }) => entry)),
            OPENAI_API_KEY: "fixture-provider-never-contacted",
            ...bindings,
        },
    });
    t.after(() => worker.dispose());
    const send = (payload, options = {}) => worker.dispatchFetch(requestUrl, {
        method: "POST",
        headers: {
            "Content-Type": "application/json",
            Authorization: `Bearer ${options.token ?? installations[0].token}`,
        },
        body: typeof payload === "string" ? payload : JSON.stringify(payload),
        signal: options.signal,
    });
    return { worker, send };
}

function request(overrides = {}) {
    return {
        version: 1,
        operationId: randomUUID(),
        requestId: randomUUID(),
        attempt: 1,
        captureText: "Ice expands as water freezes.",
        excerpts: [],
        ...overrides,
    };
}

async function expectError(response, status, code, retryable = false) {
    assert.equal(response.status, status);
    assert.deepEqual(await response.json(), { version: 1, error: code, retryable });
}

test("disabled live gate, unverified accounting and invalid approved budget fail closed", async (t) => {
    for (const bindings of [
        { MNEME_AI_ENABLED: "false" },
        { MNEME_ACCOUNTING_VERIFIED: "false" },
        { MNEME_APPROVED_BUDGET_MICRO_USD: "2000001" },
    ]) {
        const { send } = runtime(t, { bindings });
        await expectError(await send(request()), 503, "disabled");
    }
});

test("the current installation allowlist revokes old credentials", async (t) => {
    const revoked = installation();
    const replacement = installation(revoked.entry.id);
    const { send } = runtime(t, { installations: [replacement] });
    await expectError(await send(request(), { token: revoked.token }), 401, "unauthorized");
    const payload = request();
    const response = await send(payload);
    assert.equal(response.status, 200);
    assert.equal(response.headers.get("Cache-Control"), "no-store");
    const body = await response.json();
    assert.equal(body.operationId, payload.operationId);
    assert.equal(body.requestId, payload.requestId);
    assert.equal(body.proposal.core, payload.captureText);
    assert.equal(body.proposal.questions.length, 1);
});

test("transport limits, malformed input and a missing quota binding fail closed", async (t) => {
    const { send } = runtime(t);
    await expectError(await send("x".repeat(16 * 1024 + 1)), 413, "oversized");
    await expectError(await send("{"), 400, "invalid");
    await expectError(await send(request({ captureText: "x".repeat(6001) })), 400, "invalid");
    await expectError(await runtime(t, { quotas: false }).send(request()), 503, "quota_unavailable");
});

test("repeated request or operation ids cannot reserve again, even after a response", async (t) => {
    const { send } = runtime(t, { bindings: { MNEME_APPROVED_BUDGET_MICRO_USD: "15500" } });
    const first = request();
    assert.equal((await send(first)).status, 200);
    await expectError(await send(first), 409, "duplicate");
    await expectError(await send(request({ requestId: first.requestId })), 409, "duplicate");
    await expectError(await send(request({ operationId: first.operationId })), 409, "duplicate");
    assert.equal((await send(request())).status, 200);
    await expectError(await send(request()), 429, "quota");
});

test("simultaneous operations for the same installation reserve at most one in-flight attempt", async (t) => {
    const { send } = runtime(t);
    const responses = await Promise.all([
        send(request({ captureText: "Local case: slow" })),
        send(request({ captureText: "Local case: slow" })),
    ]);
    assert.deepEqual(responses.map((response) => response.status).sort(), [200, 409]);
    await expectError(responses.find((response) => response.status === 409), 409, "busy");
    assert.equal((await send(request())).status, 200);
});

test("an install cannot exceed ten attempts in the UTC day", async (t) => {
    const first = installation();
    const other = installation("independent");
    const { send } = runtime(t, { installations: [first, other] });
    for (let i = 0; i < 10; i++) assert.equal((await send(request())).status, 200);
    await expectError(await send(request()), 429, "quota");
    assert.equal((await send(request(), { token: other.token })).status, 200);
});

test("configuration budget is reserved globally before provider work, including rejected output", async (t) => {
    const first = installation();
    const second = installation("other-install");
    const { send } = runtime(t, {
        installations: [first, second],
        bindings: { MNEME_APPROVED_BUDGET_MICRO_USD: "7750" },
    });
    await expectError(await send(request({ captureText: "Local case: incomplete" })), 502, "invalid_output");
    await expectError(await send(request(), { token: second.token }), 429, "quota");
});

test("only temporary failure permits one explicit retry bound to the same input", async (t) => {
    const { send } = runtime(t);
    const first = request({ captureText: "Local case: temporary" });
    await expectError(await send(first), 503, "temporary", true);
    await expectError(await send(request({ operationId: first.operationId, attempt: 2 })), 400, "invalid");
    const retry = { ...first, requestId: randomUUID(), attempt: 2 };
    assert.equal((await send(retry)).status, 200);
    await expectError(await send({ ...retry, requestId: randomUUID() }), 409, "duplicate");
    await expectError(await send(request({ attempt: 2 })), 400, "invalid");
});

test("ambiguous work stays spent and cannot be retried under its operation id", async (t) => {
    const { send } = runtime(t);
    const first = request({ captureText: "Local case: ambiguous" });
    await expectError(await send(first), 504, "timeout");
    await expectError(await send({ ...first, requestId: randomUUID(), attempt: 2 }), 400, "invalid");
    await expectError(await send(request()), 409, "busy");
});

test("the real SQLite ledger caps 250 attempts across installations in the UTC month", async (t) => {
    const installations = Array.from({ length: 26 }, (_, index) => installation(`fixture-${index}`));
    const { send } = runtime(t, { installations });
    for (let attempt = 0; attempt < 10; attempt++) {
        const responses = await Promise.all(
            installations.slice(0, 25).map(({ token }) => send(request(), { token })),
        );
        assert.ok(responses.every(({ status }) => status === 200));
        await Promise.all(responses.map((response) => response.arrayBuffer()));
    }
    await expectError(await send(request(), { token: installations[25].token }), 429, "quota");
});

test("the 25-second service deadline aborts provider work and does not authorize retry", { timeout: 30_000 }, async (t) => {
    const { send } = runtime(t);
    const first = request({ captureText: "Local case: deadline" });
    await expectError(await send(first), 504, "timeout");
    await expectError(await send({ ...first, requestId: randomUUID(), attempt: 2 }), 400, "invalid");
});

test("a concurrent cleanup alarm removes expired metadata and keeps a purge plan for the new reservation", async (t) => {
    const { worker, send } = runtime(t);
    const old = request();
    assert.equal((await send(old)).status, 200);
    const namespace = await worker.getDurableObjectNamespace("MNEME_QUOTAS");
    const ledger = namespace.get(namespace.idFromName("mneme-proposals-v1"));
    const current = request();
    const [, response] = await Promise.all([ledger.expireForTest(old.requestId), send(current)]);
    assert.equal(response.status, 200);

    let plan;
    for (let check = 0; check < 20; check++) {
        plan = await ledger.retentionPlanForTest();
        if (plan.entries.length === 1 && plan.alarm === plan.entries[0].purge_at) break;
        await new Promise((resolve) => setTimeout(resolve, 10));
    }
    assert.equal(plan.entries.length, 1);
    assert.equal(plan.entries[0].request_id, current.requestId);
    assert.equal(plan.alarm, plan.entries[0].purge_at);
    assert.ok(plan.alarm > Date.now());
});
