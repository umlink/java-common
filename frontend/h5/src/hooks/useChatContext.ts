import { useEffect, useRef, useState } from "react";
import type { ChatApi } from "../api/chat";
import { newRequestId, HttpError } from "../api/http";
import { CHAT_ERROR } from "../constants/chat";
import { confirmCompaction, confirmTransfer } from "./chatConfirm";
import type { ModelChoice } from "../types/chat";

type Report = Awaited<ReturnType<ChatApi["context"]>>;
type Pending = { key: string; confirmed: boolean };

// Keep only the opaque key for a lost response in this tab. No text, credentials or attachments.
function readPending(scope: string): Pending | null {
  try {
    const value = sessionStorage.getItem(scope);
    if (value) return { key: value.slice(1), confirmed: value.startsWith("1") };
  } catch { /* Storage may be disabled. In-memory replay still works. */ }
  return null;
}

export function useChatContext(api: ChatApi, session: string, model: ModelChoice, active: boolean) {
  const scope = "compact:" + session + ":" + model.modelVersion;
  const [open, setOpen] = useState(false);
  const [report, setReport] = useState<Report | null>();
  const [pending, setPending] = useState(() => readPending(scope));
  const [job, setJob] = useState<string | null>(null);
  const [notice, setNotice] = useState("");
  const [posting, setPosting] = useState(false);
  const submission = useRef<AbortController | null>(null);
  const [revision, refresh] = useState(0);

  function remember(value: Pending | null) {
    setPending(value);
    try {
      if (value) sessionStorage.setItem(scope, (value.confirmed ? "1" : "0") + value.key);
      else sessionStorage.removeItem(scope);
    } catch { /* In-memory fallback. */ }
  }

  useEffect(() => () => submission.current?.abort(), []);

  useEffect(() => {
    if (!open) return;
    const ctl = new AbortController();
    const { signal } = ctl;
    let timer: number;
    let delay = 500;
    function restore() { refresh(version => version + 1); }
    async function read() {
      try {
        if (!job) {
          const data = await api.context(session, model.modelId, signal);
          if (signal.aborted) return;
          setReport(data);
          if (data.compaction?.active) setJob(data.compaction.active.jobId);
          return;
        }
        const result = await api.compactionStatus(session, job, signal);
        if (signal.aborted) return;
        if (result.jobId !== job) throw new Error("Unexpected compaction ID");
        if (result.status === "PENDING" || result.status === "RUNNING") {
          timer = window.setTimeout(read, delay);
          delay = Math.min(4000, delay * 2);
          return;
        }
        if (result.status === "COMPLETED") {
          setNotice("已压缩，所选历史节省约 " + result.savedUnits + " 个估算单位");
        } else {
          setNotice(result.status === "SKIPPED" ? "没有可节省的历史" : "压缩失败，原有上下文已保留");
        }
        setJob(null);
      } catch {
        if (signal.aborted) return;
        if (job) setNotice("暂无法核对压缩结果，请重新打开查看");
        else setReport(null);
      }
    }
    void read();
    window.addEventListener("pageshow", restore);
    window.addEventListener("online", restore);
    return () => {
      ctl.abort();
      window.clearTimeout(timer);
      window.removeEventListener("pageshow", restore);
      window.removeEventListener("online", restore);
    };
  }, [api, session, model.modelId, active, job, open, revision]);

  async function compact() {
    if (submission.current || job) return;
    if (!confirmCompaction(model.provider, pending)) return;
    const ctl = new AbortController();
    submission.current = ctl;
    setPosting(true);
    setNotice("");
    let intent = pending ?? { key: newRequestId(), confirmed: false };
    try {
      while (!ctl.signal.aborted) {
        remember(intent);
        try {
          const id = await api.compact(session, model, intent.key, intent.confirmed, ctl.signal);
          if (ctl.signal.aborted) return;
          remember(null);
          setJob(id);
          return;
        } catch (error) {
          if (ctl.signal.aborted) return;
          if (!(error instanceof HttpError) || error.status >= 500 || error.status === 408) {
            setNotice("压缩请求未确认");
            return;
          }
          if (error.status === 429) {
            if (intent !== pending) remember(null);
            setNotice(error.code === CHAT_ERROR.systemBusy ? "系统繁忙，请稍后重试" : "操作太频繁，请稍后再试");
            return;
          }
          remember(null);
          if (error.status === 400 && error.code === CHAT_ERROR.confirmProvider && !intent.confirmed) {
            if (!confirmTransfer(model.provider, "summary")) return;
            intent = { key: newRequestId(), confirmed: true };
            continue;
          }
          setNotice(error.code === CHAT_ERROR.providerBlocked ? "当前禁止跨服务商压缩" : "暂时无法压缩上下文");
          refresh(version => version + 1);
          return;
        }
      }
    } finally {
      submission.current = null;
      if (!ctl.signal.aborted) setPosting(false);
    }
  }

  function toggle(value: boolean) {
    setOpen(value);
    setNotice("");
    if (!value && !job) setReport(undefined);
  }
  return { open, toggle, report, notice, pending, busy: posting || !!job, compact };
}
