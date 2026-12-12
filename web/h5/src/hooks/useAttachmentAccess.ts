import { useCallback, useEffect, useRef, useState } from "react";
import type { ChatApi } from "@/api/chat";
import type { ChatFile } from "@/types/chat";

export function useAttachmentAccess(api: ChatApi, file: ChatFile) {
  const image = file.mimeType.startsWith("image/") && file.byteSize > 0;
  const root = useRef<HTMLDivElement>(null);
  const scope = useRef<AbortController | null>(null);
  const [preview, setPreview] = useState<{ url: string; expiresAt: number } | null>();
  const current = useRef<typeof preview>(undefined);
  const [error, setError] = useState<string | null>(null);
  const renewed = useRef(false);

  const loadPreview = useCallback(async () => {
    const signal = scope.current?.signal;
    if (!signal || signal.aborted) return;
    current.current = undefined;
    setPreview(undefined);
    try {
      const result = await api.access(file.id, "preview", signal);
      if (!signal.aborted) {
        current.current = result;
        setPreview(result);
      }
    } catch { if (!signal.aborted) setPreview(null); }
  }, [api, file.id]);

  useEffect(() => {
    const ctl = new AbortController();
    scope.current = ctl;
    const observer = new IntersectionObserver(entries => {
      if (!entries.some(item => item.isIntersecting)) return;
      observer.disconnect();
      void loadPreview();
    });
    if (image && root.current) observer.observe(root.current);
    return () => { observer.disconnect(); ctl.abort(); };
  }, [image, loadPreview]);

  async function open(purpose: "original" | "download") {
    const signal = scope.current?.signal;
    if (!signal || signal.aborted) return;
    setError(null);
    try {
      const result = await api.access(file.id, purpose, signal);
      if (signal.aborted) return;
      const link = document.createElement("a");
      link.href = result.url;
      link.target = "_blank";
      link.rel = "noreferrer noopener";
      link.click();
    } catch { if (!signal.aborted) setError(purpose === "original" ? "查看原图失败，请重试" : "下载失败，请重试"); }
  }

  function previewFailed() {
    if (!preview || current.current !== preview) return;
    current.current = null;
    if (!renewed.current && Date.now() >= preview.expiresAt) {
      renewed.current = true;
      void loadPreview();
    } else setPreview(null);
  }

  return { root, image, preview, error, open, previewFailed, loadPreview };
}
