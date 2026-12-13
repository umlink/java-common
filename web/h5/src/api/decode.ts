import { DELIVERY, OUTPUT, ROLE, RUN } from "../constants/chat.ts";
import type { AcceptedRun, ActiveRun, ChatMessage, History, RunSnapshot, Session, SessionPage } from "../types/chat.ts";

export type Decoder<T> = (x: unknown) => T;
export function object(x: unknown): Record<string, unknown> {
  if (!x || typeof x !== "object" || Array.isArray(x)) throw new Error("Invalid JSON object");
  return x as Record<string, unknown>;
}
export function string(x: unknown): string {
  if (typeof x !== "string") throw new Error("Invalid string");
  return x;
}
export function seq(x: unknown): number {
  if (typeof x !== "number" || !Number.isSafeInteger(x) || x < 0) throw new Error("Invalid sequence");
  return x;
}
function member<T extends string>(x: unknown, choices: readonly T[]): T {
  const match = choices.find(value => value === x);
  if (!match) throw new Error("Unknown protocol value");
  return match;
}
function nullable<T>(x: unknown, decode: Decoder<T>): T | null {
  return x === null ? null : decode(x);
}
function array<T>(x: unknown, decode: Decoder<T>): T[] {
  if (!Array.isArray(x)) throw new Error("Invalid list");
  return x.map(decode);
}
export function compactionStatus(value: unknown) {
  const x = object(value);
  return {
    jobId: string(x.jobId), status: member(x.status, ["PENDING", "RUNNING", "SKIPPED", "FAILED", "COMPLETED"] as const),
    reason: nullable(x.reason, string), savedUnits: nullable(x.savedUnits, seq),
  };
}

export function compactAccepted(value: unknown) {
  const id = string(object(value).jobId);
  if (!id) throw new Error("Missing compaction ID");
  return id;
}

export function contextUsage(value: unknown) {
  const x = object(value);
  const available = seq(x.available);
  const estimated = seq(x.estimated);
  if (estimated > available) throw new Error("Invalid context usage");
  return {
    compaction: nullable(x.compaction ?? null, value => {
      const info = object(value);
      return { automatic: info.automatic === true, summarized: info.summarized === true,
        canCompact: info.canCompact === true, active: nullable(info.active, compactionStatus) };
    }),
    available, estimated, includedTurns: seq(x.includedTurns),
    coverage: member(x.coverage, ["COMPLETE", "CAPACITY", "TURN_TOO_LARGE", "SCAN_LIMIT"] as const),
    lastUsage: nullable(x.lastUsage, value => {
      const usage = object(value);
      return {
        promptTokens: nullable(usage.promptTokens, seq), completionTokens: nullable(usage.completionTokens, seq),
        totalTokens: nullable(usage.totalTokens, seq),
      };
    }),
  };
}

export function session(value: unknown): Session {
  const x = object(value);
  return { id: string(x.id), title: string(x.title), createdAt: string(x.createdAt), updatedAt: string(x.updatedAt) };
}
export function sessionPage(value: unknown): SessionPage {
  const x = object(value);
  const beforeUpdatedAt = nullable(x.nextBeforeUpdatedAt, string);
  const beforeId = nullable(x.nextBeforeId, string);
  if ((beforeUpdatedAt === null) !== (beforeId === null)) throw new Error("Unpaired cursor");
  return { sessions: array(x.sessions, session), next: beforeUpdatedAt && beforeId ? { beforeUpdatedAt, beforeId } : null };
}
function active(value: unknown): ActiveRun {
  const x = object(value);
  return {
    runId: string(x.runId),
    assistantMessageId: string(x.assistantMessageId),
    status: member(x.status, Object.values(RUN)),
  };
}
function message(value: unknown): ChatMessage {
  const x = object(value);
  return {
    ...modelInfo(x), attachments: array(x.attachments ?? [], fileInfo),
    id: string(x.id), messageSeq: seq(x.messageSeq), role: member(x.role, Object.values(ROLE)),
    errorCode: nullable(x.errorCode ?? null, string),
    body: string(x.body), createdAt: string(x.createdAt), runId: nullable(x.runId, string),
    finishedAt: typeof x.finishedAt === "string" ? x.finishedAt : null,
    status: nullable(x.status, s => member(s, Object.values(RUN))), snapshotSeq: nullable(x.snapshotSeq, seq),
  };
}
export function history(value: unknown): History {
  const x = object(value);
  return {
    messages: array(x.messages, message),
    nextBeforeMessageSeq: nullable(x.nextBeforeMessageSeq, seq),
    activeRun: nullable(x.activeRun, active),
  };
}
export function accepted(value: unknown): AcceptedRun {
  return { ...active(value), userMessageId: string(object(value).userMessageId) };
}
export function snapshot(value: unknown): RunSnapshot {
  const x = object(value);
  return {
    totalTokens: x.usage == null ? null : nullable(object(x.usage).totalTokens ?? null, seq),
    ...modelInfo(x), ...active(value), attachments: array(x.attachments ?? [], fileInfo),
    deliveryMode: member(x.deliveryMode, Object.values(DELIVERY)),
    text: string(x.text), snapshotSeq: seq(x.snapshotSeq), errorCode: nullable(x.errorCode, string),
  };
}

export function fileInfo(value: unknown) {
  const x = object(value);
  return { id: string(x.id), fileName: string(x.fileName), mimeType: string(x.mimeType), byteSize: seq(x.byteSize) };
}

export function choices(value: unknown) {
  return array(value, item => {
    const x = object(item);
    const types = x.fileTypes == null ? null : object(x.fileTypes);
    return {
      fileTypes: types ? {
        images: array(types.images, string), text: array(types.text, string), documents: array(types.documents, string),
      } : undefined,
      outputType: member(x.outputType ?? OUTPUT.text, Object.values(OUTPUT)),
      modelId: string(x.modelId), modelVersion: string(x.modelVersion), displayName: string(x.displayName),
      provider: string(x.provider), supportsMultimodal: x.supportsMultimodal === true, textFiles: x.textFiles === true,
      reasoningEfforts: array(x.reasoningEfforts, string),
    };
  });
}

declare const __LOCAL_FILES__: boolean;

export function access(value: unknown) {
  const x = object(value);
  const url = new URL(string(x.url));
  const sameOrigin = typeof location !== "undefined" && url.origin === location.origin;
  if (url.protocol !== "https:" && !(sameOrigin && url.protocol === "http:")) throw new Error("Invalid file origin");
  const local = typeof __LOCAL_FILES__ !== "undefined" && __LOCAL_FILES__ && url.origin === "https://localhost:9443"
    && url.pathname.startsWith("/chat-files/chat/");
  return { url: local || sameOrigin ? url.pathname + url.search : url.href, expiresAt: Date.parse(string(x.expiresAt)) };
}

function modelInfo(x: Record<string, unknown>) {
  return {
    outputType: x.outputType == null ? undefined : member(x.outputType, Object.values(OUTPUT)),
    modelId: typeof x.modelId === "string" ? x.modelId : undefined,
    modelName: typeof x.modelName === "string" ? x.modelName : undefined,
    provider: typeof x.provider === "string" ? x.provider : undefined,
    reasoningEffort: typeof x.reasoningEffort === "string" ? x.reasoningEffort : undefined,
  };
}
