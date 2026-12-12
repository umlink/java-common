import { OUTPUT } from "../constants/chat.ts";
import type { ChatFile, ModelChoice, ModelInfo, SendOptions } from "../types/chat.ts";

const MiB = 1024 * 1024;
export function checkFiles(model: ModelChoice, files: ChatFile[], draft?: string) {
  if (files.length > 4 || files.reduce((sum, file) => sum + file.byteSize, 0) > 10 * MiB) {
    return "每轮最多 4 个附件，合计不超过 10 MiB";
  }
  const budget = model.inputBudget;
  let cost = 0;
  for (const file of files) {
    if (!file.byteSize) return "附件为空或已失效";
    const image = /\.(jpe?g|png)$/i.test(file.fileName);
    if (!image && !/\.(txt|md|markdown)$/i.test(file.fileName)) return "仅支持 JPEG、PNG、TXT 和 Markdown";
    if (!(image ? model.supportsMultimodal : model.textFiles)) return "当前模型不支持该附件，请移除或切换模型";
    if (file.byteSize > (image ? 5 * MiB : 65536)) return "单图最大 5 MiB，文本文件最大 64 KiB";
    if (budget) cost += image ? budget.imageCost : file.byteSize + budget.textFileOverhead;
  }
  if (!budget || !files.length) return null;
  // Before upload only reject files that cannot fit even with a one-byte question.
  if (cost >= budget.available) return "附件超过模型输入上限，请精简文件或减少图片";
  if (draft !== undefined) {
    const promptBytes = draft.trim() ? new TextEncoder().encode(draft).length : budget.defaultPromptBytes;
    if (cost + promptBytes > budget.available) return "问题和附件合计超出模型输入上限，请缩短问题或减少附件";
  }
  return null;
}

export function optionsFor(model: ModelChoice, effort: string, files?: ChatFile[]): SendOptions {
  if (model.outputType === OUTPUT.image) {
    return { modelId: model.modelId, modelVersion: model.modelVersion, outputType: OUTPUT.image };
  }
  return {
    modelId: model.modelId, modelVersion: model.modelVersion,
    reasoningEffort: model.reasoningEfforts.includes(effort) ? effort : undefined,
    attachmentIds: files?.map(file => file.id),
  };
}

export function effortName(value?: string) {
  const labels: Record<string, string> = {
    none: "关闭", minimal: "最低", low: "低", medium: "中", high: "高", xhigh: "极高", max: "最高",
  };
  return value ? labels[value] ?? value : "模型默认";
}

export function modelLabel(info: ModelInfo) {
  if (!info.modelName) return undefined;
  return info.modelName + " · " + (info.outputType === OUTPUT.image ? "生图" : effortName(info.reasoningEffort));
}
