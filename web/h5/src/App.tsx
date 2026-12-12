import { lazy, Suspense, useMemo } from "react";
import { createChatApi } from "@/api/chat";
import { useAuth } from "@/hooks/useAuth";

import { LoginPage } from "@/pages/LoginPage";

const ChatPage = lazy(() => import("@/pages/ChatPage").then(m => ({ default: m.ChatPage })));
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
