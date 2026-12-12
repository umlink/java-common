import { DELIVERY, RUN, isActive } from "../constants/chat.ts";
import type { Delta, RunSnapshot, ActiveRun } from "../types/chat.ts";

export interface RunState extends RunSnapshot {
  missing: number | null;
  connection: "opening" | "live" | "recovering" | "closed";
}
export type RunAction =
  | { kind: "snapshot"; value: RunSnapshot }
  | { kind: "delta"; value: Delta }
  | { kind: "connection"; value: RunState["connection"] };

export function initialRun(run: ActiveRun): RunState {
  return {
    ...run, text: "", snapshotSeq: 0, errorCode: null, missing: null,
    deliveryMode: DELIVERY.stream, connection: "opening",
  };
}

export function reduceRun(state: RunState, action: RunAction): RunState {
  if (state.connection === "closed" || !isActive(state.status)) return state;
  if (action.kind === "connection") return { ...state, connection: action.value };
  if (action.value.runId !== state.runId) return state;
  if (action.kind === "delta") {
    if (state.deliveryMode === DELIVERY.snapshot || state.missing !== null || action.value.seq <= state.snapshotSeq) {
      return state;
    }
    if (action.value.seq !== state.snapshotSeq + 1) {
      return { ...state, missing: state.snapshotSeq + 1, connection: "recovering" };
    }
    return { ...state, status: RUN.running, text: state.text + action.value.text,
      snapshotSeq: action.value.seq, connection: "live" };
  }
  const snapshot = action.value;
  if (snapshot.assistantMessageId !== state.assistantMessageId) throw new Error("Unexpected snapshot message");
  if (!isActive(snapshot.status)) return { ...snapshot, missing: null, connection: "closed" };

  const mode = state.deliveryMode === DELIVERY.snapshot ? state.deliveryMode : snapshot.deliveryMode;
  const status = state.status === RUN.running ? state.status : snapshot.status;
  if (snapshot.snapshotSeq < state.snapshotSeq) return { ...state, deliveryMode: mode, status };
  const missing = state.missing !== null && snapshot.snapshotSeq < state.missing ? state.missing : null;
  return { ...state, ...snapshot, status, missing, deliveryMode: mode };
}
