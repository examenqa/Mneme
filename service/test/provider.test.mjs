import assert from "node:assert/strict";
import test from "node:test";
import { BODY_LIMIT_BYTES, BodyLimitError, parseProposal, parseRequest, readJson } from "../dist/protocol.js";
import { generateProposal } from "../dist/provider.js";

const request = {
  version: 1,
  operationId: "00000000-0000-4000-8000-000000000001",
  requestId: "00000000-0000-4000-8000-000000000002",
  attempt: 1,
  captureText: "In a closed container at equilibrium, vapor pressure stays constant at the same temperature.",
  excerpts: [{ id: "related-1", text: "Equilibrium does not mean evaporation stops." }],
};
const proposal = {
  title: "Vapor pressure at equilibrium",
  core: "At a fixed temperature, vapor pressure is constant at equilibrium in a closed container.",
  addedExplanation: "At equilibrium, evaporation and condensation rates are equal.",
  contradictions: "",
  mnemonic: "",
  evidence: [{ sourceId: "capture", quote: "vapor pressure stays constant at the same temperature" }],
  questions: [{
    prompt: "Does evaporation stop at equilibrium?",
    answer: "Evaporation continues.",
    evidence: [{ sourceId: "related-1", quote: "Equilibrium does not mean evaporation stops." }],
  }],
};

const countReply = value => Response.json({ object: "response.input_tokens", input_tokens: value });
const assistantMessage = content => ({ type: "message", role: "assistant", status: "completed", content: [content] });
const completed = overrides => ({
  object: "response",
  model: "gpt-6-luna",
  service_tier: "default",
  status: "completed",
  output: [assistantMessage({ type: "output_text", text: JSON.stringify(proposal), annotations: [] })],
  usage: { input_tokens: 500, output_tokens: 220, total_tokens: 720 },
  ...overrides,
});
const jsonResponse = value => Response.json(value);

function fakeProvider(...steps) {
  const calls = [];
  const fetcher = async (url, init) => {
    const step = steps[calls.length];
    calls.push({ url: String(url), init, body: JSON.parse(init.body) });
    if (step === undefined) throw new Error("Unexpected provider request");
    return step();
  };
  return { calls, fetcher };
}

async function generateWithSteps(...steps) {
  const { calls, fetcher } = fakeProvider(...steps);
  const controller = new AbortController();
  const result = await generateProposal(request, "local-test-value", controller.signal, fetcher);
  return { result, calls, signal: controller.signal };
}

test("validates request shape and separate character and UTF-8 byte limits", () => {
  assert.deepEqual(parseRequest(request), request);
  assert.notEqual(parseRequest({ ...request, captureText: "x".repeat(6000) }), null);
  for (const invalid of [
    { ...request, captureText: "x".repeat(6001) },
    { ...request, captureText: "😀".repeat(2200) },
    { ...request, captureText: "a\ud800" },
    { ...request, captureText: "a\u0000" },
    { ...request, requestId: request.operationId },
    { ...request, version: 2 },
    { ...request, attempt: 3 },
    { ...request, excerpts: [request.excerpts[0], request.excerpts[0]] },
    { ...request, excerpts: [{ id: "related-3", text: "Other material" }] },
    { ...request, excerpts: [{ id: "related-2", text: "x".repeat(1001) }] },
    { ...request, tokens: 1 },
  ]) assert.equal(parseRequest(invalid), null);
});

test("verifies exact evidence in the supplied source and rejects unknown output fields", () => {
  assert.deepEqual(parseProposal(proposal, request), proposal);
  const first = proposal.questions[0];
  for (const invalid of [
    { ...proposal, evidence: [{ sourceId: "capture", quote: "Water always boils at 100 °C." }] },
    { ...proposal, evidence: [{ sourceId: "related-2", quote: "vapor pressure" }] },
    { ...proposal, evidence: [{ sourceId: "related-1", quote: "vapor pressure" }] },
    { ...proposal, evidence: [] },
    { ...proposal, questions: [{ ...first, evidence: [{ sourceId: "capture", quote: first.evidence[0].quote }] }] },
    { ...proposal, questions: [{ ...first, answer: "😀".repeat(481) }] },
    { ...proposal, questions: [{ ...first, url: "https://example.invalid" }] },
    { ...proposal, title: "😀".repeat(121) },
    { ...proposal, core: "a".repeat(900), addedExplanation: "b".repeat(301) },
    { ...proposal, questions: [] },
    { ...proposal, questions: Array.from({ length: 6 }, () => first) },
  ]) assert.equal(parseProposal(invalid, request), null);
});

test("requires unique evidence within each list while allowing reuse across lists", () => {
  const conceptEvidence = proposal.evidence[0];
  const question = proposal.questions[0];
  const questionEvidence = question.evidence[0];
  assert.equal(parseProposal({ ...proposal, evidence: [conceptEvidence, conceptEvidence] }, request), null);
  assert.equal(parseProposal({
    ...proposal,
    questions: [{ ...question, evidence: [questionEvidence, questionEvidence] }],
  }, request), null);
  const reused = { ...proposal, questions: [{ ...question, evidence: [conceptEvidence] }] };
  assert.deepEqual(parseProposal(reused, request), reused);
});

test("reads bounded streamed JSON and cancels an oversized body", async () => {
  const encoder = new TextEncoder();
  assert.deepEqual(await readJson(new Response('{"a":3}').body, 7), { a: 3 });
  let cancelled = false;
  const stream = new ReadableStream({
    start(controller) {
      controller.enqueue(encoder.encode(" ".repeat(6)));
      controller.enqueue(encoder.encode(" ".repeat(3)));
    },
    cancel() { cancelled = true; },
  });
  await assert.rejects(readJson(stream, 8), BodyLimitError);
  assert.equal(cancelled, true);
  await assert.rejects(readJson(new Response(new Uint8Array([0xc0, 0xaf])).body, 8), SyntaxError);
});

test("aborting a pending bounded read cancels its stream", async () => {
  const controller = new AbortController();
  let cancelled = false;
  const body = new ReadableStream({ cancel() { cancelled = true; } });
  const read = readJson(body, 16, controller.signal);
  controller.abort();
  await assert.rejects(read, { name: "AbortError" });
  assert.equal(cancelled, true);
});

test("counts the exact prompt and schema, then uses one stateless Standard generation", async () => {
  const { result, calls, signal } = await generateWithSteps(() => countReply(500), () => jsonResponse(completed()));
  assert.deepEqual(result, { status: "succeeded", proposal, inputTokens: 500, outputTokens: 220 });
  assert.deepEqual(calls.map(call => call.url), [
    "https://api.openai.com/v1/responses/input_tokens",
    "https://api.openai.com/v1/responses",
  ]);
  const [counted, generated] = calls;
  for (const call of calls) {
    assert.equal(call.init.method, "POST");
    assert.equal(call.init.redirect, "error");
    assert.equal(call.init.signal, signal);
    assert.equal(call.body.model, "gpt-6-luna");
    assert.deepEqual(call.body.reasoning, { effort: "none" });
    assert.equal(call.body.tool_choice, "none");
    assert.deepEqual(call.body.tools, []);
    assert.equal(call.body.truncation, "disabled");
    assert.equal(call.body.text.format.strict, true);
    assert.deepEqual(JSON.parse(call.body.input[0].content[0].text).sources, [
      { id: "capture", text: request.captureText },
      ...request.excerpts,
    ]);
  }
  const { background, store, stream, service_tier, prompt_cache_options, max_output_tokens, ...shared } = generated.body;
  assert.deepEqual(shared, counted.body);
  assert.equal(service_tier, "default");
  assert.equal(store, false);
  assert.equal(background, false);
  assert.equal(stream, false);
  assert.equal(max_output_tokens, 1500);
  assert.deepEqual(prompt_cache_options, { mode: "explicit", ttl: "30m" });
});

test("rejects an oversized or malformed count before any generation", async () => {
  const oversize = await generateWithSteps(() => countReply(8001));
  assert.deepEqual(oversize.result, { status: "input_too_large" });
  assert.equal(oversize.calls.length, 1);
  const malformed = await generateWithSteps(() => countReply("42"));
  assert.deepEqual(malformed.result, { status: "invalid_output" });
  assert.equal(malformed.calls.length, 1);
});

test("refusal and incomplete results never return a partial proposal", async () => {
  const refusal = completed({ output: [assistantMessage({ type: "refusal", refusal: "Fixture refusal." })] });
  for (const [payload, status] of [[refusal, "refused"], [completed({ status: "incomplete" }), "incomplete"]]) {
    const { result, calls } = await generateWithSteps(() => countReply(500), () => jsonResponse(payload));
    assert.deepEqual(result, { status });
    assert.equal(calls.length, 2);
  }
});

test("rejects malformed output, tool actions, unapproved tier and out-of-envelope usage", async () => {
  for (const payload of [
    completed({ output: [assistantMessage({ type: "output_text", text: "{invalid" })] }),
    completed({ output: [{ type: "function_call", name: "fixture" }] }),
    completed({ service_tier: "priority" }),
    completed({ usage: null }),
    completed({ usage: { input_tokens: 8001, output_tokens: 220, total_tokens: 8221 } }),
    completed({ usage: { input_tokens: 500, output_tokens: 1501, total_tokens: 2001 } }),
  ]) {
    const { result, calls } = await generateWithSteps(() => countReply(500), () => jsonResponse(payload));
    assert.deepEqual(result, { status: "invalid_output" });
    assert.equal(calls.length, 2);
  }
});

test("the provider response stream has a 16 KiB hard limit", async () => {
  const { result } = await generateWithSteps(
    () => countReply(500),
    () => new Response(" ".repeat(BODY_LIMIT_BYTES + 1)),
  );
  assert.deepEqual(result, { status: "invalid_output" });
});

test("transport failure before generation allows a bounded explicit retry, generation failure is ambiguous", async () => {
  const networkFailure = () => { throw new TypeError("Fixture connection lost"); };
  const preflight = await generateWithSteps(networkFailure);
  assert.deepEqual(preflight.result, { status: "temporary" });
  assert.equal(preflight.calls.length, 1);
  for (const outcome of [networkFailure, () => new Response(null, { status: 503 })]) {
    const generation = await generateWithSteps(() => countReply(500), outcome);
    assert.deepEqual(generation.result, { status: "ambiguous" });
    assert.equal(generation.calls.length, 2);
  }
});

test("only definite provider rate-limit rejections qualify as temporary", async () => {
  for (const [code, status] of [["rate_limit_exceeded", "temporary"], ["insufficient_quota", "invalid_output"]]) {
    const { result, calls } = await generateWithSteps(
      () => countReply(500),
      () => Response.json({ error: { code } }, { status: 429 }),
    );
    assert.deepEqual(result, { status });
    assert.equal(calls.length, 2);
  }
});

test("cancellation aborts collection and never retries provider work", async () => {
  const controller = new AbortController();
  const { calls, fetcher } = fakeProvider(
    () => countReply(500),
    () => {
      controller.abort();
      return jsonResponse(completed());
    },
  );
  assert.deepEqual(await generateProposal(request, "local-test-value", controller.signal, fetcher), { status: "cancelled" });
  assert.equal(calls.length, 2);
});
