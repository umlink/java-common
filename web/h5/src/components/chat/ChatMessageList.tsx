import { memo, useEffectEvent, useLayoutEffect, useRef, useState } from "react";
import { AssistantReply } from "./AssistantReply";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { Button } from "@/components/ui/button";
import { Message, MessageContent } from "@/components/ui/message";
import {
  MessageScroller, MessageScrollerButton, MessageScrollerContent, MessageScrollerItem,
  MessageScrollerProvider, MessageScrollerViewport,
} from "@/components/ui/message-scroller";
import { ROLE } from "@/constants/chat";
import { Attachment } from "./Attachment";
import type { AttachmentActions } from "./Attachment";
import type { DisplayMessage } from "@/state/chatDisplay";

interface Props extends AttachmentActions {
  replyActions?: React.ReactNode;
  canReferenceImage: boolean;
  items: DisplayMessage[];
  streamingId: string | null;
  activeId: string | null;
  coveredId?: string;
  earlier: boolean;
  loadingEarlier: boolean;
  loadEarlier: () => Promise<void>;
}

function selected(element: Element) {
  const selection = document.getSelection();
  return selection && !selection.isCollapsed && selection.containsNode(element, true);
}

const MessageRow = memo(function MessageRow({ item, streaming, covered, windowed, api, onReference }: AttachmentActions & {
  item: DisplayMessage; streaming: boolean; covered: boolean; windowed: boolean;
}) {
  const { id, role, body, attachments } = item;
  const row = useRef<HTMLDivElement>(null);
  const [reservedHeight, setReservedHeight] = useState<number | null>(null);

  useLayoutEffect(() => {
    const element = row.current;
    if (!windowed || !element || typeof ContentVisibilityAutoStateChangeEvent === "undefined") return;
    // checkVisibility on the row itself stays true when only its descendants are skipped.
    let skipped = !element.firstElementChild?.checkVisibility({ contentVisibilityAuto: true });
    function update(event: Event) {
      if (event instanceof ContentVisibilityAutoStateChangeEvent) {
        skipped = event.skipped;
        check();
      }
    }
    function release() {
      document.removeEventListener("selectionchange", check);
      element?.removeEventListener("focusout", check);
    }
    function check() {
      if (!element) return;
      release();
      if (!skipped) {
        setReservedHeight(null);
      } else if (element.contains(document.activeElement) || selected(element)) {
        document.addEventListener("selectionchange", check);
        element.addEventListener("focusout", check);
      } else setReservedHeight(element.offsetHeight);
    }
    element.addEventListener("contentvisibilityautostatechange", update);
    check();
    return () => {
      release();
      element.removeEventListener("contentvisibilityautostatechange", update);
    };
  }, [windowed]);

  const height = windowed ? reservedHeight : null;
  return (
    <MessageScrollerItem ref={row} messageId={id}
      style={windowed ? { minBlockSize: height ?? undefined } : { contentVisibility: "visible" }}>
      {height === null && (
        <Message align={role === ROLE.user ? "end" : "start"}>
          <MessageContent>
            {role === ROLE.user ? (
              <Bubble align="end" variant="muted">
                <BubbleContent>
                  {attachments?.map(file => <Attachment key={file.id} file={file} api={api} onReference={onReference} />)}
                  {body && <span className="whitespace-pre-wrap [overflow-wrap:anywhere]">{body}</span>}
                </BubbleContent>
              </Bubble>
            ) : <AssistantReply item={item} streaming={streaming} covered={covered} api={api} onReference={onReference} />}
          </MessageContent>
        </Message>
      )}
    </MessageScrollerItem>
  );
});

interface ReadingAnchor {
  first: Element | undefined;
  row: HTMLElement;
  y: number;
  correctedTop?: number;
}

function readingAnchor(viewport: HTMLElement): ReadingAnchor | null {
  const header = viewport.closest("main")?.querySelector("header");
  const top = header?.getBoundingClientRect().bottom ?? viewport.getBoundingClientRect().top;
  const rows = viewport.querySelectorAll<HTMLElement>("[data-message-id]");
  for (const row of rows) {
    const rect = row.getBoundingClientRect();
    if (rect.bottom > top) return { row, y: rect.top, first: rows[0] };
  }
  return null;
}

function restoreAnchor(node: HTMLElement, anchor: ReadingAnchor) {
  node.scrollTop += anchor.row.getBoundingClientRect().top - anchor.y;
  anchor.correctedTop = node.scrollTop;
}

export function ChatMessageList({ replyActions, api, onReference, canReferenceImage, items, activeId,
  streamingId, coveredId, earlier, loadingEarlier, loadEarlier }: Props) {
  const viewport = useRef<HTMLDivElement | null>(null);
  const content = useRef<HTMLDivElement | null>(null);
  const anchor = useRef<ReadingAnchor | null>(null);

  // A new frame may increase the height before the preceding auto-scroll event arrives.
  const trackAnchor = useEffectEvent((node: HTMLElement, following: boolean) => {
    if (following) anchor.current = null;
    else if (loadingEarlier) anchor.current = readingAnchor(node);
    else if (anchor.current && anchor.current.correctedTop !== node.scrollTop) anchor.current = null;
  });

  useLayoutEffect(() => {
    const node = viewport.current;
    const messages = content.current;
    if (!node || !messages) return;
    let following = false;
    const setFollowing = (next: boolean) => {
      if (following === next) return;
      following = next;
      // Native anchoring can move scrollTop up as history placeholders shrink,
      // which looks like a reader scrolling away from the latest reply.
      node.style.overflowAnchor = following ? "none" : "";
    };
    setFollowing(true);
    let previousTop = node.scrollTop;
    const updateFollowing = () => {
      const top = node.scrollTop;
      if (node.scrollHeight - node.clientHeight - top <= 1) setFollowing(true);
      else if (top < previousTop) setFollowing(false);
      trackAnchor(node, following);
      previousTop = top;
    };
    const followBottom = () => {
      // The first layout can use an intrinsic placeholder. Keep the same row in
      // place when its new neighbors mount, until the reader moves again.
      const current = anchor.current;
      if (current?.correctedTop !== undefined) {
        if (current.row.isConnected && current.correctedTop === node.scrollTop) restoreAnchor(node, current);
        else anchor.current = null;
      }
      if (node.scrollTop < previousTop) updateFollowing();
      if (following && !selected(node) && !anchor.current) {
        node.scrollTop = node.scrollHeight;
        previousTop = node.scrollTop;
      }
    };
    const pauseSelection = () => {
      if (selected(node)) setFollowing(false);
    };
    document.addEventListener("selectionchange", pauseSelection);
    node.addEventListener("scroll", updateFollowing);
    followBottom();
    const observer = new ResizeObserver(followBottom);
    observer.observe(messages);
    observer.observe(node);
    return () => {
      observer.disconnect();
      node.style.overflowAnchor = "";
      document.removeEventListener("selectionchange", pauseSelection);
      node.removeEventListener("scroll", updateFollowing);
    };
  }, []);

  useLayoutEffect(() => {
    const node = viewport.current;
    const current = anchor.current;
    if (loadingEarlier || !current || !node) return;
    if (!current.row.isConnected || current.first === node.querySelector("[data-message-id]")) anchor.current = null;
    else restoreAnchor(node, current);
  }, [loadingEarlier]);

  async function earlierMessages() {
    const node = viewport.current;
    if (node) anchor.current = readingAnchor(node);
    await loadEarlier();
  }

  return (
    <MessageScrollerProvider scrollEdgeThreshold={1}>
      <MessageScroller>
        <MessageScrollerViewport ref={viewport} aria-label="消息记录">
          <MessageScrollerContent ref={content} className="mx-auto max-w-3xl px-4
            pt-[calc(1.5rem+var(--chat-header-height,0px))]
            pb-[calc(1.5rem+var(--chat-footer-height,0px))] md:px-6">
            {earlier && <Button variant="ghost" className="mx-auto min-h-11" disabled={loadingEarlier}
              onClick={() => void earlierMessages()}>加载更早消息</Button>}
            {items.map((item, index) => (
              <MessageRow api={api} key={item.id}
                onReference={item.attachments?.length && (item.role === ROLE.user || canReferenceImage) ? onReference : undefined}
                item={item} covered={item.id === coveredId} streaming={item.id === streamingId}
                windowed={items.length > 40 && index < items.length - 1 && item.id !== activeId} />
            ))}
            {replyActions}
          </MessageScrollerContent>
        </MessageScrollerViewport>
        <MessageScrollerButton aria-label="回到最新" behavior="auto"
          className="size-11 data-[direction=end]:bottom-[calc(1rem+var(--chat-footer-height,0px))]" />
      </MessageScroller>
    </MessageScrollerProvider>
  );
}
