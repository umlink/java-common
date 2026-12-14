import { lazy, Suspense, useMemo } from "react";
import { createChatApi } from "@/api/chat";
import { useAuth } from "@/hooks/useAuth";
import { Button } from "@/components/ui/button";

import { LoginPage } from "@/pages/LoginPage";

function ChatLoadFailure() {
  return <main className="grid min-h-dvh place-content-center justify-items-center gap-4">
    <p role="alert">对话页面加载失败，请刷新页面</p>
    <Button onClick={() => window.location.reload()}>刷新页面</Button>
  </main>;
}

const ChatPage = lazy(() => import("@/pages/ChatPage").then(
  module => ({ default: module.ChatPage }),
  () => ({ default: ChatLoadFailure }),
));
const loading = <main className="grid min-h-dvh place-items-center" role="status">正在加载</main>;

export function App() {
  const auth = useAuth();
  const api = useMemo(() => createChatApi(auth.token), [auth.token]);
  if (auth.loading) return loading;
  if (!auth.session) return <LoginPage busy={auth.busy} error={auth.error}
    onLogin={(username, password) => { void auth.signIn(username, password); }} />;
  return <Suspense fallback={loading}>
    <ChatPage key={auth.session.userId} api={api} onLogout={() => { void auth.signOut(); }} />
  </Suspense>;
}
