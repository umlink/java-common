import { useCallback, useEffect, useRef, useState } from "react";
import { CHAT_ERROR, RUN, isActive } from "../constants/chat";
import type { ChatApi } from "../api/chat";
import { HttpError } from "../api/http";
import { followChatRun } from "../state/followChatRun";
import { initialRun, reduceRun } from "../state/chatRunReducer";
import type { RunAction, RunState } from "../state/chatRunReducer";
import type { ActiveRun, AcceptedRun } from "../types/chat";

type Operation = { kind: "send"; key: string; text: string } | { kind: "regenerate"; key: string; runId: string };
interface Provisional { value: AcceptedRun; text: string | null }

function actionMessage(error: unknown) {
  if (!(error instanceof HttpError)) return "连接中断，发送结果未确认";
  switch (error.code) {
    case CHAT_ERROR.busy: return "该会话已有生成任务";
    case CHAT_ERROR.conflict: return "请求内容发生冲突";
    case CHAT_ERROR.retryNotAllowed: return "当前回复不能重新生成";
    case CHAT_ERROR.throttled: return "操作太频繁，请稍后再试";
    default: return error.status >= 500 ? "服务暂不可用，操作结果未确认" : "当前操作未成功";
  }
}

export function useChatRun(api: ChatApi, sessionId: string, refreshHistory: () => Promise<void>) {
  const [run, setRun] = useState<RunState | null>(null);
  const [inserts, setInserts] = useState<Provisional[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState<Operation | null>(null);
  const [busy, setBusy] = useState(false);
  const live = useRef<RunState | null>(null);
  const consumed = useRef(new Set<string>());
  const scope = useRef<AbortController | null>(null);
  const connection = useRef<AbortController | null>(null);
  const following = useRef<Promise<void>>(Promise.resolve());
  const working = useRef(false);
  const canceling = useRef(false);
  const terminalChats = useRef(new Map<string, RunState>());
  const [terminal, setTerminal] = useState<ReadonlyMap<string, RunState>>(new Map());

  const apply = useCallback((action: RunAction) => {
    const before = live.current;
    if (!before) return;
    const next = reduceRun(before, action);
    if (next === before) return;
    live.current = next;
    setRun(next);
    if (!isActive(next.status)) {
      terminalChats.current.set(next.assistantMessageId, next);
      setTerminal(new Map(terminalChats.current));
      void refreshHistory();
    }
  }, [refreshHistory]);

  const startFollower = useCallback(() => {
    const ctl = scope.current;
    const item = live.current;
    if (!ctl || ctl.signal.aborted || !item || !isActive(item.status)) return;
    const runId = item.runId;
    connection.current?.abort();
    const attach = new AbortController();
    connection.current = attach;
    following.current = following.current.then(async () => {
      if (attach.signal.aborted || ctl.signal.aborted || live.current?.runId !== runId) return;
      await followChatRun({
        api,
        signal: AbortSignal.any([attach.signal, ctl.signal]),
        state: () => live.current ?? item,
        apply,
        blocked: () => setError("暂时无法读取当前任务"),
      });
    }).catch(() => { if (!attach.signal.aborted && !ctl.signal.aborted) setError("暂时无法读取当前任务"); });
  }, [api, apply]);

  useEffect(() => {
    const ctl = new AbortController();
    const seen = consumed.current;
    scope.current = ctl;
    function restore() {
      if (document.visibilityState !== "visible") return;
      // A different tab may have started or finished a run while this one was idle.
      void refreshHistory();
      startFollower();
    }
    function pause() { connection.current?.abort(); }
    document.addEventListener("visibilitychange", restore);
    window.addEventListener("pageshow", restore);
    window.addEventListener("pagehide", pause);
    window.addEventListener("online", restore);
    return () => {
      document.removeEventListener("visibilitychange", restore);
      window.removeEventListener("pageshow", restore);
      window.removeEventListener("pagehide", pause);
      window.removeEventListener("online", restore);
      ctl.abort();
      pause();
      seen.clear();
      live.current = null;
    };
  }, [refreshHistory, startFollower]);

  const resume = useCallback((active: ActiveRun | null) => {
    if (!active || consumed.current.has(active.runId) || (live.current && isActive(live.current.status))) return;
    consumed.current.add(active.runId);
    const next = initialRun(active);
    live.current = next;
    setRun(next);
    startFollower();
  }, [startFollower]);

  async function execute(op: Operation) {
    const ctl = scope.current;
    if (!ctl || ctl.signal.aborted || working.current) return false;
    working.current = true;
    setBusy(true);
    setError(null);
    try {
      const value = op.kind === "send"
        ? await api.send(sessionId, op.text, op.key, ctl.signal)
        : await api.regenerate(op.runId, op.key, ctl.signal);
      if (ctl.signal.aborted) return false;
      setPending(null);
      setInserts(items => [...items.filter(item => item.value.runId !== value.runId),
        { value, text: op.kind === "send" ? op.text : null }]);
      // The accepted status can already be terminal on an idempotent replay; fetch its authoritative body.
      const next = initialRun({ ...value, status: RUN.pending });
      consumed.current.add(value.runId);
      live.current = next;
      setRun(next);
      startFollower();
      void refreshHistory();
      return true;
    } catch (error) {
      if (!ctl.signal.aborted) {
        const ambiguous = !(error instanceof HttpError) || error.status >= 500;
        setPending(ambiguous ? op : null);
        setError(actionMessage(error));
        if (error instanceof HttpError && error.status === 409) void refreshHistory();
      }
      return false;
    } finally {
      working.current = false;
      if (!ctl.signal.aborted) setBusy(false);
    }
  }

  const send = (text: string) => execute(pending?.kind === "send"
    ? pending : { kind: "send", text, key: crypto.randomUUID() });
  const regenerate = (runId: string) => execute(pending?.kind === "regenerate"
    ? pending : { kind: "regenerate", runId, key: crypto.randomUUID() });

  async function stop() {
    const ctl = scope.current;
    const current = live.current;
    if (!ctl || !current || !isActive(current.status) || canceling.current) return;
    canceling.current = true;
    try {
      const result = await api.cancel(current.runId, ctl.signal);
      if (!ctl.signal.aborted) {
        apply({ kind: "snapshot", value: result });
        if (live.current && !isActive(live.current.status)) connection.current?.abort();
      }
    } catch {
      if (!ctl.signal.aborted) startFollower();
    } finally { canceling.current = false; }
  }
  return { run, terminal, error, pending, busy, inserts, resume, send, stop, regenerate };
}
