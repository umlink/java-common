import { useEffect, useMemo, useState } from "react";
import type { ChatApi } from "@/api/chat";
import { CHAT_ERROR, ROLE, RUN, isActive, isRetryable } from "@/constants/chat";
import { useChatHistory } from "@/hooks/useChatSessions";
import { useChatRun } from "@/hooks/useChatRun";
import { Button } from "@/components/ui/button";
import { ChatComposer } from "./ChatComposer";
import { ChatMessageList } from "./ChatMessageList";
import type { DisplayMessage } from "./ChatMessageList";

export function ChatConversation({ api, sessionId }: { api: ChatApi; sessionId: string }) {
  const [draft, setDraft] = useState("");
  const { history, error: historyError, paging, more, refresh } = useChatHistory(api, sessionId);
  const { run, terminal, error, pending, busy, inserts, resume, send, stop, regenerate } =
    useChatRun(api, sessionId, refresh);

  useEffect(() => { if (history?.activeRun) resume(history.activeRun); }, [history?.activeRun, resume]);

  const items = useMemo(() => {
    const messages = new Map<string, DisplayMessage>();
    const loaded = history?.messages ?? [];
    for (const message of loaded) {
      messages.set(message.id, { id: message.id, role: message.role,
        body: terminal.get(message.id)?.text ?? message.body });
    }
    for (const { value, text } of inserts) {
      if (text !== null && !messages.has(value.userMessageId)) {
        messages.set(value.userMessageId, { id: value.userMessageId, role: ROLE.user, body: text });
      }
      const result = terminal.get(value.assistantMessageId);
      if (result && !messages.has(value.assistantMessageId)) {
        messages.set(value.assistantMessageId, { id: value.assistantMessageId, role: ROLE.assistant, body: result.text });
      }
    }
    if (run) {
      const existing = loaded.find(m => m.id === run.assistantMessageId);
      // Until the snapshot arrives, a live history response may already include a newer persisted prefix.
      if (run.text || !isActive(run.status) || !existing?.body) {
        messages.set(run.assistantMessageId, { id: run.assistantMessageId, role: ROLE.assistant, body: run.text });
      }
    }
    return [...messages.values()].filter(message => message.body !== "");
  }, [history?.messages, inserts, run, terminal]);

  const active = run ? isActive(run.status) : Boolean(history?.activeRun);
  const latestAssistant = history?.messages.findLast(message => message.role === ROLE.assistant);
  const retryRun = run?.runId ?? latestAssistant?.runId ?? null;
  const canRegenerate = !active && retryRun !== null
    && isRetryable(run?.status ?? latestAssistant?.status ?? null)
    && (pending === null || pending.kind === "regenerate");
  const status = error ?? historyError ?? runStatus(run) ?? (!history ? "正在加载对话" : null);

  return (
    <>
      <div className="min-h-0 flex-1">
        <ChatMessageList items={items} earlier={history?.nextBeforeMessageSeq != null}
          loadingEarlier={paging} loadEarlier={more} />
      </div>
      <div className="shrink-0 bg-background px-3 pt-2 pb-[max(1rem,env(safe-area-inset-bottom))] md:px-5">
        {(status || canRegenerate) && (
          <div className="mx-auto flex max-w-3xl items-center justify-between gap-3 px-2 pb-2">
            <div role={error || historyError ? "alert" : "status"}
              className={error || historyError ? "text-sm text-destructive" : "text-sm text-muted-foreground"}>{status}</div>
            {canRegenerate && <Button variant="outline" className="min-h-11" disabled={busy}
              onClick={() => { if (retryRun) void regenerate(retryRun); }}>重新生成</Button>}
          </div>
        )}
        <ChatComposer draft={draft} onDraft={setDraft} active={active} sending={busy}
          disabled={!history || pending?.kind === "regenerate"}
          retrySend={pending?.kind === "send"}
          onSend={() => { void send(draft).then(ok => { if (ok) setDraft(""); }); }}
          onStop={() => { void stop(); }} />
      </div>
    </>
  );
}

function runStatus(run: ReturnType<typeof useChatRun>["run"]) {
  if (!run) return null;
  if (run.connection === "recovering" && isActive(run.status)) return "正在恢复对话";
  switch (run.status) {
    case RUN.pending: return "排队中";
    case RUN.running: return "正在生成";
    case RUN.cancelled: return "已停止";
    case RUN.failed: return "生成失败";
    case RUN.interrupted:
      if (run.errorCode === CHAT_ERROR.queueTimeout) return "排队超时";
      if (run.errorCode === CHAT_ERROR.outputLimit) return "回复达到输出上限";
      return "生成中断";
    default: return null;
  }
}
