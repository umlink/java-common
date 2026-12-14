import { useLayoutEffect, useRef, useState } from "react";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { MessageFooter } from "@/components/ui/message";
import { Skeleton } from "@/components/ui/skeleton";
import { RUN } from "@/constants/chat";
import { isFinal, missingImage, type DisplayMessage } from "@/state/chatDisplay";
import { Attachment, type AttachmentActions } from "./Attachment";
import { AssistantMarkdown } from "./AssistantMarkdown";
import { CopyButton } from "./CopyButton";
import { replyTime } from "./sessionGroups";

function resultLabel(status: DisplayMessage["status"]) {
  switch (status) {
    case RUN.cancelled: return "已停止";
    case RUN.interrupted: return "已中断";
    case RUN.failed: return "生成失败";
    default: return null;
  }
}

function Metadata({ item, covered }: { item: DisplayMessage; covered: boolean }) {
  const time = replyTime(item.finishedAt);
  const result = resultLabel(item.status);
  return (
    <>
      {time && <time dateTime={time.iso} title={time.full} aria-label={time.full}
        className="whitespace-nowrap text-xs tabular-nums">{time.label}</time>}
      {!covered && result && <span>{result}</span>}
    </>
  );
}

function Waiting({ label }: { label?: string }) {
  return label && (
    <span role="status" className="relative text-sm text-muted-foreground">
      {label}
      <span aria-hidden="true" className="ml-1 inline-flex">
        {[0, 1, 2].map(i => <span key={i} className="motion-safe:animate-pulse"
          style={{ animationDelay: i * 150 + "ms" }}>·</span>)}
      </span>
    </span>
  );
}

export function AssistantReply({ item, streaming, covered, api, onReference }: AttachmentActions & {
  item: DisplayMessage; streaming: boolean; covered: boolean;
}) {
  const final = isFinal(item.status);
  const body = useRef<HTMLDivElement>(null);
  const [readable, setReadable] = useState(false);
  useLayoutEffect(() => {
    if (!final || !body.current) return;
    // Only check visibility here. The clipboard always receives the original source.
    const walker = document.createTreeWalker(body.current, NodeFilter.SHOW_TEXT);
    let node;
    while ((node = walker.nextNode())) {
      if (/\S/.test(node.textContent ?? "") && !node.parentElement?.closest("[data-code-toolbar]")) {
        setReadable(true);
        return;
      }
    }
    setReadable(false);
  }, [final, item.body]);

  const metadata = final && <Metadata item={item} covered={covered} />;
  const copy = final && item.body && readable;
  return (
    <>
      <Bubble align="start" variant="ghost" className="w-full">
        <BubbleContent className="has-[table]:w-full">
          {item.modelLabel && <div className="mb-1 text-xs text-muted-foreground">{item.modelLabel}</div>}
          {item.imageFrame || missingImage(item) ? (
            <div className="relative flex aspect-square w-80 max-w-full items-center justify-center rounded-xl bg-muted text-muted-foreground">
              {item.waiting && <Skeleton className="absolute inset-0 rounded-xl bg-foreground/10 motion-reduce:animate-none" />}
              {missingImage(item) ? "图片暂不可用" : <Waiting label={item.waiting} />}
            </div>
          ) : <Waiting label={item.waiting} />}
          {item.attachments?.map((file, i) => <Attachment key={file.id} file={file} api={api} generated
            onReference={onReference} metadata={i === 0 && !copy ? metadata : null} />)}
          {item.body && <div ref={body}>
            <AssistantMarkdown text={item.body} streaming={streaming} final={final} />
          </div>}
        </BubbleContent>
      </Bubble>
      {copy && <MessageFooter className="flex-wrap gap-x-2">
        <CopyButton text={item.body} />
        {metadata}
      </MessageFooter>}
    </>
  );
}
