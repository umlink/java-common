import { useCallback, useEffect, useLayoutEffect, useRef, useState } from "react";
import { CHAT_ERROR, CONNECTION, OUTPUT, RUN, isActive } from "../constants/chat";
import type { ChatApi } from "../api/chat";
import { newRequestId, combineSignals, HttpError } from "../api/http";
import { followChatRun } from "./followChatRun";
import { confirmTransfer } from "./chatConfirm";
import { addProvisional, isFinal } from "../state/chatDisplay";
import { initialRun, matchesResult, reduceRun } from "../state/chatRunReducer";
import type { RunAction, RunState } from "../state/chatRunReducer";
import type { ActiveRun, AcceptedRun, ChatFile, ChatMessage, History, ModelChoice, Provisional, RetryOptions, Session, SendOptions } from "../types/chat";

type Operation =
  | { kind: "send"; key: string; text: string; files: ChatFile[]; options?: SendOptions }
  | { kind: "regenerate"; key: string; runId: string; continuation?: boolean; options?: RetryOptions };

const modelChangedMessage = "模型或档位已变更，请刷新后重选";

function actionMessage(error: unknown) {
  if (!(error instanceof HttpError)) return "操作结果未确认，请使用原请求重试";
  switch (error.code) {
    case CHAT_ERROR.modelChanged: return modelChangedMessage;
    case CHAT_ERROR.providerBlocked: return "当前策略禁止跨服务商发送，请另开会话";
    case CHAT_ERROR.attachmentUnavailable: return "附件不可用，请重新上传并发送新消息";
    case CHAT_ERROR.unsupportedFile: return "附件格式、大小或模型能力不匹配";
    case CHAT_ERROR.contextLimit: return "超出模型输入上限，请缩短问题、精简文件或减少图片";
    case CHAT_ERROR.systemBusy: return "系统繁忙，请稍后重试";
    case CHAT_ERROR.busy: return "该会话已有生成任务";
    case CHAT_ERROR.conflict: return "请求内容发生冲突";
    case CHAT_ERROR.retryNotAllowed: return "当前回复已不能重试";
    case CHAT_ERROR.throttled: return "操作太频繁，请稍后再试";
    default: return error.status === 408 || error.status >= 500 ? "服务暂不可用，操作结果未确认" : "当前操作未成功";
  }
}

function savedTerminal(message: ChatMessage, run: ActiveRun) {
  return message.role === "assistant" && message.id === run.assistantMessageId
    && message.runId === run.runId && isFinal(message.status);
}

export function useChatRun(api: ChatApi, sessionId: string | null, refreshHistory: () => Promise<History | undefined>,
                           refreshSessions: () => Promise<void>, onStarted: (session: Session) => void,
                           models: ModelChoice[], history: History | null) {
  const [run, setRun] = useState<RunState | null>(null);
  const [inserts, setInserts] = useState<Provisional[]>([]);
  const [actionError, setActionError] = useState<string | null>(null);
  const [readBlocked, setReadBlocked] = useState(false);
  const [pending, setPending] = useState<Operation | null>(null);
  const [busy, setBusy] = useState(false);
  const live = useRef<RunState | null>(null);
  const consumed = useRef(new Set<string>());
  const scope = useRef<AbortController | null>(null);
  const connection = useRef<AbortController | null>(null);
  const following = useRef<Promise<void>>(Promise.resolve());
  const working = useRef(false);
  const canceling = useRef<string | null>(null);
  const [stoppingId, setStoppingId] = useState<string | null>(null);
  const paint = useRef<number | null>(null);

  function discardPaint() {
    if (paint.current !== null) cancelAnimationFrame(paint.current);
    paint.current = null;
  }
  const previousTail = useRef<History["messages"][number] | undefined>(undefined);
  const [terminal, setTerminal] = useState<ReadonlyMap<string, RunState>>(new Map());

  useLayoutEffect(() => {
    if (!history) return;
    const { messages } = history;
    const tail = previousTail.current;
    const jumped = tail && messages.length > 0 && messages[0].messageSeq > tail.messageSeq;
    previousTail.current = messages.at(-1);
    const loaded = new Map(messages.map(message => [message.id, message]));
    // A disconnected page owns a fresh cursor. Older replies must return through pagination.
    const current = live.current;
    const saved = current && loaded.get(current.assistantMessageId);
    const finished = current && saved && isActive(current.status) && savedTerminal(saved, current);
    const displaced = current && !saved && (jumped || tail?.runId === current.runId);
    if (current && history.activeRun?.runId !== current.runId && (finished || displaced)) {
      connection.current?.abort();
      discardPaint();
      live.current = null;
      setRun(null);
      setReadBlocked(false);
    }
    setInserts(items => items.length === 0 ? items : items.filter(({ value }) =>
      !loaded.has(value.assistantMessageId) && (!jumped || history.activeRun?.runId === value.runId)));
    setTerminal(items => {
      const kept = new Map(items);
      for (const [id, result] of items) {
        const saved = loaded.get(id);
        if (jumped || (saved && matchesResult(saved, result))) kept.delete(id);
      }
      return kept.size === items.size ? items : kept;
    });
  }, [history]);

  const apply = useCallback((action: RunAction) => {
    const before = live.current;
    if (!before || before.connection === CONNECTION.closed) return;
    const next = reduceRun(before, action);
    if (next === before) return;
    if (action.kind === "snapshot") setReadBlocked(false);
    live.current = next;
    // Consume every sequence immediately. Only the visible prefix is frame-limited.
    if (action.kind === "delta" && next.missing === null) {
      if (paint.current !== null) return;
      paint.current = requestAnimationFrame(() => {
        paint.current = null;
        if (live.current !== next) setRun(live.current);
      });
    } else discardPaint();
    setRun(next);
    if (!isActive(next.status)) {
      setTerminal(items => new Map(items).set(next.assistantMessageId, next));
      void refreshHistory();
      void refreshSessions();
    }
  }, [refreshHistory, refreshSessions]);

  const startFollower = useCallback(() => {
    const ctl = scope.current;
    const item = live.current;
    if (!ctl || ctl.signal.aborted || !item || !isActive(item.status)) return;
    const runId = item.runId;
    connection.current?.abort();
    if (item.connection === CONNECTION.live) apply({ kind: "connection", value: CONNECTION.recovering });
    const attach = new AbortController();
    connection.current = attach;
    following.current = following.current.then(async () => {
      if (attach.signal.aborted || ctl.signal.aborted || live.current?.runId !== runId) return;
      await followChatRun({
        api,
        signal: combineSignals(attach.signal, ctl.signal),
        state: () => live.current ?? item,
        apply,
        blocked: () => setReadBlocked(true),
      });
    }).catch(() => { if (!attach.signal.aborted && !ctl.signal.aborted) setReadBlocked(true); });
  }, [api, apply]);

  useEffect(() => {
    const ctl = new AbortController();
    const seen = consumed.current;
    scope.current = ctl;
    function restore() {
      if (document.visibilityState !== "visible") return;
      // A different tab may have started or finished a run while this one was idle.
      void refreshHistory();
      void refreshSessions();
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
      discardPaint();
      live.current = null;
    };
  }, [refreshHistory, refreshSessions, startFollower]);

  const resume = useCallback((active: ActiveRun | null) => {
    if (!active || consumed.current.has(active.runId) || (live.current && isActive(live.current.status))) return;
    consumed.current.add(active.runId);
    setReadBlocked(false);
    const next = initialRun(active);
    live.current = next;
    setRun(next);
    startFollower();
  }, [startFollower]);

  function confirmProvider(op: Operation): Operation | null {
    let options = op.options;
    let provider;
    if (options && "modelId" in options) {
      const { modelId, modelVersion } = options;
      provider = models.find(m => m.modelId === modelId && m.modelVersion === modelVersion)?.provider;
    } else if (op.kind === "regenerate") {
      const saved = history?.messages.findLast(m => m.runId === op.runId);
      // Only a saved legacy text row establishes that the server will use the current default.
      if (saved && !saved.modelId && options?.outputType !== OUTPUT.image) {
        const target = models.find(m => m.modelId === "default");
        provider = target?.provider;
        if (target) options = { modelId: target.modelId, modelVersion: target.modelVersion };
      } else {
        const source = saved ?? (run?.runId === op.runId ? run : undefined);
        if (source?.modelId) provider = source.provider;
      }
    }
    if (!provider) {
      setActionError(modelChangedMessage);
      return null;
    }
    const source = options?.outputType === OUTPUT.image ? "image" : op.kind;
    if (!confirmTransfer(provider, source)) return null;
    const key = newRequestId();
    if (op.kind === "regenerate") return { ...op, key, options: { ...options, allowProviderChange: true } };
    return op.options ? { ...op, key, options: { ...op.options, allowProviderChange: true } } : null;
  }

  async function submit(op: Operation, signal: AbortSignal) {
    let value: AcceptedRun;
    if (op.kind === "regenerate") {
      value = op.continuation
        ? await api.continueReply(op.runId, op.key, signal, op.options)
        : await api.regenerate(op.runId, op.key, signal, op.options);
    } else if (sessionId) {
      value = await api.send(sessionId, op.text, op.key, signal, op.options);
    } else {
      const session = await api.start(op.text, op.key, signal, op.options);
      if (signal.aborted) return false;
      onStarted(session);
      return true;
    }
    if (signal.aborted) return false;
    setPending(null);
    const replaces = op.kind === "regenerate" && op.continuation ? op.runId : undefined;
    setInserts(items => addProvisional(items, op.kind === "send"
      ? { value, text: op.text, files: op.files } : { value, text: null, replaces }));
    setReadBlocked(false);
    const next = initialRun({ ...value, status: RUN.pending });
    if (replaces) {
      const previous = live.current;
      next.text = previous?.runId === replaces ? previous.text
        : history?.messages.findLast(m => m.runId === replaces)?.body ?? "";
    }
    consumed.current.add(value.runId);
    live.current = next;
    setRun(next);
    if (isActive(value.status)) {
      startFollower();
      void refreshHistory();
    } else {
      // On a terminal replay, history supplies the reply and the header reads usage once.
      void refreshHistory().then(page => {
        if (live.current !== next) return;
        if (page?.activeRun?.runId === next.runId || !page?.messages.some(message => savedTerminal(message, next))) {
          startFollower();
        }
      });
    }
    void refreshSessions();
    return true;
  }

  async function execute(op: Operation): Promise<boolean> {
    const ctl = scope.current;
    if (!ctl || ctl.signal.aborted || working.current) return false;
    working.current = true;
    setBusy(true);
    setActionError(null);
    try {
      while (!ctl.signal.aborted) {
        try {
          return await submit(op, ctl.signal);
        } catch (error) {
          if (ctl.signal.aborted) return false;
          if (error instanceof HttpError && error.status === 400
              && error.code === CHAT_ERROR.confirmProvider && !op.options?.allowProviderChange) {
            setPending(null);
            const confirmed = confirmProvider(op);
            if (!confirmed) return false;
            op = confirmed;
            continue;
          }
          const ambiguous = !(error instanceof HttpError) || error.status >= 500 || error.status === 408
            || (pending === op && error.status === 429);
          setPending(ambiguous ? op : null);
          setActionError(actionMessage(error));
          if (error instanceof HttpError && error.status === 409) void refreshHistory();
          return false;
        }
      }
      return false;
    } finally {
      working.current = false;
      if (!ctl.signal.aborted) setBusy(false);
    }
  }

  const send = (text: string, files: ChatFile[], options?: SendOptions) => execute(pending?.kind === "send"
    ? pending : { kind: "send", text, files, options, key: newRequestId() });
  const regenerate = (runId: string, options?: RetryOptions, continuation = false) =>
    execute(pending?.kind === "regenerate" ? pending
      : { kind: "regenerate", runId, options, continuation, key: newRequestId() });

  async function stop() {
    const ctl = scope.current;
    const current = live.current;
    if (!ctl || !current || !isActive(current.status) || canceling.current === current.runId) return;
    canceling.current = current.runId;
    setStoppingId(current.runId);
    try {
      const result = await api.cancel(current.runId, ctl.signal);
      if (!ctl.signal.aborted && live.current?.runId === current.runId) {
        apply({ kind: "snapshot", value: result });
        if (live.current && !isActive(live.current.status)) connection.current?.abort();
      }
    } catch {
      if (!ctl.signal.aborted && live.current?.runId === current.runId) startFollower();
    } finally {
      if (canceling.current === current.runId) {
        canceling.current = null;
        if (!ctl.signal.aborted) setStoppingId(null);
      }
    }
  }
  const error = actionError ?? (readBlocked ? "暂时无法读取当前任务" : null);
  const stopping = stoppingId === run?.runId && isActive(run.status);
  return { run, terminal, stopping, readBlocked, error, pending, busy, inserts, resume, send, stop, regenerate };
}
