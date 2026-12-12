import { useAttachmentAccess } from "@/hooks/useAttachmentAccess";
import { Download, ImageOff, Paperclip, X } from "lucide-react";
import type { ChatApi } from "@/api/chat";
import type { ChatFile } from "@/types/chat";
import { Button } from "@/components/ui/button";

export interface AttachmentActions {
  api: ChatApi;
  onReference?: (file: ChatFile) => void;
}

export function Attachment({ file, api, onReference, onRemove, generated }: AttachmentActions & {
  file: ChatFile; generated?: boolean; onRemove?: () => void;
}) {
  const { root, image, preview, error, open, previewFailed, loadPreview } = useAttachmentAccess(api, file);
  const viewLabel = generated ? "查看生成图片" : "查看原图";
  const thumbnail = image && (
    <button type="button" className={generated ? "block w-full" : "size-12 shrink-0"}
      aria-label={preview === null ? "重新加载预览" : viewLabel}
      disabled={preview === undefined} onClick={() => void (preview ? open("original") : loadPreview())}>
      {preview ? <img referrerPolicy="no-referrer" src={preview.url} alt={generated ? "生成的图片" : ""}
        className={generated ? "h-auto w-full rounded-xl" : "size-full rounded-xl object-cover"}
        onError={previewFailed} /> :
        <span className="flex min-h-12 items-center justify-center rounded-xl bg-muted text-muted-foreground">
          {preview === null ? <ImageOff className="size-4" /> : <span className="size-4 animate-pulse rounded-full bg-background" />}
        </span>}
    </button>
  );
  const status = preview === null ? "点击重载预览" : Math.ceil(file.byteSize / 1024) + " KB";
  if (generated) {
    return (
      <div ref={root} className="w-80 max-w-full space-y-1">
        {thumbnail}
        {preview === null && <div role="status" className="text-sm text-muted-foreground">点击重载预览</div>}
        {(error || !file.byteSize) && <div role="status" className="text-sm text-muted-foreground">图片暂不可用</div>}
        {file.byteSize > 0 && <div className="flex flex-wrap gap-1">
          <Button type="button" variant="ghost" size="sm" onClick={() => void open("download")}>
            <Download />下载原图
          </Button>
          {onReference && <Button type="button" variant="ghost" size="sm" onClick={() => onReference(file)}>再次引用</Button>}
        </div>}
      </div>
    );
  }

  return (
    <div ref={root} className="flex max-w-full shrink-0 items-center gap-1 rounded-2xl border bg-background p-1 text-xs">
      {thumbnail}
      {!image && <Paperclip className="ml-1 size-4 shrink-0" />}
      <div className="min-w-0 max-w-32 truncate">{file.fileName}
        <div className="text-muted-foreground">{error || !file.byteSize ? "附件不可用" : status}</div>
      </div>
      {onRemove && <Button type="button" variant="ghost" size="icon-sm" aria-label="移除附件" onClick={onRemove}><X /></Button>}
      {!onRemove && file.byteSize > 0 && <>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="下载原件" onClick={() => void open("download")}><Download /></Button>
        {onReference && <Button type="button" variant="ghost" size="sm" onClick={() => onReference(file)}>再次引用</Button>}
      </>}
    </div>
  );
}
