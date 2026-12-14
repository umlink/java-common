import { useCallback, useEffect, useRef, useState } from "react";
import { login, logout, restoreSession } from "../api/auth";
import type { AuthSession } from "../api/auth";
import { HttpError } from "../api/http";
import { AUTH_BASE } from "../constants/chat";

function message(error: unknown) {
  if (error instanceof HttpError) {
    if (error.status === 401) return "账号或密码错误";
    if (error.status === 429) return "登录尝试过多，请稍后再试";
  }
  return "登录服务暂时不可用";
}

export function useAuth() {
  const [session, setSession] = useState<AuthSession | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const current = useRef<AuthSession | null>(null);
  const generation = useRef(0);
  const loginBusy = useRef(false);
  const refreshing = useRef<Promise<string> | null>(null);
  const changes = useRef<BroadcastChannel | null>(null);
  const needsCheck = useRef(false);

  const update = useCallback((value: AuthSession | null) => {
    current.current = value;
    needsCheck.current = false;
    setSession(value);
  }, []);

  const invalidate = useCallback(() => {
    ++generation.current;
    refreshing.current = null;
    update(null);
  }, [update]);

  useEffect(() => {
    const abort = new AbortController();
    const epoch = generation.current;
    const channel = typeof BroadcastChannel === "undefined" ? null : new BroadcastChannel(AUTH_BASE);
    changes.current = channel;
    if (channel) channel.onmessage = invalidate;
    // A suspended tab can miss the notification. Verify the shared cookie before resuming reads.
    function checkOnResume() {
      if (document.visibilityState === "visible") needsCheck.current = true;
    }
    window.addEventListener("pageshow", checkOnResume, true);
    document.addEventListener("visibilitychange", checkOnResume, true);
    restoreSession(abort.signal)
      .then(value => { if (!abort.signal.aborted && epoch === generation.current) update(value); })
      .catch(e => {
        if (!abort.signal.aborted && (!(e instanceof HttpError) || e.status !== 401)) setError(message(e));
      })
      .finally(() => { if (!abort.signal.aborted) setLoading(false); });
    return () => {
      abort.abort();
      channel?.close();
      changes.current = null;
      window.removeEventListener("pageshow", checkOnResume, true);
      document.removeEventListener("visibilitychange", checkOnResume, true);
    };
  }, [invalidate, update]);

  const token = useCallback(async (reload: boolean) => {
    const previous = current.current;
    if (!previous) throw new HttpError(401, "SESSION_EXPIRED", null);
    if (!reload && !needsCheck.current) return previous.accessToken;
    if (!refreshing.current) {
      const epoch = generation.current;
      const request = restoreSession().then(value => {
        if (epoch !== generation.current || value.userId !== previous.userId) {
          if (epoch === generation.current) update(null);
          throw new HttpError(401, "SESSION_CHANGED", null);
        }
        update(value);
        return value.accessToken;
      }).catch(e => {
        if (epoch === generation.current && e instanceof HttpError && e.status === 401) {
          update(null);
          setError("登录已失效，请重新登录");
        }
        throw e;
      }).finally(() => { if (refreshing.current === request) refreshing.current = null; });
      refreshing.current = request;
    }
    return refreshing.current;
  }, [update]);

  async function signIn(username: string, password: string) {
    if (loginBusy.current) return;
    loginBusy.current = true;
    const epoch = ++generation.current;
    setBusy(true);
    setError(null);
    try {
      const value = await login(username, password);
      if (epoch === generation.current) {
        update(value);
        changes.current?.postMessage(null);
      }
    } catch (e) {
      if (epoch === generation.current) setError(message(e));
    } finally {
      loginBusy.current = false;
      setBusy(false);
    }
  }

  async function signOut() {
    invalidate();
    changes.current?.postMessage(null);
    setBusy(true);
    setError(null);
    try {
      await logout();
    } catch {
      setError("暂时无法确认退出，请勿在公共设备继续使用");
    } finally {
      setBusy(false);
    }
  }

  return { token, session, loading, busy, error, signIn, signOut };
}
