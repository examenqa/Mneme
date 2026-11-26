export const BODY_LIMIT_BYTES = 16 * 1024;
const MAX_INPUT_TEXT_BYTES = 8 * 1024;
const MAX_CAPTURE_CHARACTERS = 6000;
const MAX_EXCERPT_CHARACTERS = 1000;
const MAX_EVIDENCE_CHARACTERS = 240;
const MAX_EVIDENCE_ITEMS = 3;
const MAX_QUESTIONS = 5;
const MAX_TITLE_CHARACTERS = 120;
const MAX_NOTE_CHARACTERS = 1200;
const MAX_MNEMONIC_CHARACTERS = 240;
const MAX_PROMPT_CHARACTERS = 240;
const MAX_ANSWER_CHARACTERS = 480;

type RelatedId = "related-1" | "related-2";
type SourceId = "capture" | RelatedId;

export interface ProposalRequest {
  version: 1;
  operationId: string;
  requestId: string;
  attempt: 1 | 2;
  captureText: string;
  excerpts: { id: RelatedId; text: string }[];
}

interface Evidence {
  sourceId: SourceId;
  quote: string;
}

interface ProposalQuestion {
  prompt: string;
  answer: string;
  evidence: Evidence[];
}

export interface Proposal {
  title: string;
  core: string;
  addedExplanation: string;
  contradictions: string;
  mnemonic: string;
  evidence: Evidence[];
  questions: ProposalQuestion[];
}

const encoder = new TextEncoder();
const decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });
const UUID_FORMAT = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const INVALID_TEXT = /[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f-\u009f\ud800-\udfff]/u;

export class BodyLimitError extends Error {}

// Cancel on overflow or abort without waiting for the upstream to finish.
export async function readJson(
  body: ReadableStream<Uint8Array> | null,
  maxBytes: number,
  signal?: AbortSignal,
): Promise<unknown> {
  if (signal?.aborted) throw new DOMException("Request aborted", "AbortError");
  if (body === null) throw new SyntaxError("Missing JSON body");
  const reader = body.getReader();
  const bytes = new Uint8Array(maxBytes);
  const cancel = () => { void reader.cancel().catch(() => {}); };
  signal?.addEventListener("abort", cancel, { once: true });
  try {
    let length = 0;
    for (;;) {
      const chunk = await reader.read();
      if (signal?.aborted) throw new DOMException("Request aborted", "AbortError");
      if (chunk.done) break;
      if (chunk.value.byteLength > maxBytes - length) throw new BodyLimitError();
      bytes.set(chunk.value, length);
      length += chunk.value.byteLength;
    }
    let json: string;
    try {
      json = decoder.decode(bytes.subarray(0, length));
    } catch {
      throw new SyntaxError("Malformed UTF-8");
    }
    return JSON.parse(json) as unknown;
  } finally {
    signal?.removeEventListener("abort", cancel);
    cancel();
    reader.releaseLock();
  }
}

export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isExactRecord(value: unknown, keys: readonly string[]): value is Record<string, unknown> {
  return isRecord(value) && Object.keys(value).length === keys.length &&
    keys.every(key => Object.prototype.hasOwnProperty.call(value, key));
}

function isText(value: unknown, maxCharacters: number, allowEmpty = false): value is string {
  return typeof value === "string" && (value.length === 0 ? allowEmpty : !!value.trim()) &&
    value.length <= maxCharacters * 2 && !INVALID_TEXT.test(value) &&
    [...value].length <= maxCharacters;
}

export function isUuid(value: unknown): value is string {
  return typeof value === "string" && UUID_FORMAT.test(value);
}

function isRelatedId(value: unknown): value is RelatedId {
  return value === "related-1" || value === "related-2";
}

export function parseRequest(value: unknown): ProposalRequest | null {
  if (!isExactRecord(value, ["version", "operationId", "requestId", "attempt", "captureText", "excerpts"])) {
    return null;
  }
  const { version, operationId, requestId, attempt, captureText, excerpts } = value;
  if (version !== 1 || !isUuid(operationId) || !isUuid(requestId) || operationId === requestId ||
      (attempt !== 1 && attempt !== 2) || !isText(captureText, MAX_CAPTURE_CHARACTERS) ||
      !Array.isArray(excerpts) || excerpts.length > 2) return null;

  const related: ProposalRequest["excerpts"] = [];
  let inputBytes = encoder.encode(captureText).byteLength;
  for (const excerpt of excerpts) {
    if (!isExactRecord(excerpt, ["id", "text"]) || !isRelatedId(excerpt.id) ||
        !isText(excerpt.text, MAX_EXCERPT_CHARACTERS) || related.some(item => item.id === excerpt.id)) {
      return null;
    }
    inputBytes += encoder.encode(excerpt.text).byteLength;
    related.push({ id: excerpt.id, text: excerpt.text });
  }
  if (inputBytes > MAX_INPUT_TEXT_BYTES) return null;
  return { version, operationId, requestId, attempt, captureText, excerpts: related };
}

function isEvidenceList(value: unknown, sources: ReadonlyMap<SourceId, string>): value is Evidence[] {
  if (!Array.isArray(value) || value.length < 1 || value.length > MAX_EVIDENCE_ITEMS) return false;
  const seen = new Set<string>();
  for (const item of value) {
    if (!isExactRecord(item, ["sourceId", "quote"]) ||
        (item.sourceId !== "capture" && !isRelatedId(item.sourceId)) ||
        !isText(item.quote, MAX_EVIDENCE_CHARACTERS) ||
        sources.get(item.sourceId)?.includes(item.quote) !== true) return false;
    const span = `${item.sourceId}:${item.quote}`;
    if (seen.has(span)) return false;
    seen.add(span);
  }
  return true;
}

export function parseProposal(value: unknown, request: ProposalRequest): Proposal | null {
  if (!isExactRecord(value, ["title", "core", "addedExplanation", "contradictions", "mnemonic", "evidence", "questions"])) {
    return null;
  }
  const { title, core, addedExplanation, contradictions, mnemonic, evidence, questions } = value;
  const sources = new Map<SourceId, string>([["capture", request.captureText]]);
  for (const { id, text } of request.excerpts) sources.set(id, text);
  if (!isText(title, MAX_TITLE_CHARACTERS) || !isText(core, MAX_NOTE_CHARACTERS) ||
      !isText(addedExplanation, MAX_NOTE_CHARACTERS, true) ||
      !isText(contradictions, MAX_NOTE_CHARACTERS, true) ||
      [...core, ...addedExplanation, ...contradictions].length > MAX_NOTE_CHARACTERS ||
      !isText(mnemonic, MAX_MNEMONIC_CHARACTERS, true) || !isEvidenceList(evidence, sources) ||
      !Array.isArray(questions) || questions.length < 1 || questions.length > MAX_QUESTIONS) return null;

  const validatedQuestions: ProposalQuestion[] = [];
  for (const question of questions) {
    if (!isExactRecord(question, ["prompt", "answer", "evidence"]) ||
        !isText(question.prompt, MAX_PROMPT_CHARACTERS) || !isText(question.answer, MAX_ANSWER_CHARACTERS) ||
        !isEvidenceList(question.evidence, sources)) return null;
    validatedQuestions.push({ prompt: question.prompt, answer: question.answer, evidence: question.evidence });
  }
  return { title, core, addedExplanation, contradictions, mnemonic, evidence, questions: validatedQuestions };
}

function objectSchema(properties: Record<string, object>) {
  return { type: "object", properties, required: Object.keys(properties), additionalProperties: false };
}

const evidenceSchema = {
  type: "array",
  minItems: 1,
  maxItems: MAX_EVIDENCE_ITEMS,
  items: objectSchema({
    sourceId: { type: "string", enum: ["capture", "related-1", "related-2"] },
    quote: { type: "string", description: "Verbatim source substring, at most 240 characters." },
  }),
};

export const proposalSchema = objectSchema({
  title: { type: "string", description: "At most 120 characters." },
  core: { type: "string", description: "Concise source-supported explanation with qualifications intact." },
  addedExplanation: { type: "string", description: "Clearly separated elaboration, or an empty string." },
  contradictions: { type: "string", description: "Conflicts or uncertainty to check, or an empty string." },
  mnemonic: { type: "string", description: "Optional mnemonic of at most 240 characters, or an empty string." },
  evidence: evidenceSchema,
  questions: {
    type: "array",
    minItems: 1,
    maxItems: MAX_QUESTIONS,
    items: objectSchema({
      prompt: { type: "string", description: "Specific recall prompt of at most 240 characters." },
      answer: { type: "string", description: "Source-grounded answer of at most 480 characters." },
      evidence: evidenceSchema,
    }),
  },
});
