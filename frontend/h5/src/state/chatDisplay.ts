import { CHAT_ERROR, CONNECTION, OUTPUT, ROLE, RUN, isActive } from "../constants/chat.ts";
import type { ChatFile, ChatMessage, OutputType, Provisional, Role, RunStatus } from "../types/chat.ts";
import { modelLabel } from "./chatInputs.ts";
import { matchesResult, type RunState } from "./chatRunReducer.ts";

export interface DisplayMessage {
  id: string;
  role: Role;
  body: string;
  attachments?: ChatFile[];
  modelLabel?: string;
  runId?: string | null;
  status?: RunStatus | null;
  snapshotSeq?: number | null;
  outputType?: OutputType;
  finishedAt?: string | null;
  waiting?: string;
  imageFrame?: boolean;
}

export function isFinal(status?: RunStatus | null) {
  return !!status && !isActive(status);
}

function reply(run: RunState, saved?: DisplayMessage): DisplayMessage {
  const aligned = saved && matchesResult(saved, run);
  return {
    id: run.assistantMessageId, role: ROLE.assistant, runId: run.runId,
    body: run.text, attachments: aligned ? saved.attachments : run.attachments, status: run.status, snapshotSeq: run.snapshotSeq,
    outputType: run.outputType ?? saved?.outputType, modelLabel: modelLabel(run) ?? saved?.modelLabel,
    finishedAt: aligned ? saved.finishedAt : null,
  };
}

export function addProvisional(items: Provisional[], next: Provisional): Provisional[] {
  const { value, replaces } = next;
  const remaining = items.filter(item => item.value.runId !== value.runId && item.value.runId !== replaces);
  const previous = replaces && items.find(item => item.value.runId === replaces);
  // Until history catches up, the previous turn may be the only copy of the question and its files.
  if (previous) return [...remaining, { ...previous, value, replaces: previous.replaces ?? replaces }];
  return [...remaining, next];
}

export function savedMessages(loaded: ChatMessage[], inserts: Provisional[], terminal: ReadonlyMap<string, RunState>) {
  const messages = new Map<string, DisplayMessage>();
  for (const message of loaded) {
    const saved = { ...message, modelLabel: modelLabel(message) };
    const result = terminal.get(message.id);
    messages.set(message.id, result && result.runId === message.runId ? reply(result, saved) : saved);
  }
  for (const { value, text, files, replaces } of inserts) {
    if (replaces) {
      const prior = loaded.find(m => m.runId === replaces);
      if (prior) messages.delete(prior.id);
    }
    if (text !== null && !messages.has(value.userMessageId)) {
      messages.set(value.userMessageId, { id: value.userMessageId, role: ROLE.user, body: text, attachments: files });
    }
    const result = terminal.get(value.assistantMessageId);
    if (result && result.runId === value.runId && !messages.has(value.assistantMessageId)) {
      messages.set(value.assistantMessageId, reply(result));
    }
  }
  return [...messages.values()];
}

export function missingImage(item: DisplayMessage) {
  return item.outputType === OUTPUT.image && item.status === RUN.completed && !item.attachments?.length;
}

function visible(item: DisplayMessage) {
  return item.body || item.attachments?.length || item.imageFrame || item.waiting || missingImage(item);
}

export function displayMessages(saved: DisplayMessage[], run: RunState | null, readBlocked: boolean, stopping: boolean) {
  const inactive = { activeId: null, streamingId: null, status: null };
  if (!run) return { ...inactive, items: saved.filter(visible) };
  const index = saved.findLastIndex(m => m.id === run.assistantMessageId);
  const existing = saved[index];
  if (existing && existing.runId !== run.runId) return { ...inactive, items: saved.filter(visible) };
  const active = isActive(run.status);
  // A history refresh can win the race with the task GET. Never attach its terminal
  // metadata to an unconfirmed prefix, even when their sequence numbers coincide.
  const confirming = run.connection === CONNECTION.confirming || isFinal(existing?.status);
  const recovering = run.connection === CONNECTION.recovering || run.missing !== null;
  const paused = confirming || recovering || readBlocked || stopping;
  const newer = existing && !isFinal(existing.status) && (existing.snapshotSeq ?? -1) > run.snapshotSeq;
  const item = active && newer ? { ...existing, finishedAt: null } : reply(run, existing);
  if (active && !run.text && isFinal(existing?.status) && existing?.body) item.body = existing.body;
  let status = null;
  if (active) {
    const image = item.outputType === OUTPUT.image;
    item.imageFrame = image && !item.attachments?.length;
    if (recovering && !readBlocked) status = "正在恢复对话";
    if (!paused) {
      if (item.status === RUN.pending) {
        if (image) item.waiting = "排队中";
        else status = "排队中";
      } else if (image) item.waiting = "正在生成图片";
      else if (!item.body && item.outputType === OUTPUT.text) item.waiting = "正在生成";
      else if (!item.body) status = "正在生成";
    }
  }
  const items = index < 0 ? [...saved, item] : saved.with(index, item);
  const live = active && !paused && !newer && run.connection === CONNECTION.live && item.body;
  return { items: items.filter(visible), activeId: active ? item.id : null, streamingId: live ? item.id : null, status };
}

export function runStatus(run: RunState | null, historical?: ChatMessage) {
  const status = run?.status ?? historical?.status;
  const errorCode = run ? run.errorCode : historical?.errorCode;
  const imageOutput = (run?.outputType ?? historical?.outputType) === OUTPUT.image;
  if (status === RUN.interrupted) {
    if (errorCode === CHAT_ERROR.systemBusy || errorCode === CHAT_ERROR.rejected) return "系统繁忙，请稍后重试";
    if (errorCode === CHAT_ERROR.throttled) return "模型请求过多，请稍后重试";
    if (errorCode === CHAT_ERROR.modelTimeout) return "模型响应超时";
  }
  if (imageOutput) {
    if (errorCode === CHAT_ERROR.refused) return "图片请求未通过审核";
    if (status === RUN.running) return "正在生成图片";
    if (status === RUN.cancelled) return "已停止生图";
    if (status === RUN.interrupted) return "生图中断";
    if (status === RUN.failed) return "生图失败";
  }
  switch (status) {
    case RUN.pending: return "排队中";
    case RUN.running: return "正在生成";
    case RUN.cancelled: return "已停止";
    case RUN.failed: return "生成失败";
    case RUN.interrupted:
      if (errorCode === CHAT_ERROR.documentTimeout) return "文档处理超时，请减少文档或页数";
      if (errorCode === CHAT_ERROR.streamBroken) return "模型响应中断";
      if (errorCode === CHAT_ERROR.leaseExpired) return "生成服务中断";
      if (errorCode === CHAT_ERROR.modelChanged) return "模型或档位已变更，请重新选择";
      if (errorCode === CHAT_ERROR.unsupportedFile) return "文档解析失败，请检查文件格式或加密状态";
      if (errorCode === CHAT_ERROR.contextLimit) return "内容超出模型输入上限，请精简问题或附件";
      if (errorCode === CHAT_ERROR.queueTimeout) return "排队超时";
      return "生成中断";
    default: return null;
  }
}
