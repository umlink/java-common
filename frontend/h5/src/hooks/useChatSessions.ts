import { useCallback, useEffect, useRef, useState } from "react";
import { HttpError } from "../api/http";
import { ROLE } from "../constants/chat";
import { waitForRetry } from "./waitForRetry";
import type { ChatApi } from "../api/chat";
import type { ChatMessage, History, Session, SessionCursor } from "../types/chat";

function merge<T extends { id: string }>(list: T[], more: T[]) {
  const entries = new Map(list.map(item => [item.id, item]));
  for (const item of more) if (!entries.has(item.id)) entries.set(item.id, item);
  return [...entries.values()];
}

const byRecent = (a: Session, b: Session) => b.updatedAt.localeCompare(a.updatedAt) || b.id.localeCompare(a.id);

export function useSessionList(api: ChatApi) {
  const [sessions, setSessions] = useState<Session[]>([]);
  const [cursor, setCursor] = useState<SessionCursor | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const scope = useRef<AbortController | null>(null);
  const paging = useRef(false);
  const pagedFrom = useRef<Session | undefined>(undefined);
  const revision = useRef(0);

  const refresh = useCallback(async () => {
    const ctl = scope.current;
    if (!ctl || ctl.signal.aborted) return;
    const request = ++revision.current;
    const isCurrent = () => !ctl.signal.aborted && request === revision.current;
    try {
      const result = await api.sessions(null, ctl.signal);
      if (!isCurrent()) return;
      setLoading(false);
      // The refreshed page is authoritative inside its time range, including remote deletions.
      const boundary = result.sessions.at(-1);
      setSessions(list => result.next && boundary
        ? merge(result.sessions, list.filter(item => byRecent(item, boundary) > 0))
        : result.sessions);
      // Reuse the older cursor only while the refreshed page overlaps the loaded range.
      if (pagedFrom.current && result.next && boundary && byRecent(boundary, pagedFrom.current) >= 0) {
        pagedFrom.current = result.sessions[0];
      } else {
        // A user may have paged with the old cursor while this refresh was in flight.
        revision.current++;
        pagedFrom.current = undefined;
        setCursor(result.next);
      }
      setError(null);
    } catch {
      if (isCurrent()) {
        setLoading(false);
        setError("暂时无法加载会话");
      }
    }
  }, [api]);

  useEffect(() => {
    const ctl = new AbortController();
    scope.current = ctl;
    void refresh();
    return () => ctl.abort();
  }, [refresh]);

  const more = async () => {
    const ctl = scope.current;
    if (!cursor || !ctl || paging.current) return;
    paging.current = true;
    const request = revision.current;
    try {
      const result = await api.sessions(cursor, ctl.signal);
      if (!ctl.signal.aborted && request === revision.current) {
        pagedFrom.current = sessions[0];
        setSessions(list => merge(list, result.sessions).sort(byRecent));
        setCursor(result.next);
      }
    } catch {
      if (!ctl.signal.aborted && request === revision.current) setError("暂时无法加载更多会话");
    } finally { paging.current = false; }
  };

  const addSession = (value: Session) => {
    // Supersede any list snapshot taken before the first message was accepted.
    revision.current++;
    if (loading) void refresh();
    setSessions(list => merge([value], list).sort(byRecent));
    setError(null);
  };
  async function changeSession(id: string, title: string | null) {
    const ctl = scope.current;
    if (!ctl || ctl.signal.aborted) return;
    try {
      const updated = title === null ? await api.deleteSession(id, ctl.signal)
        : await api.renameSession(id, title, ctl.signal);
      if (ctl.signal.aborted) return;
      revision.current++;
      setSessions(list => updated ? list.map(item => item.id === id ? { ...item, title: updated.title } : item)
        : list.filter(item => item.id !== id));
      setError(null);
    } catch (cause) {
      if (cause instanceof HttpError && cause.code === "SESSION_BUSY") throw new Error("请先停止当前会话的生成任务", { cause });
      throw new Error("会话操作未确认，请刷新后核对", { cause });
    }
  }

  return { sessions, cursor, error, loading, more, addSession, refresh, changeSession };
}

export function useChatHistory(api: ChatApi, sessionId: string | null) {
  const [history, setHistory] = useState<History | null>(null);
  const [removed, setRemoved] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [paging, setPaging] = useState(false);
  const scope = useRef<AbortController | null>(null);
  const flight = useRef(false);
  const firstPageRequest = useRef(0);

  const refresh = useCallback(async (initial = false) => {
    const ctl = scope.current;
    if (!sessionId || !ctl || ctl.signal.aborted) return;
    const revision = ++firstPageRequest.current;
    const current = () => !ctl.signal.aborted && revision === firstPageRequest.current;
    try {
      const read = () => api.history(sessionId, null, ctl.signal);
      const value = await read().catch(async error => {
        // The first page identifies an already accepted run. Only retry this read.
        if (!initial || !(error instanceof HttpError) || error.status !== 429 || error.retryAfterMs === null) throw error;
        await waitForRetry(error.retryAfterMs, ctl.signal);
        if (current()) return read();
      });
      if (!value || !current()) return;
      setRemoved(false);
      setHistory(previous => {
        const tail = previous?.messages.at(-1);
        const head = value.messages[0];
        if (!previous || !tail || !head) return value;
        // An adjacent assistant reply may be a continuation that hides the previous tail.
        if (head.messageSeq > tail.messageSeq + 1
            || (head.messageSeq === tail.messageSeq + 1 && head.role === ROLE.assistant)) return value;
        const older = previous.messages.filter(message => message.messageSeq < head.messageSeq);
        return { ...value, nextBeforeMessageSeq: previous.nextBeforeMessageSeq,
          messages: [...older, ...value.messages] };
      });
      setError(null);
      return value;
    } catch (cause) {
      if (!current()) return;
      if (cause instanceof HttpError && cause.status === 404 && cause.code === "NOT_FOUND") {
        setHistory(null);
        setRemoved(true);
      } else setError("暂时无法加载对话");
    }
  }, [api, sessionId]);

  useEffect(() => {
    const ctl = new AbortController();
    scope.current = ctl;
    void refresh(true);
    return () => ctl.abort();
  }, [refresh]);

  async function more() {
    const cursor = history?.nextBeforeMessageSeq;
    const ctl = scope.current;
    if (!sessionId || cursor === null || cursor === undefined || !ctl || flight.current) return;
    const revision = firstPageRequest.current;
    flight.current = true;
    setPaging(true);
    try {
      const value = await api.history(sessionId, cursor, ctl.signal);
      if (!ctl.signal.aborted) {
        setHistory(previous => previous?.nextBeforeMessageSeq === cursor ? { ...previous, nextBeforeMessageSeq: value.nextBeforeMessageSeq,
          messages: merge(previous.messages, value.messages).sort(bySeq) } : previous);
        if (revision === firstPageRequest.current) setError(null);
      }
    } catch {
      if (!ctl.signal.aborted && revision === firstPageRequest.current) setError("暂时无法加载更早消息");
    } finally {
      flight.current = false;
      if (!ctl.signal.aborted) setPaging(false);
    }
  }

  return { history, removed, error, paging, more, refresh };
}

const bySeq = (a: ChatMessage, b: ChatMessage) => a.messageSeq - b.messageSeq;
