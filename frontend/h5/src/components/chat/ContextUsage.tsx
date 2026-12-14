import type { ModelChoice } from "@/types/chat";
import { useChatContext } from "@/hooks/useChatContext";
import { Button } from "@/components/ui/button";
import { Popover } from "@base-ui/react/popover";
import { CircleDashed } from "lucide-react";
import type { ChatApi } from "@/api/chat";
import { InputGroupButton } from "@/components/ui/input-group";

type Report = Awaited<ReturnType<ChatApi["context"]>>;

const coverage = {
  COMPLETE: "已纳入全部有效历史",
  CAPACITY: "容量不足，已略去较早的问答",
  TURN_TOO_LARGE: "最近一轮过长，无法纳入历史",
  SCAN_LIMIT: "达到历史读取上限，已略去较早的问答",
};

function Details({ report }: { report: Report }) {
  const { available, estimated, lastUsage } = report;
  const percent = available ? Math.round(estimated * 100 / available) : null;
  return <>
    <p className="mt-2 font-medium">{percent === null ? "暂无法估算" : "预计占用 " + percent + "%"}</p>
    <p>{coverage[report.coverage]}（{report.includedTurns} 轮）</p>
    <p className="mt-1 text-xs text-muted-foreground">按已保存的问答和当前模型估算，不含草稿与本次附件。</p>
    <section className="mt-3 border-t pt-2">
      <h4 className="font-medium">上次文字请求 · Token</h4>
      <p>输入 {lastUsage?.promptTokens ?? "—"} · 输出 {lastUsage?.completionTokens ?? "—"} · 总计 {lastUsage?.totalTokens ?? "—"}</p>
    </section>
  </>;
}

export function ContextUsage({ api, sessionId, model, active }: {
  api: ChatApi; sessionId: string; model: ModelChoice; active: boolean;
}) {
  const { open, toggle, report, notice, pending, busy, compact } = useChatContext(api, sessionId, model, active);
  const info = report?.compaction;
  const loadingLabel = report === null ? "暂无法估算" : "正在读取";
  const action = pending ? "核对压缩请求" : "压缩上下文";
  return (
    <Popover.Root open={open} onOpenChange={toggle}>
      <Popover.Trigger aria-label="上下文用量" render={<InputGroupButton size="icon-sm" variant="ghost" />}>
        <CircleDashed aria-hidden="true" />
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Positioner side="top" align="end" sideOffset={8} className="z-30">
          <Popover.Popup className="w-72 max-w-[var(--available-width)] rounded-xl border bg-popover p-4 text-sm text-popover-foreground shadow-md">
            <Popover.Title className="font-medium">上下文用量</Popover.Title>
            {report ? <Details report={report} /> : <p role="status">{loadingLabel}</p>}
            {info && <section className="mt-3 border-t pt-2">
              <p>自动压缩{info.automatic ? "已开启" : "已关闭"}</p>
              {info.summarized && <p>已纳入早期摘要</p>}
              <Button size="sm" type="button" className="mt-2" disabled={busy || (!pending && !info.canCompact)}
                onClick={() => void compact()}>
                {busy ? "正在压缩" : action}
              </Button>
            </section>}
            {notice && <p className="mt-2" role="status">{notice}</p>}
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  );
}
