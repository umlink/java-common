import { useCallback, useEffect, useRef, useState } from "react";
import type { ChatApi } from "../api/chat";
import type { ChatMessage, History, Session, SessionCursor } from "../types/chat";

function merge<T extends { id: string }>(list: T[], more: T[]) {
  const entries = new Map(list.map(item => [item.id, item]));
  for (const item of more) if (!entries.has(item.id)) entries.set(item.id, item);
  return [...entries.values()];
}

export function useSessionList(api: ChatApi) {
  const [sessions, setSessions] = useState<Session[]>([]);
  const [cursor, setCursor] = useState<SessionCursor | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const scope = useRef<AbortController | null>(null);
  const paging = useRef(false);

  useEffect(() => {
    const ctl = new AbortController();
    scope.current = ctl;
    api.sessions(null, ctl.signal).then(result => {
      if (!ctl.signal.aborted) {
        // A session created from the drawer may arrive before the initial list.
        setSessions(list => merge(list, result.sessions));
        setCursor(result.next);
      }
    }).catch(() => { if (!ctl.signal.aborted) setError("暂时无法加载会话"); })
      .finally(() => { if (!ctl.signal.aborted) setLoading(false); });
    return () => ctl.abort();
  }, [api]);

  const more = async () => {
    const ctl = scope.current;
    if (!cursor || !ctl || paging.current) return;
    paging.current = true;
    try {
      const result = await api.sessions(cursor, ctl.signal);
      if (!ctl.signal.aborted) {
        setSessions(list => merge(list, result.sessions));
        setCursor(result.next);
      }
    } catch {
      if (!ctl.signal.aborted) setError("暂时无法加载更多会话");
    } finally { paging.current = false; }
  };

  const create = async () => {
    const ctl = scope.current;
    if (!ctl) return null;
    try {
      const value = await api.createSession(ctl.signal);
      if (ctl.signal.aborted) return null;
      setSessions(list => merge([value], list));
      setError(null);
      return value;
    } catch {
      if (!ctl.signal.aborted) setError("暂时无法新建会话");
      return null;
    }
  };
  return { sessions, cursor, error, loading, more, create };
}

export function useChatHistory(api: ChatApi, sessionId: string) {
  const [history, setHistory] = useState<History | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [paging, setPaging] = useState(false);
  const scope = useRef<AbortController | null>(null);
  const flight = useRef(false);
  const firstPageRequest = useRef(0);

  const refresh = useCallback(async (ctl = scope.current) => {
    if (!ctl || ctl.signal.aborted) return;
    const revision = ++firstPageRequest.current;
    const current = () => !ctl.signal.aborted && revision === firstPageRequest.current;
    try {
      const value = await api.history(sessionId, null, ctl.signal);
      if (!current()) return;
      setHistory(previous => {
        const tail = previous?.messages.at(-1);
        const head = value.messages[0];
        // Another device may have appended more than one page while this tab was away.
        // Replace a disconnected window so its fresh cursor can load the missing history.
        if (!previous || !tail || (head && head.messageSeq > tail.messageSeq + 1)) return value;
        return { ...value, nextBeforeMessageSeq: previous.nextBeforeMessageSeq,
          messages: merge(value.messages, previous.messages).sort(bySeq) };
      });
      setError(null);
    } catch {
      if (current()) setError("暂时无法加载对话");
    }
  }, [api, sessionId]);

  useEffect(() => {
    const ctl = new AbortController();
    scope.current = ctl;
    void refresh(ctl);
    return () => ctl.abort();
  }, [refresh]);

  async function more() {
    const cursor = history?.nextBeforeMessageSeq;
    const ctl = scope.current;
    if (cursor === null || cursor === undefined || !ctl || flight.current) return;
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

  return { history, error, paging, more, refresh };
}

const bySeq = (a: ChatMessage, b: ChatMessage) => a.messageSeq - b.messageSeq;
