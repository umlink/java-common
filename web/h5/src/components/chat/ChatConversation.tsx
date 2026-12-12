import { useChatInputs } from "@/hooks/useChatInputs";
import { modelLabel } from "@/state/chatInputs";
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { MessageCircle } from "lucide-react";
import type { ChatApi } from "@/api/chat";
import { CHAT_ERROR, OUTPUT, ROLE, RUN, isActive, isRetryable } from "@/constants/chat";
import { useChatHistory } from "@/hooks/useChatSessions";
import { useChatRun } from "@/hooks/useChatRun";
import { Button } from "@/components/ui/button";
import { Empty, EmptyDescription, EmptyHeader, EmptyMedia, EmptyTitle } from "@/components/ui/empty";
import type { ChatFile, OutputType, RunStatus, Session } from "@/types/chat";
import { ChatComposer } from "./ChatComposer";
import { ChatMessageList } from "./ChatMessageList";
import type { DisplayMessage } from "./ChatMessageList";

function replyBody(text: string, files: ChatFile[] | undefined, type?: OutputType, status?: RunStatus | null) {
  return type === OUTPUT.image && status === RUN.completed && !files?.length ? "图片暂不可用" : text;
}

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
  const latestText = history?.messages.findLast(m => m.role === ROLE.assistant && m.outputType !== OUTPUT.image);
  const inputs = useChatInputs(api, draft, latestText);
  const { run, terminal, error, pending, busy, inserts, resume, send, stop, regenerate } =
    useChatRun(api, sessionId, refresh, refreshSessions, onStarted, inputs.catalog, history);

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
      const saved = terminal.get(message.id);
      const attachments = message.attachments.length ? message.attachments : saved?.attachments;
      messages.set(message.id, { id: message.id, role: message.role, attachments,
        modelLabel: modelLabel(message),
        body: replyBody(saved?.text ?? message.body, attachments, message.outputType, message.status) });
    }
    for (const { value, text } of inserts) {
      if (text !== null && !messages.has(value.userMessageId)) {
        messages.set(value.userMessageId, { id: value.userMessageId, role: ROLE.user, body: text });
      }
      const result = terminal.get(value.assistantMessageId);
      if (result && !messages.has(value.assistantMessageId)) {
        messages.set(value.assistantMessageId, { id: value.assistantMessageId, role: ROLE.assistant, body: result.text,
          attachments: result.attachments, modelLabel: modelLabel(result) });
      }
    }
    if (run) {
      const existing = loaded.find(m => m.id === run.assistantMessageId);
      // Until the snapshot arrives, a live history response may already include a newer persisted prefix.
      if (run.text || !isActive(run.status) || !existing?.body) {
        const attachments = run.attachments?.length ? run.attachments : existing?.attachments;
        messages.set(run.assistantMessageId, {
          attachments,
          modelLabel: modelLabel(run) ?? messages.get(run.assistantMessageId)?.modelLabel,
          id: run.assistantMessageId, role: ROLE.assistant,
          body: replyBody(run.text, attachments, run.outputType, run.status) });
      }
    }
    return [...messages.values()].filter(message => message.body !== "" || message.attachments?.length);
  }, [history?.messages, inserts, run, terminal]);

  const active = Boolean(run && isActive(run.status))
    || Boolean(history?.activeRun && history.activeRun.runId !== run?.runId);
  const latestRun = run && run.assistantMessageId === latestAssistant?.id ? run : null;
  const retryRun = pending?.kind === "regenerate" ? pending.runId : latestAssistant?.runId;
  const imageRetry = latestAssistant?.outputType === OUTPUT.image;
  const canRegenerate = !active && retryRun && (pending?.kind === "regenerate"
    || (!pending && isRetryable(latestRun?.status ?? latestAssistant?.status ?? null)
      && (imageRetry ? inputs.imageModels.length > 0 : !inputs.imageMode)));
  const retryBlocked = inputs.uploading || !!inputs.failed || inputs.files.length > 0 || (!imageRetry && !inputs.ready);
  const status = error ?? historyError ?? runStatus(active ? run : latestRun, latestAssistant?.status, imageRetry)
    ?? (sessionId && !history ? "正在加载对话" : null);
  const showWelcome = !active && items.length === 0 && (!sessionId || history !== null);

  function retry() {
    if (!retryRun) return;
    if (pending || !imageRetry) {
      void regenerate(retryRun, inputs.retryOptions);
      return;
    }
    if (!window.confirm("再次生成图片可能重复计费。确认使用原描述生成一张图片？")) return;
    const options = inputs.imageMode ? inputs.sendOptions : { outputType: OUTPUT.image };
    void regenerate(retryRun, options).then(ok => { if (ok && inputs.imageMode) inputs.toggleImage(); });
  }

  return (
    <div ref={layoutRef} className="grid min-h-0 flex-1 grid-rows-[minmax(0,1fr)_auto]">
      <div className="col-start-1 row-span-2 row-start-1 min-h-0 min-w-0">
        <ChatMessageList api={api} canReferenceImage={!!inputs.model?.supportsMultimodal}
          onReference={busy || active || pending || inputs.uploading || inputs.imageMode ? undefined : inputs.reference}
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
            {canRegenerate && <Button variant="outline" size="sm" className="pointer-events-auto" disabled={busy || (!pending && retryBlocked)}
              onClick={retry}>{pending?.kind === "regenerate" ? "重试发送" : "重新生成"}</Button>}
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

function runStatus(run: ReturnType<typeof useChatRun>["run"], historical?: RunStatus | null, image = false) {
  if (run?.connection === "recovering" && isActive(run.status)) return "正在恢复对话";
  const status = run?.status ?? historical;
  const imageOutput = run?.outputType ? run.outputType === OUTPUT.image : image;
  if (imageOutput) {
    if (run?.errorCode === CHAT_ERROR.refused) return "图片请求未通过审核";
    if (status === RUN.running) return "正在生成图片";
    if (status === RUN.cancelled) return "已停止生图，可能已计费";
    if (status === RUN.interrupted) return "生图中断，可能已计费";
    if (status === RUN.failed) return "生图失败，可能已计费";
  }
  switch (status) {
    case RUN.pending: return "排队中";
    case RUN.running: return "正在生成";
    case RUN.cancelled: return "已停止";
    case RUN.failed: return "生成失败";
    case RUN.interrupted:
      if (run?.errorCode === CHAT_ERROR.unsupportedFile) return "文档解析失败，请检查文件格式或加密状态";
      if (run?.errorCode === CHAT_ERROR.contextLimit) return "内容超出模型输入上限，请精简问题或附件";
      if (run?.errorCode === CHAT_ERROR.queueTimeout) return "排队超时";
      if (run?.errorCode === CHAT_ERROR.outputLimit) return "回复达到输出上限";
      return "生成中断";
    default: return null;
  }
}
