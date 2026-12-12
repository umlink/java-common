import { useEffect, useRef, useState } from "react";
import type { ChatApi } from "../api/chat";
import { HttpError } from "../api/http";
import { checkFiles, optionsFor } from "../state/chatInputs";
import type { ChatFile, ModelChoice, ModelInfo } from "../types/chat";

export function useChatInputs(api: ChatApi, latest?: ModelInfo) {
  const [models, setModels] = useState<ModelChoice[]>([]);
  const [choice, setChoice] = useState<{ id: string; effort: string } | null>(null);
  const [files, setFiles] = useState<ChatFile[]>([]);
  const [uploading, setUploading] = useState(false);
  const [issue, setIssue] = useState<string | null>(null);
  const scope = useRef<AbortController | null>(null);
  const processing = useRef(false);
  const id = choice?.id ?? latest?.modelId ?? "default";
  const model = models.find(m => m.modelId === id);
  const effort = choice?.effort ?? latest?.reasoningEffort ?? "";
  const invalid = model ? checkFiles(model, files) : null;

  useEffect(() => {
    const ctl = new AbortController();
    scope.current = ctl;
    void api.models(ctl.signal).then(items => {
      if (!ctl.signal.aborted) setModels(items);
    }).catch(() => {
      if (!ctl.signal.aborted) setIssue("模型列表加载失败，请刷新页面");
    });
    return () => ctl.abort();
  }, [api]);

  async function upload(selection: File[]) {
    const signal = scope.current?.signal;
    if (!signal || !model || processing.current || !selection.length) return;
    const error = checkFiles(model, [...files, ...selection.map(f =>
      ({ id: "", fileName: f.name, mimeType: f.type, byteSize: f.size }))]);
    if (error) { setIssue(error); return; }
    processing.current = true;
    setUploading(true);
    setIssue(null);
    try {
      for (const file of selection) {
        const saved = await api.upload(file, signal);
        if (signal.aborted) return;
        setFiles(items => [...items, saved]);
      }
    } catch (error) {
      if (!signal.aborted) setIssue(error instanceof HttpError && error.status === 413
        ? "文件超出上传大小限制" : "上传未完成，请检查文件格式或网络后重新选择");
    } finally {
      processing.current = false;
      if (!signal.aborted) setUploading(false);
    }
  }

  function select(next: string, level: string) {
    const supported = models.find(m => m.modelId === next)?.reasoningEfforts.includes(level);
    setIssue(level && !supported ? "所选模型不支持原档位，已恢复模型默认" : null);
    setChoice({ id: next, effort: supported ? level : "" });
  }

  function reference(file: ChatFile) {
    if (!model || files.some(item => item.id === file.id)) return;
    if (files.length >= 4) { setIssue("每轮最多 4 个附件"); return; }
    setIssue(null);
    setFiles([...files, file]);
  }

  return {
    models, model, files, uploading, select, upload, reference,
    effort: model?.reasoningEfforts.includes(effort) ? effort : "",
    error: invalid ?? (models.length && !model ? "原模型已停用，请选择其他模型" : issue),
    ready: Boolean(model && !invalid && !uploading),
    sendOptions: model && optionsFor(model, effort, files),
    retryOptions: model && optionsFor(model, effort),
    remove: (id: string) => { setFiles(items => items.filter(item => item.id !== id)); setIssue(null); },
    clear: () => { setFiles([]); setIssue(null); },
  };
}

export type ChatInputs = ReturnType<typeof useChatInputs>;
