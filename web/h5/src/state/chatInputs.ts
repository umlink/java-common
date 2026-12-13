import { OUTPUT } from "../constants/chat.ts";
import type { ChatFile, ModelChoice, ModelInfo, SendOptions } from "../types/chat.ts";

const MiB = 1024 * 1024;

function fileTypes(model: ModelChoice): NonNullable<ModelChoice["fileTypes"]> {
  return model.fileTypes ?? {
    images: model.supportsMultimodal ? ["jpg", "jpeg", "png"] : [],
    text: model.textFiles ? ["txt", "md", "markdown"] : [],
    documents: [],
  };
}

export function acceptedFiles(model?: ModelChoice) {
  if (!model) return "";
  const types = fileTypes(model);
  const images = [...new Set(types.images.map(extension => "image/" + (extension === "jpg" ? "jpeg" : extension)))];
  return [...images, ...[...types.images, ...types.text, ...types.documents].map(extension => "." + extension)].join(",");
}

export function hasPagedDocument(files: ChatFile[]) {
  return files.some(file => /\.(pdf|docx?|pptx?)$/i.test(file.fileName));
}

export function documentNotice(model: ModelChoice | undefined, files: ChatFile[]) {
  if (!model || !files.some(file => fileTypes(model).documents.includes(
    file.fileName.split(".").at(-1)?.toLowerCase() ?? ""))) return null;
  const recipient = model.provider === "default" ? model.displayName + " 的服务商" : model.provider;
  return "发送时将向 " + recipient + " 上传文档原件";
}

export function checkFiles(model: ModelChoice, files: ChatFile[]) {
  if (files.length > 4 || files.reduce((sum, file) => sum + file.byteSize, 0) > 10 * MiB) {
    return "每轮最多 4 个附件，合计不超过 10 MiB";
  }
  const types = fileTypes(model);
  for (const file of files) {
    if (!file.byteSize) return "附件为空或已失效";
    const extension = /\.([^.]+)$/.exec(file.fileName)?.[1].toLowerCase() ?? "";
    const image = types.images.includes(extension);
    const text = types.text.includes(extension);
    if (!image && !text && !types.documents.includes(extension)) {
      return "当前模型不支持该文件格式，请移除附件或切换模型";
    }
    if (file.byteSize > (text ? 65536 : 5 * MiB)) return "图片和文档单个最大 5 MiB，纯文本最大 64 KiB";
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
