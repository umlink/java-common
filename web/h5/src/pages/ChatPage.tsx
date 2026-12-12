import { useEffect, useRef, useState } from "react";
import { LogOut, Menu, SquarePen } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Empty, EmptyHeader } from "@/components/ui/empty";
import { Sheet, SheetContent, SheetFooter, SheetHeader, SheetTitle, SheetTrigger } from "@/components/ui/sheet";
import { ChatConversation } from "@/components/chat/ChatConversation";
import { SessionList } from "@/components/chat/SessionList";
import { useSessionList } from "@/hooks/useChatSessions";
import { useComposerViewport } from "@/hooks/useComposerViewport";
import type { ChatApi } from "@/api/chat";

const wideH5Query = "(min-width: 48rem)";
const headerIcon = "size-11";

export function ChatPage({ api, onLogout }: { api: ChatApi; onLogout: () => void }) {
  const [selected, setSelected] = useState<string | null>(null);
  const [sheet, setSheet] = useState(false);
  const [creating, setCreating] = useState(false);
  const flight = useRef(false);
  const root = useComposerViewport();
  const list = useSessionList(api);
  const id = selected ?? list.sessions[0]?.id ?? null;
  const title = list.sessions.find(item => item.id === id)?.title;

  useEffect(() => {
    const desktop = window.matchMedia(wideH5Query);
    const closeWhenWide = () => { if (desktop.matches) setSheet(false); };
    closeWhenWide();
    desktop.addEventListener("change", closeWhenWide);
    return () => desktop.removeEventListener("change", closeWhenWide);
  }, []);

  async function create() {
    if (flight.current) return;
    flight.current = true;
    setCreating(true);
    try {
      const value = await list.create();
      if (value) { setSelected(value.id); setSheet(false); }
    } finally { flight.current = false; setCreating(false); }
  }

  const createSession = () => { void create(); };
  const sessionList = () => (
    <SessionList items={list.sessions} selected={id} loading={list.loading} hasMore={list.cursor !== null}
      creating={creating} create={createSession} more={() => { void list.more(); }}
      select={value => { setSelected(value); setSheet(false); }} />
  );
  const accountAction = () => (
    <Button variant="ghost" className="min-h-11 w-full justify-start"
      onClick={onLogout}>
      <LogOut data-icon="inline-start" aria-hidden="true" /> 退出登录
    </Button>
  );

  return (
    <div ref={root}
      className="flex h-[var(--chat-viewport,100dvh)] w-full min-w-0 overflow-hidden
        pt-[env(safe-area-inset-top)] pl-[env(safe-area-inset-left)] pr-[env(safe-area-inset-right)]">
      <aside className="hidden w-64 shrink-0 flex-col border-r bg-sidebar p-4 text-sidebar-foreground md:flex">
        {sessionList()}
        <div className="mt-3 shrink-0 border-t pt-2">{accountAction()}</div>
      </aside>
      <main className="flex min-w-0 flex-1 flex-col overflow-hidden"
        aria-labelledby="chat-title">
        <header className="z-10 grid min-h-14 shrink-0 grid-cols-[2.75rem_minmax(0,1fr)_2.75rem] items-center gap-3
          border-b px-4 md:grid-cols-[minmax(0,1fr)_2.75rem] md:px-6">
          <Sheet open={sheet} onOpenChange={setSheet}>
            <SheetTrigger render={<Button variant="outline" size="icon" className={headerIcon + " md:hidden"} />}
              aria-label="会话">
              <Menu aria-hidden="true" />
            </SheetTrigger>
            <SheetContent side="left" className="
              pt-[env(safe-area-inset-top)] pl-[env(safe-area-inset-left)] pb-[env(safe-area-inset-bottom)]
              [&_[data-slot=sheet-close]]:top-[calc(1rem_+_env(safe-area-inset-top))]
              [&_[data-slot=sheet-close]]:size-11 motion-reduce:transition-none">
              <SheetHeader>
                <SheetTitle>会话</SheetTitle>
              </SheetHeader>
              <div className="flex min-w-0 min-h-0 flex-1 px-4">{sessionList()}</div>
              <SheetFooter className="shrink-0 border-t">{accountAction()}</SheetFooter>
            </SheetContent>
          </Sheet>
          <h1 id="chat-title" className="truncate text-left text-base font-semibold leading-5 tracking-tight">
            {title || "对话"}
          </h1>
          {id && (
            <Button variant="outline" size="icon" aria-label="新建会话"
              className={headerIcon} disabled={creating} onClick={createSession}>
              <SquarePen aria-hidden="true" />
            </Button>
          )}
        </header>
        {list.error && <div role="alert" className="shrink-0 px-4 py-2 text-destructive">{list.error}</div>}
        {id
          ? <ChatConversation key={id} api={api} sessionId={id} />
          : <Empty><EmptyHeader>
              {!list.loading && <Button className="min-h-11"
                disabled={creating} onClick={createSession}>新建会话</Button>}
            </EmptyHeader></Empty>}
      </main>
    </div>
  );
}
