import { useChatInputs } from "@/hooks/useChatInputs";
import { hasPagedDocument } from "@/state/chatInputs";
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { MessageCircle } from "lucide-react";
import type { ChatApi } from "@/api/chat";
import { CHAT_ERROR, OUTPUT, ROLE, RUN, isActive, isRetryable } from "@/constants/chat";
import { useChatHistory } from "@/hooks/useChatSessions";
import { useChatRun } from "@/hooks/useChatRun";
import { Button } from "@/components/ui/button";
import { Empty, EmptyDescription, EmptyHeader, EmptyMedia, EmptyTitle } from "@/components/ui/empty";
import type { Session } from "@/types/chat";
import { ChatComposer } from "./ChatComposer";
import { ChatMessageList } from "./ChatMessageList";
import { displayMessages, runStatus, savedMessages } from "@/state/chatDisplay";

export function ChatConversation({ api, sessionId, refreshSessions, onStarted, onUnconfirmed, onTokens }: {
  api: ChatApi;
  sessionId: string | null;
  refreshSessions: () => Promise<void>;
  onStarted: (session: Session) => void;
  onUnconfirmed: (value: boolean) => void;
  onTokens: (value: number | null) => void;
}) {
  const [draft, setDraft] = useState("");
  const layoutRef = useRef<HTMLDivElement>(null);
  const footerRef = useRef<HTMLDivElement>(null);
  const { history, removed, error: historyError, paging, more, refresh } = useChatHistory(api, sessionId);
  const latestAssistant = history?.messages.findLast(message => message.role === ROLE.assistant);
  const latestText = history?.messages.findLast(m => m.role === ROLE.assistant && m.outputType !== OUTPUT.image);
  const inputs = useChatInputs(api, latestText);
  const { run, terminal, readBlocked, stopping, error, pending, busy, inserts, resume, send, stop, regenerate } =
    useChatRun(api, sessionId, refresh, refreshSessions, onStarted, inputs.catalog, history);

  const unconfirmed = busy || !!pending;
  useLayoutEffect(() => {
    onUnconfirmed(unconfirmed);
    return () => onUnconfirmed(false);
  }, [unconfirmed, onUnconfirmed]);

  useEffect(() => { if (history?.activeRun) resume(history.activeRun); }, [history?.activeRun, resume]);

  // History omits usage. Reuse a local terminal snapshot, including a missing total.
  const lastTextId = latestText?.status && !isActive(latestText.status) ? latestText.runId : null;
  const localText = run && run.outputType !== OUTPUT.image
    && (run.runId === latestText?.runId || inserts.some(item => item.value.runId === run.runId));
  const localTotal = localText ? run.totalTokens ?? null : undefined;
  useLayoutEffect(() => {
    onTokens(localTotal ?? null);
    if (!lastTextId || localTotal !== undefined) return;
    const ctl = new AbortController();
    void api.state(lastTextId, ctl.signal).then(snapshot => {
      if (!ctl.signal.aborted && snapshot.runId === lastTextId) onTokens(snapshot.totalTokens ?? null);
    }).catch(() => {
      if (!ctl.signal.aborted) onTokens(null);
    });
    return () => ctl.abort();
  }, [api, lastTextId, localTotal, onTokens]);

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

  const savedItems = useMemo(() => savedMessages(history?.messages ?? [], inserts, terminal),
    [history?.messages, inserts, terminal]);
  const display = useMemo(() => displayMessages(savedItems, run, readBlocked, stopping),
    [savedItems, run, readBlocked, stopping]);
  const { items, activeId, streamingId } = display;

  const active = Boolean(run && isActive(run.status))
    || Boolean(history?.activeRun && history.activeRun.runId !== run?.runId);
  const latestRun = run && (inserts.some(item => item.value.runId === run.runId)
    || (run.runId === latestAssistant?.runId && run.assistantMessageId === latestAssistant.id)) ? run : null;
  const retryRun = pending?.kind === "regenerate" ? pending.runId : latestRun?.runId ?? latestAssistant?.runId;
  const imageRetry = (latestRun?.outputType ?? latestAssistant?.outputType) === OUTPUT.image;
  const canRegenerate = !active && retryRun && (pending?.kind === "regenerate"
    || (!pending && isRetryable(latestRun?.status ?? latestAssistant?.status ?? null)
      && (imageRetry ? inputs.imageModels.length > 0 : !inputs.imageMode)));
  const retryBlocked = inputs.uploading || !!inputs.failed || inputs.files.length > 0 || (!imageRetry && !inputs.ready);
  const truncated = !active && !imageRetry && (latestRun?.status ?? latestAssistant?.status) === RUN.interrupted
    && (latestRun?.errorCode ?? latestAssistant?.errorCode) === CHAT_ERROR.outputLimit;
  const resultId = latestRun?.assistantMessageId ?? latestAssistant?.id;
  const resultStatus = activeId ? display.status : runStatus(latestRun, latestAssistant);
  const status = error ?? historyError ?? (truncated ? null : resultStatus)
    ?? (sessionId && !history ? "正在加载对话" : null);
  const showWelcome = !active && !status && !latestAssistant && items.length === 0 && (!sessionId || history !== null);

  if (removed) return (
    <div className="m-auto max-w-full overflow-auto p-6">
      <p role="alert">会话已删除或不可用</p>
      {draft && <p className="mt-3 whitespace-pre-wrap break-words">{draft}</p>}
    </div>
  );

  function retry(continuation = false) {
    if (!retryRun) return;
    if (pending || !imageRetry) {
      // The receipt may already be terminal while history still ends at the previous question.
      const originalId = inserts.find(item => item.value.runId === retryRun)?.value.userMessageId;
      const original = originalId ? savedItems.find(item => item.id === originalId)
        : history?.messages.findLast(message => message.role === ROLE.user);
      if (!pending && original?.attachments && hasPagedDocument(original.attachments)
          && !window.confirm("将重新上传并解析原文档。确认继续？")) return;
      if (!pending && !original?.attachments
          && !window.confirm("原问题尚未加载。如有文档，将重新上传并解析。确认继续？")) return;
      void regenerate(retryRun, continuation ? undefined : inputs.retryOptions, continuation);
      return;
    }
    if (!window.confirm("确认使用原描述生成一张图片？")) return;
    const options = inputs.imageMode ? inputs.sendOptions : { outputType: OUTPUT.image };
    void regenerate(retryRun, options).then(ok => { if (ok && inputs.imageMode) inputs.toggleImage(); });
  }

  const retryButton = canRegenerate && <Button variant="outline" size="sm" className="pointer-events-auto"
    disabled={busy || (!pending && retryBlocked)} onClick={() => retry()}>
    {pending?.kind === "regenerate" ? "重试发送" : "重新生成"}
  </Button>;
  const replyActions = truncated && (
    <div className="flex flex-wrap items-center gap-2">
      <span role="status" className="text-sm text-muted-foreground">回复达到输出上限</span>
      {canRegenerate && !pending && retryRun && (latestRun?.text ?? latestAssistant?.body)?.trim() &&
        <Button size="sm" disabled={busy || retryBlocked}
          onClick={() => retry(true)}>继续生成</Button>}
      {retryButton}
    </div>
  );

  return (
    <div ref={layoutRef} className="grid min-h-0 flex-1 grid-rows-[minmax(0,1fr)_auto]">
      <div className="col-start-1 row-span-2 row-start-1 min-h-0 min-w-0">
        <ChatMessageList api={api} replyActions={replyActions} canReferenceImage={!!inputs.model?.supportsMultimodal}
          onReference={busy || active || pending || inputs.uploading || inputs.imageMode ? undefined : inputs.reference}
          items={items} streamingId={streamingId} activeId={activeId}
          coveredId={truncated || (!active && resultStatus && status === resultStatus) ? resultId : undefined}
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
        {(status || (!truncated && canRegenerate)) && (
          <div className="mx-auto flex max-w-3xl items-center justify-between gap-3 px-2 pb-2">
            <div role={error || historyError ? "alert" : "status"}
              className={error || historyError ? "text-sm text-destructive" : "text-sm text-muted-foreground"}>{status}</div>
            {!truncated && retryButton}
          </div>
        )}
        <ChatComposer api={api} sessionId={sessionId} inputs={inputs} draft={draft} onDraft={setDraft} active={active} stopping={stopping} sending={busy}
          disabled={(sessionId !== null && !history) || pending?.kind === "regenerate"}
          retrySend={pending?.kind === "send"}
          onSend={() => { void send(draft, inputs.files, inputs.sendOptions).then(ok => { if (ok) { setDraft(""); inputs.clear(); } }); }}
          onStop={() => { void stop(); }} />
      </div>
    </div>
  );
}
