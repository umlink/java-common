import { CONNECTION, DELIVERY, RUN, isActive } from "../constants/chat.ts";
import type { ChatFile, Delta, RunSnapshot, ActiveRun, RunStatus } from "../types/chat.ts";

export interface RunState extends RunSnapshot {
  missing: number | null;
  connection: (typeof CONNECTION)[keyof typeof CONNECTION];
}
export type RunAction =
  | { kind: "snapshot"; value: RunSnapshot }
  | { kind: "delta"; value: Delta }
  | { kind: "connection"; value: RunState["connection"] };

export function matchesResult(saved: {
  id: string; body: string; runId?: string | null; status?: RunStatus | null; attachments?: ChatFile[];
}, run: RunState) {
  return !isActive(run.status) && saved.id === run.assistantMessageId && saved.runId === run.runId
    && saved.status === run.status && saved.body === run.text
    && (saved.attachments?.length ?? 0) === (run.attachments?.length ?? 0)
    && (!saved.attachments || saved.attachments.every((file, i) => file.id === run.attachments?.[i].id));
}

export function initialRun(run: ActiveRun): RunState {
  return {
    ...run, text: "", snapshotSeq: 0, errorCode: null, missing: null,
    deliveryMode: DELIVERY.stream, connection: CONNECTION.opening,
  };
}

export function reduceRun(state: RunState, action: RunAction): RunState {
  if (!isActive(state.status)) return state;
  if (action.kind === "connection") {
    // HTTP 204 also commits this run to snapshot mode across foreground restores.
    const deliveryMode = action.value === CONNECTION.polling ? DELIVERY.snapshot : state.deliveryMode;
    return { ...state, connection: action.value, deliveryMode };
  }
  if (action.value.runId !== state.runId) return state;
  if (action.kind === "delta") {
    if (state.deliveryMode === DELIVERY.snapshot || state.missing !== null || action.value.seq <= state.snapshotSeq) {
      return state;
    }
    if (action.value.seq !== state.snapshotSeq + 1) {
      return { ...state, missing: state.snapshotSeq + 1, connection: CONNECTION.recovering };
    }
    return { ...state, status: RUN.running, text: state.text + action.value.text,
      snapshotSeq: action.value.seq, connection: CONNECTION.live };
  }
  const snapshot = action.value;
  if (snapshot.assistantMessageId !== state.assistantMessageId) throw new Error("Unexpected snapshot message");
  if (!isActive(snapshot.status)) return { ...snapshot, missing: null, connection: CONNECTION.closed };

  const mode = state.deliveryMode === DELIVERY.snapshot ? state.deliveryMode : snapshot.deliveryMode;
  const status = state.status === RUN.running ? state.status : snapshot.status;
  if (snapshot.snapshotSeq < state.snapshotSeq) return { ...state, deliveryMode: mode, status };
  const missing = state.missing !== null && snapshot.snapshotSeq < state.missing ? state.missing : null;
  return { ...state, ...snapshot, status, missing, deliveryMode: mode };
}
