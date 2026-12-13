import { CONNECTION, DELIVERY, EVENT, OUTPUT, POLL_MIN_MS, RECONNECT_MIN_MS, RECOVERY_MAX_MS, SILENCE_MS, isActive } from "../constants/chat.ts";
import { readEvents } from "../api/chatStream.ts";
import { combineSignals, HttpError } from "../api/http.ts";
import type { ChatApi } from "../api/chat.ts";
import type { RunAction, RunState } from "../state/chatRunReducer.ts";

interface RunReader {
  api: Pick<ChatApi, "events" | "state">;
  signal: AbortSignal;
  state: () => RunState;
  apply: (action: RunAction) => void;
  blocked: () => void;
}

function sleep(ms: number, signal: AbortSignal) {
  return new Promise<void>(resolve => {
    if (signal.aborted) { resolve(); return; }
    const finish = () => {
      clearTimeout(timer);
      signal.removeEventListener("abort", finish);
      resolve();
    };
    const timer = setTimeout(finish, ms);
    signal.addEventListener("abort", finish, { once: true });
  });
}

function canRetryRead(error: unknown) {
  if (error instanceof HttpError) return error.status === 408 || error.status === 429 || error.status >= 500;
  // Fetch reports network failures as TypeError. The silence timer aborts only the local stream.
  return error instanceof TypeError
    || (error instanceof DOMException && (error.name === "AbortError" || error.name === "TimeoutError"));
}

async function refreshSnapshot(reader: RunReader, signal: AbortSignal) {
  const snapshot = await reader.api.state(reader.state().runId, signal);
  if (signal.aborted) return;
  if (snapshot.runId !== reader.state().runId) throw new Error("Unexpected run snapshot");
  reader.apply({ kind: "snapshot", value: snapshot });
}

async function consume(reader: RunReader) {
  const local = new AbortController();
  const signal = combineSignals(reader.signal, local.signal);
  let timer = setTimeout(() => local.abort(), SILENCE_MS);
  let progressed = false;
  try {
    const response = await reader.api.events(reader.state().runId, reader.state().snapshotSeq, signal);
    if (response.status === 204) return { snapshotOnly: true, progressed };
    reader.apply({ kind: "connection", value: CONNECTION.live });
    const image = reader.state().outputType === OUTPUT.image;
    let lastCheck = performance.now();
    for await (const event of readEvents(response, image)) {
      if (signal.aborted) break;
      if (event.kind === EVENT.heartbeat) {
        // Images have no text deltas. Keep a healthy stream, but still reconcile lost notifications.
        clearTimeout(timer);
        if (performance.now() - lastCheck >= SILENCE_MS) {
          await refreshSnapshot(reader, signal);
          if (signal.aborted || !isActive(reader.state().status)) break;
          if (reader.state().deliveryMode === DELIVERY.snapshot) return { snapshotOnly: true, progressed };
          lastCheck = performance.now();
        }
        timer = setTimeout(() => local.abort(), SILENCE_MS);
        continue;
      }
      if (event.runId !== reader.state().runId) throw new Error("Unexpected run event");
      if (event.kind === EVENT.terminal) return { snapshotOnly: false, progressed, terminal: true };
      const before = reader.state().snapshotSeq;
      reader.apply({ kind: "delta", value: event });
      if (reader.state().missing !== null) break;
      if (reader.state().snapshotSeq > before) {
        progressed = true;
        clearTimeout(timer);
        timer = setTimeout(() => local.abort(), SILENCE_MS);
      }
    }
    return { snapshotOnly: false, progressed };
  } finally {
    clearTimeout(timer);
    local.abort();
  }
}

export async function followChatRun(reader: RunReader) {
  let reconnectDelay = RECONNECT_MIN_MS;
  let pollDelay = POLL_MIN_MS;
  while (!reader.signal.aborted && isActive(reader.state().status)) {
    let delay: number;
    let polling = false;
    try {
      await refreshSnapshot(reader, reader.signal);
      if (reader.signal.aborted) return;
      const active = reader.state();
      if (!isActive(active.status)) return;
      if (active.deliveryMode === DELIVERY.snapshot || active.missing !== null) {
        polling = active.missing === null;
        delay = pollDelay;
        pollDelay = Math.min(pollDelay * 2, RECOVERY_MAX_MS);
      } else {
        const result = await consume(reader);
        if (reader.signal.aborted || !isActive(reader.state().status)) return;
        if (result.terminal) {
          reader.apply({ kind: "connection", value: CONNECTION.confirming });
          continue;
        }
        polling = result.snapshotOnly;
        reconnectDelay = result.progressed ? RECONNECT_MIN_MS : Math.min(reconnectDelay * 2, RECOVERY_MAX_MS);
        delay = polling ? pollDelay : reconnectDelay;
      }
    } catch (error) {
      if (reader.signal.aborted) return;
      if (!canRetryRead(error)) { reader.blocked(); return; }
      delay = error instanceof HttpError && error.retryAfterMs !== null ? error.retryAfterMs : reconnectDelay;
      reconnectDelay = Math.min(reconnectDelay * 2, RECOVERY_MAX_MS);
    }
    reader.apply({ kind: "connection", value: polling ? CONNECTION.polling : CONNECTION.recovering });
    if (!reader.signal.aborted) await sleep(Math.min(delay, 2_147_483_000) + Math.random() * 250, reader.signal);
  }
}
