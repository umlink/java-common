import { useEffect, useRef, useState } from "react";
import { Download, Paperclip, X } from "lucide-react";
import type { ChatApi } from "@/api/chat";
import type { ChatFile } from "@/types/chat";
import { Button } from "@/components/ui/button";

export interface AttachmentActions {
  api: ChatApi;
  onReference?: (file: ChatFile) => void;
}

export function Attachment({ file, api, onReference, onRemove }: AttachmentActions & {
  file: ChatFile; onRemove?: () => void;
}) {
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

  return (
    <div ref={root} className="flex max-w-full shrink-0 items-center gap-1 rounded-2xl border bg-background p-1 text-xs">
      {image && <button type="button" aria-label="查看原图" className="size-12 shrink-0" onClick={() => void open("original")}>
        {preview && <img referrerPolicy="no-referrer" src={preview} alt={file.fileName} className="size-full rounded-xl object-cover"
          onError={() => {
            if (!renewed.current && Date.now() >= expires.current) {
              renewed.current = true;
              void open("preview");
            } else setError(true);
          }} />}
      </button>}
      {!image && <Paperclip className="ml-1 size-4 shrink-0" />}
      <div className="min-w-0 max-w-32 truncate">{file.fileName}
        <div className="text-muted-foreground">{error || !file.byteSize ? "附件不可用" : Math.ceil(file.byteSize / 1024) + " KB"}</div>
      </div>
      {onRemove && <Button type="button" variant="ghost" size="icon-sm" aria-label="移除附件" onClick={onRemove}><X /></Button>}
      {!onRemove && file.byteSize > 0 && <>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="下载原件" onClick={() => void open("download")}><Download /></Button>
        {onReference && <Button type="button" variant="ghost" size="sm" onClick={() => onReference(file)}>再次引用</Button>}
      </>}
    </div>
  );
}
