import { memo, useLayoutEffect, useRef, useState } from "react";
import Markdown, { defaultUrlTransform } from "react-markdown";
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
import type { Role, ChatFile } from "@/types/chat";

export interface DisplayMessage {
  id: string;
  role: Role;
  body: string;
  attachments?: ChatFile[];
  modelLabel?: string;
}
interface Props extends AttachmentActions {
  replyActions?: React.ReactNode;
  canReferenceImage: boolean;
  items: DisplayMessage[];
  streamingId: string | null;
  earlier: boolean;
  loadingEarlier: boolean;
  loadEarlier: () => Promise<void>;
}

function safeUrl(url: string) {
  const safe = defaultUrlTransform(url);
  if (!safe || safe.startsWith("//")) return "";
  return /^[a-z][a-z\d+.-]*:/i.test(safe) && !/^https?:/i.test(safe) ? "" : safe;
}

const AssistantMarkdown = memo(function AssistantMarkdown({ text }: { text: string }) {
  return (
    <div className="min-w-0 space-y-3 [overflow-wrap:anywhere]
      [&_h1]:text-lg [&_h2]:text-base [&_:is(h1,h2,h3,h4,h5,h6)]:font-semibold
      [&_blockquote]:border-s-2 [&_blockquote]:ps-3 [&_blockquote]:text-muted-foreground
      [&_a]:underline [&_ol]:list-decimal [&_ol]:ps-5 [&_ul]:list-disc [&_ul]:ps-5
      [&_pre]:max-w-full [&_pre]:overflow-x-auto [&_pre]:overscroll-x-contain
      [&_pre]:rounded-md [&_pre]:bg-muted [&_pre]:p-3">
      <Markdown skipHtml disallowedElements={["img"]} urlTransform={safeUrl}>{text}</Markdown>
    </div>
  );
});

const graphemes = typeof Intl.Segmenter === "function" ? new Intl.Segmenter() : null;

function StreamingMarkdown({ text }: { text: string }) {
  const [visible, setVisible] = useState(text);
  const displayed = useRef(text);
  const previous = useRef(text);
  useLayoutEffect(() => {
    const prefix = displayed.current;
    const appended = text.startsWith(previous.current);
    previous.current = text;
    if (prefix === text) return;
    function show(value: string) {
      displayed.current = value;
      setVisible(value);
    }
    if (!appended || !graphemes || window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      show(text);
      return;
    }
    // Spread an incoming batch over three paints. Superseding updates start at the visible prefix.
    const suffix = Array.from(graphemes.segment(text.slice(prefix.length)), part => part.segment);
    const step = Math.ceil(suffix.length / 3);
    let length = step;
    show(prefix + suffix.slice(0, length).join(""));
    if (length >= suffix.length) return;
    const timer = window.setInterval(() => {
      length += step;
      if (length >= suffix.length) {
        window.clearInterval(timer);
        show(text);
      } else {
        show(prefix + suffix.slice(0, length).join(""));
      }
    }, 24);
    return () => window.clearInterval(timer);
  }, [text]);
  return <AssistantMarkdown text={visible} />;
}

function Body({ item, streaming }: { item: DisplayMessage; streaming: boolean }) {
  if (item.role === ROLE.user) return <span className="whitespace-pre-wrap [overflow-wrap:anywhere]">{item.body}</span>;
  return streaming ? <StreamingMarkdown text={item.body} /> : <AssistantMarkdown text={item.body} />;
}

const MessageRow = memo(function MessageRow({ id, role, body, streaming, windowed, attachments, modelLabel,
  api, onReference }: DisplayMessage & AttachmentActions & {
  streaming: boolean;
  windowed: boolean;
}) {
  const row = useRef<HTMLDivElement>(null);
  const [reservedHeight, setReservedHeight] = useState<number | null>(null);

  useLayoutEffect(() => {
    const element = row.current;
    if (!windowed || !element || typeof ContentVisibilityAutoStateChangeEvent === "undefined") return;
    const update = (event: Event) => {
      if (event instanceof ContentVisibilityAutoStateChangeEvent) {
        setReservedHeight(event.skipped ? element.offsetHeight : null);
      }
    };
    element.addEventListener("contentvisibilityautostatechange", update);
    setReservedHeight(element.checkVisibility({ contentVisibilityAuto: true }) ? null : element.offsetHeight);
    return () => element.removeEventListener("contentvisibilityautostatechange", update);
  }, [windowed]);

  const height = windowed ? reservedHeight : null;
  return (
    <MessageScrollerItem ref={row} messageId={id} style={height === null ? undefined : { minBlockSize: height }}>
      {height === null && (
        <Message align={role === ROLE.user ? "end" : "start"}>
          <MessageContent>
            <Bubble align={role === ROLE.user ? "end" : "start"} variant={role === ROLE.user ? "muted" : "ghost"}>
              <BubbleContent>
                {modelLabel && <div className="mb-1 text-xs text-muted-foreground">{modelLabel}</div>}
                {attachments?.map(file => <Attachment key={file.id} file={file} api={api} generated={role === ROLE.assistant} onReference={onReference} />)}
                {body && <Body item={{ id, role, body }} streaming={streaming} />}
              </BubbleContent>
            </Bubble>
          </MessageContent>
        </Message>
      )}
    </MessageScrollerItem>
  );
});

export function ChatMessageList({ replyActions, api, onReference, canReferenceImage, items, streamingId, earlier, loadingEarlier, loadEarlier }: Props) {
  const viewport = useRef<HTMLDivElement | null>(null);
  const content = useRef<HTMLDivElement | null>(null);
  const anchor = useRef<number | null>(null);

  useLayoutEffect(() => {
    const node = viewport.current;
    const messages = content.current;
    if (!node || !messages) return;
    let following = true;
    let previousTop = node.scrollTop;
    const updateFollowing = () => {
      const top = node.scrollTop;
      if (node.scrollHeight - node.clientHeight - top <= 1) following = true;
      else if (top < previousTop) following = false;
      previousTop = top;
    };
    const followBottom = () => {
      if (node.scrollTop < previousTop) updateFollowing();
      if (following) {
        node.scrollTop = node.scrollHeight;
        previousTop = node.scrollTop;
      }
    };
    node.addEventListener("scroll", updateFollowing);
    followBottom();
    const observer = new ResizeObserver(followBottom);
    observer.observe(messages);
    observer.observe(node);
    return () => {
      observer.disconnect();
      node.removeEventListener("scroll", updateFollowing);
    };
  }, []);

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
    <MessageScrollerProvider scrollEdgeThreshold={1}>
      <MessageScroller>
        <MessageScrollerViewport ref={viewport} aria-label="消息记录">
          <MessageScrollerContent ref={content} className="mx-auto max-w-3xl px-4
            pt-[calc(1.5rem+var(--chat-header-height,0px))]
            pb-[calc(1.5rem+var(--chat-footer-height,0px))] md:px-6">
            {earlier && <Button variant="ghost" className="mx-auto min-h-11" disabled={loadingEarlier}
              onClick={() => void earlierMessages()}>加载更早消息</Button>}
            {items.map((item, index) => (
              <MessageRow api={api} onReference={item.attachments?.length && (item.role === ROLE.user || canReferenceImage) ? onReference : undefined} key={item.id} {...item} streaming={item.id === streamingId}
                windowed={items.length > 40 && index < items.length - 1 && item.id !== streamingId} />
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
