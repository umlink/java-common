import { useEffect, useState } from "react";
import { Dialog } from "@base-ui/react/dialog";
import { LoaderCircle, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { ChatApi } from "@/api/chat";
import type { ChatFile } from "@/types/chat";

export function ImagePreview({ file, api, onClose }: {
  file: ChatFile; api: ChatApi; onClose: () => void;
}) {
  const [url, setUrl] = useState<string>();
  const [loaded, setLoaded] = useState(false);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    const ctl = new AbortController();
    void api.access(file.id, "original", ctl.signal).then(access => {
      if (!ctl.signal.aborted) setUrl(access.url);
    }).catch(() => { if (!ctl.signal.aborted) setFailed(true); });
    return () => ctl.abort();
  }, [api, file.id]);

  return <Dialog.Root defaultOpen onOpenChange={open => { if (!open) onClose(); }}>
    <Dialog.Portal>
      <Dialog.Backdrop className="fixed inset-0 z-70 bg-background" />
      <Dialog.Popup className="fixed inset-0 z-70 flex h-dvh w-screen flex-col bg-background p-3
        pt-[max(0.75rem,env(safe-area-inset-top))] pb-[max(0.75rem,env(safe-area-inset-bottom))]">
        <div className="flex shrink-0 items-center gap-3">
          <Dialog.Title className="min-w-0 flex-1 truncate text-sm">{file.fileName}</Dialog.Title>
          <Dialog.Close render={<Button type="button" variant="ghost" size="icon" aria-label="关闭图片预览" />}>
            <X />
          </Dialog.Close>
        </div>
        <div className="relative flex min-h-0 flex-1 items-center justify-center overflow-auto">
          {!loaded && !failed && <LoaderCircle role="status" aria-label="正在加载原图"
            className="absolute size-5 animate-spin motion-reduce:animate-none" />}
          {failed ? <p role="alert" className="text-sm text-destructive">查看原图失败，请关闭后重试</p>
            : url && <img src={url} alt="图片原图" referrerPolicy="no-referrer"
              className={"max-h-full max-w-full object-contain " + (loaded ? "" : "invisible")}
              onLoad={() => setLoaded(true)} onError={() => setFailed(true)} />}
        </div>
      </Dialog.Popup>
    </Dialog.Portal>
  </Dialog.Root>;
}
