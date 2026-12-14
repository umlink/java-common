import { useState } from "react";
import { Skeleton } from "@/components/ui/skeleton";
import { MessageFooter } from "@/components/ui/message";
import { useAttachmentAccess } from "@/hooks/useAttachmentAccess";
import { Download, ImageOff, Paperclip, X } from "lucide-react";
import type { ChatApi } from "@/api/chat";
import type { ChatFile } from "@/types/chat";
import { Button } from "@/components/ui/button";
import { ImagePreview } from "./ImagePreview";

export interface AttachmentActions {
  api: ChatApi;
  onReference?: (file: ChatFile) => void;
}

export function Attachment({ file, api, onReference, onRemove, generated, metadata }: AttachmentActions & {
  file: ChatFile; metadata?: React.ReactNode; generated?: boolean; onRemove?: () => void;
}) {
  const { root, image, preview, error, download, previewFailed, loadPreview } = useAttachmentAccess(api, file);
  const [loaded, setLoaded] = useState<typeof preview>();
  const [viewing, setViewing] = useState(false);
  const viewer = viewing && <ImagePreview file={file} api={api} onClose={() => setViewing(false)} />;
  const ready = !!preview && loaded === preview;
  const viewLabel = generated ? "查看生成图片" : "查看原图";
  const thumbnail = image && (
    <button type="button" className={generated ? "relative block aspect-square w-full rounded-xl bg-muted"
      : "relative size-12 shrink-0 rounded-xl bg-muted"}
      aria-label={preview === null ? "重新加载预览" : viewLabel}
      disabled={!ready && preview !== null} onClick={() => { if (preview) setViewing(true); else void loadPreview(); }}>
      {!ready && preview !== null && <Skeleton aria-hidden="true"
        className="absolute inset-0 rounded-xl bg-foreground/10 motion-reduce:animate-none" />}
      {preview && <img key={preview.url} referrerPolicy="no-referrer" src={preview.url} alt={generated ? "生成的图片" : ""}
        className={"absolute inset-0 size-full rounded-xl motion-safe:transition-opacity motion-safe:duration-150 "
          + (generated ? "object-contain " : "object-cover ") + (ready ? "opacity-100" : "opacity-0")}
        onLoad={() => setLoaded(preview)} onError={previewFailed} />}
      {preview === null && <ImageOff className="mx-auto size-4 text-muted-foreground" />}
    </button>
  );
  const status = preview === null ? "点击重载预览" : Math.ceil(file.byteSize / 1024) + " KB";
  if (generated) {
    return (
      <div ref={root} className="w-80 max-w-full space-y-1">
        {viewer}
        {thumbnail}
        {preview === null && <div role="status" className="text-sm text-muted-foreground">点击重载预览</div>}
        {!file.byteSize && <div className="flex aspect-square items-center justify-center rounded-xl bg-muted text-muted-foreground">
          图片暂不可用
        </div>}
        {error && <div role="status" className="text-sm text-destructive">{error}</div>}
        {file.byteSize > 0 && <MessageFooter className="flex-wrap gap-1">
          <Button type="button" variant="ghost" size="sm" className="min-h-11" onClick={() => void download()}>
            <Download />下载原图
          </Button>
          {onReference && <Button type="button" variant="ghost" size="sm" className="min-h-11"
            onClick={() => onReference(file)}>再次引用</Button>}
          {metadata}
        </MessageFooter>}
      </div>
    );
  }

  return (
    <div ref={root} className="flex max-w-full shrink-0 items-center gap-1 rounded-2xl border bg-background p-1 text-xs">
      {viewer}
      {thumbnail}
      {!image && <Paperclip className="ml-1 size-4 shrink-0" />}
      <div className="min-w-0 max-w-32 truncate">{file.fileName}
        <div className="text-muted-foreground">{error ?? (!file.byteSize ? "附件不可用" : status)}</div>
      </div>
      {onRemove && <Button type="button" variant="ghost" size="icon-sm" aria-label="移除附件" onClick={onRemove}><X /></Button>}
      {!onRemove && file.byteSize > 0 && <>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="下载原件" onClick={() => void download()}><Download /></Button>
        {onReference && <Button type="button" variant="ghost" size="sm" onClick={() => onReference(file)}>再次引用</Button>}
      </>}
    </div>
  );
}
