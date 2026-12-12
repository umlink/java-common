import { CHAT_BASE, PAGE_SIZE } from "../constants/chat.ts";
import type { RetryOptions, SendOptions, SessionCursor } from "../types/chat.ts";
import { access, choices, compactAccepted, compactionStatus, contextUsage, fileInfo, accepted, history, session, sessionPage, snapshot } from "./decode.ts";
import type { Decoder } from "./decode.ts";
import { jsonResponse, requestSignal } from "./http.ts";

export type Token = (reload: boolean) => Promise<string>;

export function createChatApi(token: Token) {
  async function request(path: string, init: RequestInit = {}) {
    const send = async (reload: boolean) => {
      init.signal?.throwIfAborted();
      const bearer = await token(reload);
      init.signal?.throwIfAborted();
      const headers = new Headers(init.headers);
      headers.set("Authorization", "Bearer " + bearer);
      return fetch(CHAT_BASE + path, {
        ...init, headers, credentials: "same-origin", cache: "no-store",
      });
    };
    const first = await send(false);
    if (first.status !== 401) return first;
    await first.body?.cancel();
    return send(true);
  }

  async function read<T>(path: string, decode: Decoder<T>, signal?: AbortSignal) {
    return jsonResponse(await request(path, { signal: requestSignal(signal), headers: { Accept: "application/json" } }), decode);
  }
  async function post<T>(path: string, body: object | null, decode: Decoder<T>, signal?: AbortSignal) {
    const headers: HeadersInit = { Accept: "application/json" };
    if (body !== null) headers["Content-Type"] = "application/json";
    return jsonResponse(await request(path, {
      method: "POST", signal: requestSignal(signal), headers, body: body === null ? null : JSON.stringify(body),
    }), decode);
  }

  const sessionPath = (id: string) => "/sessions/" + encodeURIComponent(id);
  const runPath = (id: string) => "/runs/" + encodeURIComponent(id);
  return {
    models: (signal: AbortSignal) => read("/models?includeImage=true", choices, signal),
    async upload(file: File, signal: AbortSignal) {
      const body = new FormData();
      body.append("file", file);
      return jsonResponse(await request("/attachments", {
        method: "POST", body, signal: AbortSignal.any([signal, AbortSignal.timeout(90_000)]),
      }), fileInfo);
    },
    access: (id: string, purpose: "preview" | "original" | "download", signal?: AbortSignal) =>
      read("/attachments/" + encodeURIComponent(id) + "/access?purpose=" + purpose, access, signal),
    sessions(cursor: SessionCursor | null, signal?: AbortSignal) {
      const params = new URLSearchParams({ size: String(PAGE_SIZE) });
      if (cursor) {
        params.set("beforeUpdatedAt", cursor.beforeUpdatedAt);
        params.set("beforeId", cursor.beforeId);
      }
      return read("/sessions?" + params, sessionPage, signal);
    },
    context: (id: string, modelId: string, signal: AbortSignal) =>
      read(sessionPath(id) + "/context?" + new URLSearchParams({ modelId }), contextUsage, signal),
    compact: (id: string, model: Pick<SendOptions, "modelId" | "modelVersion">, clientRequestId: string,
      allowProviderChange: boolean, signal: AbortSignal) =>
      post(sessionPath(id) + "/compact", { modelId: model.modelId, modelVersion: model.modelVersion,
        clientRequestId, allowProviderChange }, compactAccepted, signal),
    compactionStatus: (id: string, jobId: string, signal: AbortSignal) =>
      read(sessionPath(id) + "/context?" + new URLSearchParams({ jobId }), compactionStatus, signal),
    renameSession: (id: string, title: string, signal: AbortSignal) =>
      post(sessionPath(id) + "/rename", { title }, session, signal),
    deleteSession: (id: string, signal: AbortSignal) =>
      post(sessionPath(id) + "/delete", null, () => undefined, signal),
    start: (text: string, clientRequestId: string, signal?: AbortSignal, options?: SendOptions) =>
      post("/sessions/start", { text, clientRequestId, ...options }, session, signal),
    history(id: string, cursor: number | null, signal?: AbortSignal) {
      const params = new URLSearchParams({ size: String(PAGE_SIZE) });
      if (cursor !== null) params.set("beforeMessageSeq", String(cursor));
      return read(sessionPath(id) + "/messages?" + params, history, signal);
    },
    send: (id: string, text: string, clientRequestId: string, signal?: AbortSignal, options?: SendOptions) =>
      post(sessionPath(id) + "/runs", { text, clientRequestId, ...options }, accepted, signal),
    state: (id: string, signal?: AbortSignal) => read(runPath(id), snapshot, signal),
    cancel: (id: string, signal?: AbortSignal) => post(runPath(id) + "/cancel", null, snapshot, signal),
    continueReply: (id: string, clientRequestId: string, signal?: AbortSignal, options?: RetryOptions) =>
      post(runPath(id) + "/continue", {
        clientRequestId, allowProviderChange: options?.allowProviderChange,
        modelVersion: options && "modelVersion" in options ? options.modelVersion : undefined,
      }, accepted, signal),
    regenerate: (id: string, clientRequestId: string, signal?: AbortSignal, options?: RetryOptions) =>
      post(runPath(id) + "/regenerate", { clientRequestId, ...options }, accepted, signal),
    events(id: string, seq: number, signal: AbortSignal) {
      return request(runPath(id) + "/events", {
        signal, headers: { Accept: "text/event-stream", "Last-Event-ID": String(seq) },
      });
    },
  };
}
export type ChatApi = ReturnType<typeof createChatApi>;
