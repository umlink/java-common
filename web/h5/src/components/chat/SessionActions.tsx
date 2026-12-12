import { useState } from "react";
import { Dialog } from "@base-ui/react/dialog";
import { Menu } from "@base-ui/react/menu";
import { Ellipsis, Pencil, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import type { Session } from "@/types/chat";

interface Props {
  item: Session;
  change: (id: string, title: string | null) => Promise<void>;
}

export function SessionActions({ item, change }: Props) {
  const [action, setAction] = useState<"rename" | "delete" | null>(null);
  const [name, setName] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const deleting = action === "delete";
  const title = item.title || "新会话";
  const invalid = !deleting && (!name.trim() || [...name.trim()].length > 120);

  function open(next: "rename" | "delete") {
    setError("");
    setName(item.title);
    setAction(next);
  }

  async function submit() {
    if (busy || invalid) return;
    setBusy(true);
    try {
      await change(item.id, deleting ? null : name.trim());
      setAction(null);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "操作失败");
    } finally {
      setBusy(false);
    }
  }

  const row = "flex cursor-pointer items-center gap-2 rounded-md px-3 py-2 text-sm data-highlighted:bg-muted";
  return <>
    <Menu.Root>
      <Menu.Trigger aria-label={"管理会话 " + title}
        className="flex size-11 shrink-0 items-center justify-center rounded-full text-muted-foreground hover:bg-muted">
        <Ellipsis className="size-4" />
      </Menu.Trigger>
      <Menu.Portal>
        <Menu.Positioner align="end" sideOffset={3} className="z-60">
          <Menu.Popup className="rounded-xl border bg-popover p-1 shadow-md">
            <Menu.Item className={row} onClick={() => open("rename")}><Pencil className="size-4" />重命名</Menu.Item>
            <Menu.Item className={row + " text-destructive"} onClick={() => open("delete")}><Trash2 className="size-4" />删除</Menu.Item>
          </Menu.Popup>
        </Menu.Positioner>
      </Menu.Portal>
    </Menu.Root>
    <Dialog.Root open={action !== null} onOpenChange={value => { if (!value && !busy) setAction(null); }}>
      <Dialog.Portal>
        <Dialog.Backdrop className="fixed inset-0 z-60 bg-black/30" />
        <Dialog.Popup className="fixed top-1/2 left-1/2 z-60 w-[min(90vw,22rem)] -translate-1/2 rounded-2xl bg-background p-5 shadow-lg">
          <Dialog.Title className="font-medium">{deleting ? "删除会话？" : "重命名会话"}</Dialog.Title>
          <form className="mt-3 space-y-4" onSubmit={event => { event.preventDefault(); void submit(); }}>
            {deleting ? <Dialog.Description className="text-sm break-words text-muted-foreground">
              “{title}”将从会话列表移除，聊天记录和附件仍会保留。
            </Dialog.Description> : <Input aria-label="会话名称" autoFocus value={name} disabled={busy}
              onChange={event => setName(event.target.value)} placeholder="输入会话名称" />}
            {!deleting && [...name.trim()].length > 120 && <p className="text-sm text-destructive">最多 120 个字符</p>}
            {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
            <div className="flex justify-end gap-2">
              <Button type="button" variant="outline" disabled={busy} onClick={() => setAction(null)}>取消</Button>
              <Button type="submit" variant={deleting ? "destructive" : "default"} disabled={busy || invalid}>
                {deleting ? "确认删除" : "保存"}
              </Button>
            </div>
          </form>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  </>;
}
