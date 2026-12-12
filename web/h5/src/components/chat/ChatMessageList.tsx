import { useLayoutEffect, useRef } from "react";
import Markdown, { defaultUrlTransform } from "react-markdown";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { Button } from "@/components/ui/button";
import { Message, MessageContent } from "@/components/ui/message";
import {
  MessageScroller, MessageScrollerButton, MessageScrollerContent, MessageScrollerItem,
  MessageScrollerProvider, MessageScrollerViewport,
} from "@/components/ui/message-scroller";
import { ROLE } from "@/constants/chat";
import type { Role } from "@/types/chat";

export interface DisplayMessage {
  id: string;
  role: Role;
  body: string;
}
interface Props {
  items: DisplayMessage[];
  earlier: boolean;
  loadingEarlier: boolean;
  loadEarlier: () => Promise<void>;
}

function safeUrl(url: string) {
  const safe = defaultUrlTransform(url);
  if (!safe || safe.startsWith("//")) return "";
  return /^[a-z][a-z\d+.-]*:/i.test(safe) && !/^https?:/i.test(safe) ? "" : safe;
}

function Body({ item }: { item: DisplayMessage }) {
  if (item.role === ROLE.user) {
    return <span className="whitespace-pre-wrap [overflow-wrap:anywhere]">{item.body}</span>;
  }
  return (
    <div className="min-w-0 space-y-3 [overflow-wrap:anywhere]
      [&_a]:underline [&_ol]:list-decimal [&_ol]:ps-5 [&_ul]:list-disc [&_ul]:ps-5
      [&_pre]:max-w-full [&_pre]:overflow-x-auto [&_pre]:overscroll-x-contain
      [&_pre]:rounded-md [&_pre]:bg-muted [&_pre]:p-3">
      <Markdown skipHtml disallowedElements={["img"]} urlTransform={safeUrl}>{item.body}</Markdown>
    </div>
  );
}

export function ChatMessageList({ items, earlier, loadingEarlier, loadEarlier }: Props) {
  const viewport = useRef<HTMLDivElement | null>(null);
  const anchor = useRef<number | null>(null);

  useLayoutEffect(() => {
    if (loadingEarlier || anchor.current === null || !viewport.current) return;
    viewport.current.scrollTop = viewport.current.scrollHeight - anchor.current;
    anchor.current = null;
  }, [items, loadingEarlier]);

  async function earlierMessages() {
    const node = viewport.current;
    if (node) anchor.current = node.scrollHeight - node.scrollTop;
    await loadEarlier();
  }

  return (
    <MessageScrollerProvider autoScroll>
      <MessageScroller>
        <MessageScrollerViewport ref={viewport} aria-label="消息记录">
          <MessageScrollerContent className="mx-auto max-w-3xl px-4 py-6 md:px-6">
            {earlier && <Button variant="ghost" className="mx-auto min-h-11" disabled={loadingEarlier}
              onClick={() => void earlierMessages()}>加载更早消息</Button>}
            {items.map(item => (
              <MessageScrollerItem key={item.id} messageId={item.id}>
                <Message align={item.role === ROLE.user ? "end" : "start"}>
                  <MessageContent>
                    <Bubble align={item.role === ROLE.user ? "end" : "start"}
                      variant={item.role === ROLE.user ? "muted" : "ghost"}>
                      <BubbleContent><Body item={item} /></BubbleContent>
                    </Bubble>
                  </MessageContent>
                </Message>
              </MessageScrollerItem>
            ))}
          </MessageScrollerContent>
        </MessageScrollerViewport>
        <MessageScrollerButton aria-label="回到最新" className="size-11" />
      </MessageScroller>
    </MessageScrollerProvider>
  );
}
