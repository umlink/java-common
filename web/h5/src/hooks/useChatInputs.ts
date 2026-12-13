import { useEffect, useRef, useState } from "react";
import type { ChatApi } from "../api/chat";
import { CHAT_ERROR, isRetryable, OUTPUT } from "../constants/chat";
import { HttpError } from "../api/http";
import { checkFiles, optionsFor } from "../state/chatInputs";
import type { ChatFile, ChatMessage, ModelChoice } from "../types/chat";

export function useChatInputs(api: ChatApi, latest?: ChatMessage) {
  const [catalog, setModels] = useState<ModelChoice[]>([]);
  const [imageId, setImageId] = useState<string | null>(null);
  const imageMode = imageId !== null;
  const imageModels = catalog.filter(m => m.outputType === OUTPUT.image);
  const models = imageMode ? imageModels : catalog.filter(m => m.outputType === OUTPUT.text);
  // A draft owns its explicit choice. Paging or refreshing history only updates the fallback.
  const [choice, setChoice] = useState<{ id: string; effort: string } | null>(null);
  const [files, setFiles] = useState<ChatFile[]>([]);
  const [uploading, setUploading] = useState(false);
  const [failed, setFailed] = useState<string | null>(null);
  const [issue, setIssue] = useState<string | null>(null);
  const scope = useRef<AbortController | null>(null);
  const processing = useRef(false);
  const id = imageId ?? choice?.id ?? latest?.modelId ?? "default";
  const model = models.find(m => m.modelId === id);
  const effort = imageMode ? "" : (choice?.effort ?? latest?.reasoningEffort ?? "");
  const effortUnavailable = Boolean(effort && model && !model.reasoningEfforts.includes(effort));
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
    if (!signal || !model || failed || processing.current || !selection.length) return;
    if (imageMode) { setFailed("本轮仅支持文字描述，请退出生图后再添加附件"); return; }
    const error = checkFiles(model, [...files, ...selection.map(f =>
      ({ id: "", fileName: f.name, mimeType: f.type, byteSize: f.size }))]);
    if (error) { setFailed(error); return; }
    processing.current = true;
    setUploading(true);
    setIssue(null);
    let uploaded = 0;
    try {
      for (const file of selection) {
        const saved = await api.upload(file, signal);
        if (signal.aborted) return;
        setFiles(items => [...items, saved]);
        uploaded++;
      }
    } catch (error) {
      if (signal.aborted) return;
      let reason = "上传未完成";
      if (error instanceof HttpError) {
        if (error.code === CHAT_ERROR.systemBusy) reason = "系统繁忙，请稍后重试";
        if (error.code === CHAT_ERROR.throttled) reason = "上传过于频繁，请稍后重试";
        if (error.status === 413) reason = "文件超出上传大小限制";
        if (error.code === CHAT_ERROR.unsupportedFile) reason = "文件格式或内容不受支持";
      }
      setFailed(reason + "：" + selection.slice(uploaded).map(file => file.name).join("、"));
    } finally {
      processing.current = false;
      if (!signal.aborted) setUploading(false);
    }
  }

  function toggleImage() {
    if (!imageMode && (files.length || failed || processing.current)) {
      setIssue("请先处理或移除附件，再生成图片");
      return;
    }
    setIssue(null);
    setFailed(null);
    setImageId(imageMode ? null : imageModels[0]?.modelId ?? null);
  }

  function select(next: string, level: string) {
    if (imageMode) { setImageId(next); setIssue(null); return; }
    const supported = models.find(m => m.modelId === next)?.reasoningEfforts.includes(level);
    setIssue(level && !supported ? "所选模型不支持原档位，已恢复模型默认" : null);
    setChoice({ id: next, effort: supported ? level : "" });
  }

  function reference(file: ChatFile) {
    if (imageMode || !model || files.some(item => item.id === file.id)) return;
    setIssue(null);
    setFiles([...files, file]);
  }

  return {
    catalog, models, model, imageMode, imageModels, toggleImage, files, uploading, select, upload, reference,
    failed, dismissFailed: () => setFailed(null),
    inherited: !imageMode && !choice && (effortUnavailable || isRetryable(latest?.status ?? null)),
    effort,
    error: invalid ?? (models.length && !model ? "原模型已停用，请选择其他模型" : issue)
      ?? (effortUnavailable ? "原思考等级不可用，请重选模型或档位" : null),
    ready: Boolean(model && !invalid && !uploading && !failed),
    sendOptions: model && !effortUnavailable ? optionsFor(model, effort, files) : undefined,
    retryOptions: model && choice ? optionsFor(model, effort) : undefined,
    remove: (id: string) => { setFiles(items => items.filter(item => item.id !== id)); setIssue(null); },
    clear: () => {
      if (!imageMode) setChoice(null);
      setFiles([]);
      setImageId(null);
      setIssue(null);
    },
  };
}

export type ChatInputs = ReturnType<typeof useChatInputs>;
