import { useAttachmentAccess } from "@/hooks/useAttachmentAccess";
import { Download, Paperclip, X } from "lucide-react";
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
  const { root, image, preview, error, open, previewFailed } = useAttachmentAccess(api, file);
  if (generated) {
    return (
      <div ref={root} className="w-80 max-w-full space-y-1">
        {image && preview && <button type="button" className="block w-full" aria-label="查看生成图片"
          onClick={() => void open("original")}>
          <img className="h-auto w-full rounded-xl" alt="生成的图片" referrerPolicy="no-referrer"
            src={preview} onError={previewFailed} />
        </button>}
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
      {image && <button type="button" aria-label="查看原图" className="size-12 shrink-0" onClick={() => void open("original")}>
        {preview && <img referrerPolicy="no-referrer" src={preview} alt={file.fileName} className="size-full rounded-xl object-cover"
          onError={previewFailed} />}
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
