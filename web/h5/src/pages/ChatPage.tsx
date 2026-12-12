import { useEffect, useState } from "react";
import { LogOut, Menu, SquarePen } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Sheet, SheetContent, SheetFooter, SheetHeader, SheetTitle, SheetTrigger } from "@/components/ui/sheet";
import { ChatConversation } from "@/components/chat/ChatConversation";
import { SessionList } from "@/components/chat/SessionList";
import { useSessionList } from "@/hooks/useChatSessions";
import { useComposerViewport } from "@/hooks/useComposerViewport";
import type { ChatApi } from "@/api/chat";
import type { Session } from "@/types/chat";

const wideH5Query = "(min-width: 48rem)";
const headerButton = "pointer-events-auto size-11";

export function ChatPage({ api, onLogout }: { api: ChatApi; onLogout: () => void }) {
  const [selected, setSelected] = useState<string | null>();
  const [draftVersion, setDraftVersion] = useState(0);
  const [sheet, setSheet] = useState(false);
  const [sidebarOpen, setSidebarOpen] = useState(true);
  const root = useComposerViewport();
  const list = useSessionList(api);
  const id = selected === undefined ? list.sessions[0]?.id ?? null : selected;
  const title = list.sessions.find(item => item.id === id)?.title;

  useEffect(() => {
    if (!list.loading) setSelected(current => current === undefined ? id : current);
  }, [id, list.loading]);

  useEffect(() => {
    const desktop = window.matchMedia(wideH5Query);
    const closeWhenWide = () => { if (desktop.matches) setSheet(false); };
    closeWhenWide();
    desktop.addEventListener("change", closeWhenWide);
    return () => desktop.removeEventListener("change", closeWhenWide);
  }, []);

  function newChat() {
    setDraftVersion(version => version + 1);
    setSelected(null);
    setSheet(false);
  }

  function openStarted(session: Session) {
    list.addSession(session);
    setSelected(session.id);
  }

  const sessionList = () => (
    <SessionList items={list.sessions} selected={id} loading={list.loading} hasMore={list.cursor !== null}
      create={newChat} more={() => { void list.more(); }}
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
      <aside id="chat-sidebar" aria-label="会话历史"
        className={sidebarOpen ? "hidden w-64 shrink-0 flex-col border-r bg-sidebar p-4 text-sidebar-foreground md:flex" : "hidden"}>
        {sessionList()}
        <div className="mt-3 shrink-0 border-t pt-2">{accountAction()}</div>
      </aside>
      <main className="relative flex min-w-0 flex-1 flex-col overflow-hidden [--chat-header-height:3.5rem]"
        aria-labelledby="chat-title">
        <header className="pointer-events-none absolute inset-x-0 top-0 z-10 flex h-[var(--chat-header-height)]
          items-center justify-between bg-transparent px-3 md:px-5">
          <Sheet open={sheet} onOpenChange={setSheet}>
            <SheetTrigger render={<Button variant="outline" size="icon" className={headerButton + " md:hidden"} />}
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
          <Button variant="outline" size="icon" aria-label="会话"
            aria-controls="chat-sidebar" aria-expanded={sidebarOpen}
            className={headerButton + " hidden md:inline-flex"} onClick={() => setSidebarOpen(open => !open)}>
            <Menu aria-hidden="true" />
          </Button>
          <h1 id="chat-title" className="sr-only">{title || "对话"}</h1>
          <Button variant="outline" size="icon" aria-label="新建会话"
            className={headerButton} onClick={newChat}>
            <SquarePen aria-hidden="true" />
          </Button>
        </header>
        {list.error && (
          <div role="alert" className="mt-[var(--chat-header-height)] shrink-0 px-4 py-2 text-destructive">
            {list.error}
          </div>
        )}
        {(selected !== undefined || !list.loading) && (
          <ChatConversation key={id ?? draftVersion} api={api} sessionId={id}
            refreshSessions={list.refresh} onStarted={openStarted} />
        )}
      </main>
    </div>
  );
}
