import { useEffect, useRef, useState } from "react";
import type { ChatApi } from "@/api/chat";
import type { ChatFile } from "@/types/chat";

export function useAttachmentAccess(api: ChatApi, file: ChatFile) {
  const image = file.mimeType.startsWith("image/");
  const root = useRef<HTMLDivElement>(null);
  const scope = useRef<AbortController | null>(null);
  const [preview, setPreview] = useState("");
  const [error, setError] = useState(false);
  const expires = useRef(0);
  const renewed = useRef(false);

  useEffect(() => {
    const ctl = new AbortController();
    scope.current = ctl;
    const observer = new IntersectionObserver(entries => {
      if (!entries.some(item => item.isIntersecting)) return;
      observer.disconnect();
      void api.access(file.id, "preview", ctl.signal).then(result => {
        if (!ctl.signal.aborted) {
          expires.current = result.expiresAt;
          setPreview(result.url);
        }
      }).catch(() => { if (!ctl.signal.aborted) setError(true); });
    });
    if (image && root.current) observer.observe(root.current);
    return () => { observer.disconnect(); ctl.abort(); };
  }, [api, file.id, image]);

  async function open(purpose: "original" | "download" | "preview") {
    const signal = scope.current?.signal;
    if (!signal || signal.aborted) return;
    try {
      const result = await api.access(file.id, purpose, signal);
      if (signal.aborted) return;
      if (purpose === "preview") { setPreview(result.url); return; }
      const link = document.createElement("a");
      link.href = result.url;
      link.target = "_blank";
      link.rel = "noreferrer noopener";
      link.click();
    } catch { if (!signal.aborted) setError(true); }
  }

  function previewFailed() {
    if (!renewed.current && Date.now() >= expires.current) {
      renewed.current = true;
      void open("preview");
    } else setError(true);
  }

  return { root, image, preview, error, open, previewFailed };
}
