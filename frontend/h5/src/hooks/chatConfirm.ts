import { hasPagedDocument } from "../state/chatInputs";
import type { ChatFile } from "../types/chat";

// Keep decisions synchronous. No confirmation can outlive the page or be reused by another action.
export function confirmLeavePending() {
  return window.confirm("发送结果尚未确认，离开后无法用原请求重试。确认离开？");
}

export function confirmDocumentRetry(files?: ChatFile[]) {
  if (!files) return window.confirm("原问题尚未加载。如有文档，将重新上传并解析。确认继续？");
  return !hasPagedDocument(files) || window.confirm("将重新上传并解析原文档。确认继续？");
}

export function confirmImageRetry() {
  return window.confirm("确认使用原描述生成一张图片？");
}

export function confirmTransfer(provider: string, source: "image" | "regenerate" | "send" | "summary") {
  if (source === "summary") {
    return window.confirm("历史包含其他服务商处理过的内容，确认发送给 " + provider + "？");
  }
  const material = {
    image: "本轮生图描述",
    regenerate: "原问题、原附件及历史文字（可能包含附件信息）",
    send: "当前输入、所选附件及历史文字（可能包含附件信息）",
  };
  return window.confirm("本次将向 " + provider + " 发送" + material[source] + "。确认发送？");
}

export function confirmCompaction(provider: string, pending: { confirmed: boolean } | null) {
  if (!pending) return window.confirm("将向 " + provider + " 发送较早的文字问答和已有摘要。原消息保留。确认继续？");
  const scope = pending.confirmed ? "（含其他服务商处理的内容）" : "";
  return window.confirm("将用原键核对。若此前未受理，会向 " + provider + " 发送较早的问答和摘要" + scope + "。确认继续？");
}
