import { EVENT, MAX_SSE_EVENT_BYTES } from "../constants/chat.ts";
import type { ChatEvent } from "../types/chat.ts";
import { object, seq, string } from "./decode.ts";
import { httpError } from "./http.ts";

export function createSseParser(includeHeartbeat = false) {
  let tail = "";
  let event = "";
  let id: string | null = null;
  let data: string[] = [];
  let size = 0;

  function dispatch(): ChatEvent | null {
    try {
      if (!data.length || (event !== EVENT.delta && event !== EVENT.terminal)) return null;
      const x = object(JSON.parse(data.join("\n")));
      const runId = string(x.runId);
      if (event === EVENT.terminal) {
        if (id !== null) throw new Error("Terminal must not carry a cursor");
        return { kind: EVENT.terminal, runId };
      }
      const n = seq(x.seq);
      if (n === 0 || id !== String(n)) throw new Error("Invalid delta cursor");
      return { kind: EVENT.delta, runId, seq: n, text: string(x.text) };
    } finally {
      event = "";
      id = null;
      data = [];
      size = 0;
    }
  }

  function line(value: string): ChatEvent | null {
    if (value === "") return dispatch();
    if (value.startsWith(":")) {
      return includeHeartbeat && value.slice(1).trim() === EVENT.heartbeat ? { kind: EVENT.heartbeat } : null;
    }
    const colon = value.indexOf(":");
    const name = colon === -1 ? value : value.slice(0, colon);
    const raw = colon === -1 ? "" : value.slice(colon + 1);
    const payload = raw.startsWith(" ") ? raw.slice(1) : raw;
    if (name === "event") event = payload;
    if (name === "id") id = payload;
    if (name === "data") data.push(payload);
    size += value.length;
    if (size > MAX_SSE_EVENT_BYTES) throw new Error("Oversized SSE event");
    return null;
  }

  return (chunk: string, eof = false): ChatEvent[] => {
    const input = tail + chunk;
    const events: ChatEvent[] = [];
    let start = 0;
    for (let i = 0; i < input.length; i++) {
      const ch = input[i];
      if (ch !== "\r" && ch !== "\n") continue;
      if (ch === "\r" && i === input.length - 1 && !eof) break;
      const value = line(input.slice(start, i));
      if (value) events.push(value);
      if (ch === "\r" && input[i + 1] === "\n") i++;
      start = i + 1;
    }
    tail = eof ? "" : input.slice(start);
    if (tail.length + size > MAX_SSE_EVENT_BYTES) throw new Error("Oversized SSE event");
    return events;
  };
}

export async function* readEvents(response: Response, includeHeartbeat = false): AsyncGenerator<ChatEvent> {
  if (!response.ok) throw await httpError(response);
  if (response.status === 204) return;
  if (!response.body || !response.headers.get("Content-Type")?.startsWith("text/event-stream")) {
    throw new Error("Not an SSE response");
  }
  const parser = createSseParser(includeHeartbeat);
  const decoder = new TextDecoder("utf-8", { fatal: true });
  const reader = response.body.getReader();
  try {
    for (;;) {
      const chunk = await reader.read();
      let text: string;
      try {
        text = decoder.decode(chunk.value, { stream: !chunk.done });
      } catch {
        throw new Error("Invalid UTF-8 in SSE response");
      }
      yield* parser(text, chunk.done);
      if (chunk.done) return;
    }
  } finally {
    try { await reader.cancel(); } catch { /* Abort already closed the stream. */ }
    reader.releaseLock();
  }
}
