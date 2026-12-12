import { useChatInputs } from "@/hooks/useChatInputs";
import { effortName } from "@/state/chatInputs";
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { MessageCircle } from "lucide-react";
import type { ChatApi } from "@/api/chat";
import { CHAT_ERROR, ROLE, RUN, isActive, isRetryable } from "@/constants/chat";
import { useChatHistory } from "@/hooks/useChatSessions";
import { useChatRun } from "@/hooks/useChatRun";
import { Button } from "@/components/ui/button";
import { Empty, EmptyDescription, EmptyHeader, EmptyMedia, EmptyTitle } from "@/components/ui/empty";
import type { RunStatus, Session } from "@/types/chat";
import { ChatComposer } from "./ChatComposer";
import { ChatMessageList } from "./ChatMessageList";
import type { DisplayMessage } from "./ChatMessageList";

export function ChatConversation({ api, sessionId, refreshSessions, onStarted }: {
  api: ChatApi;
  sessionId: string | null;
  refreshSessions: () => Promise<void>;
  onStarted: (session: Session) => void;
}) {
  const [draft, setDraft] = useState("");
  const layoutRef = useRef<HTMLDivElement>(null);
  const footerRef = useRef<HTMLDivElement>(null);
  const { history, error: historyError, paging, more, refresh } = useChatHistory(api, sessionId);
  const latestAssistant = history?.messages.findLast(message => message.role === ROLE.assistant);
  const inputs = useChatInputs(api, latestAssistant);
  const { run, terminal, error, pending, busy, inserts, resume, send, stop, regenerate } =
    useChatRun(api, sessionId, refresh, refreshSessions, onStarted, inputs.models, history);

  useEffect(() => { if (history?.activeRun) resume(history.activeRun); }, [history?.activeRun, resume]);

  useLayoutEffect(() => {
    const layout = layoutRef.current;
    const footer = footerRef.current;
    if (!layout || !footer) return;
    // Leave room for the composer when the scroll position reaches the latest reply.
    const reserveFooter = () => layout.style.setProperty("--chat-footer-height", footer.offsetHeight + "px");
    reserveFooter();
    const observer = new ResizeObserver(reserveFooter);
    observer.observe(footer);
    return () => observer.disconnect();
  }, []);

  const items = useMemo(() => {
    const messages = new Map<string, DisplayMessage>();
    const loaded = history?.messages ?? [];
    for (const message of loaded) {
      messages.set(message.id, { id: message.id, role: message.role,
        attachments: message.attachments,
        modelLabel: message.modelName ? message.modelName + " · " + effortName(message.reasoningEffort) : undefined,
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
        messages.set(run.assistantMessageId, {
          modelLabel: run.modelName ? run.modelName + " · " + effortName(run.reasoningEffort)
            : messages.get(run.assistantMessageId)?.modelLabel,
          id: run.assistantMessageId, role: ROLE.assistant, body: run.text });
      }
    }
    return [...messages.values()].filter(message => message.body !== "" || message.attachments?.length);
  }, [history?.messages, inserts, run, terminal]);

  const active = Boolean(run && isActive(run.status))
    || Boolean(history?.activeRun && history.activeRun.runId !== run?.runId);
  const latestRun = run && run.assistantMessageId === latestAssistant?.id ? run : null;
  const retryRun = pending?.kind === "regenerate" ? pending.runId : latestAssistant?.runId;
  const canRegenerate = !active && retryRun && (pending?.kind === "regenerate"
    || (!pending && isRetryable(latestRun?.status ?? latestAssistant?.status ?? null)));
  const status = error ?? historyError ?? runStatus(active ? run : latestRun, latestAssistant?.status)
    ?? (sessionId && !history ? "正在加载对话" : null);
  const showWelcome = !active && items.length === 0 && (!sessionId || history !== null);

  return (
    <div ref={layoutRef} className="grid min-h-0 flex-1 grid-rows-[minmax(0,1fr)_auto]">
      <div className="col-start-1 row-span-2 row-start-1 min-h-0 min-w-0">
        <ChatMessageList api={api} onReference={busy || active || pending || inputs.uploading ? undefined : inputs.reference}
          items={items} streamingId={run?.connection === "live" ? run.assistantMessageId : null}
          earlier={history?.nextBeforeMessageSeq != null}
          loadingEarlier={paging} loadEarlier={more} />
      </div>
      {showWelcome && (
        <Empty className="pointer-events-none col-start-1 row-start-1 p-6 pt-[var(--chat-header-height)]">
          <EmptyHeader>
            <EmptyMedia variant="icon"><MessageCircle aria-hidden="true" /></EmptyMedia>
            <EmptyTitle>今天想聊些什么？</EmptyTitle>
            <EmptyDescription>问个问题、了解一个主题，或说说你想做的事。</EmptyDescription>
          </EmptyHeader>
        </Empty>
      )}
      <div ref={footerRef} data-slot="chat-footer"
        className="pointer-events-none z-10 col-start-1 row-start-2 min-w-0 bg-transparent px-3 pt-2
          pb-[max(1rem,env(safe-area-inset-bottom))] md:px-5">
        {(status || canRegenerate) && (
          <div className="mx-auto flex max-w-3xl items-center justify-between gap-3 px-2 pb-2">
            <div role={error || historyError ? "alert" : "status"}
              className={error || historyError ? "text-sm text-destructive" : "text-sm text-muted-foreground"}>{status}</div>
            {canRegenerate && <Button variant="outline" size="sm" className="pointer-events-auto" disabled={busy || (!pending && (!inputs.ready || inputs.files.length > 0))}
              onClick={() => { if (retryRun) void regenerate(retryRun, inputs.retryOptions); }}>{pending?.kind === "regenerate" ? "重试发送" : "重新生成"}</Button>}
          </div>
        )}
        <ChatComposer api={api} inputs={inputs} draft={draft} onDraft={setDraft} active={active} sending={busy}
          disabled={(sessionId !== null && !history) || pending?.kind === "regenerate"}
          retrySend={pending?.kind === "send"}
          onSend={() => { void send(draft, inputs.sendOptions).then(ok => { if (ok) { setDraft(""); inputs.clear(); } }); }}
          onStop={() => { void stop(); }} />
      </div>
    </div>
  );
}

function runStatus(run: ReturnType<typeof useChatRun>["run"], historical?: RunStatus | null) {
  if (run?.connection === "recovering" && isActive(run.status)) return "正在恢复对话";
  switch (run?.status ?? historical) {
    case RUN.pending: return "排队中";
    case RUN.running: return "正在生成";
    case RUN.cancelled: return "已停止";
    case RUN.failed: return "生成失败";
    case RUN.interrupted:
      if (run?.errorCode === CHAT_ERROR.queueTimeout) return "排队超时";
      if (run?.errorCode === CHAT_ERROR.outputLimit) return "回复达到输出上限";
      return "生成中断";
    default: return null;
  }
}
