import type { DELIVERY, EVENT, OUTPUT, ROLE, RUN } from "../constants/chat.ts";

export type RunStatus = (typeof RUN)[keyof typeof RUN];
export type DeliveryMode = (typeof DELIVERY)[keyof typeof DELIVERY];
export type OutputType = (typeof OUTPUT)[keyof typeof OUTPUT];
export type Role = (typeof ROLE)[keyof typeof ROLE];

export interface Session {
  id: string;
  title: string;
  createdAt: string;
  updatedAt: string;
}
export interface SessionCursor {
  beforeUpdatedAt: string;
  beforeId: string;
}
export interface SessionPage {
  sessions: Session[];
  next: SessionCursor | null;
}
export interface ActiveRun {
  runId: string;
  assistantMessageId: string;
  status: RunStatus;
}
export interface AcceptedRun extends ActiveRun {
  userMessageId: string;
}
export interface RunSnapshot extends ActiveRun, ModelInfo {
  totalTokens?: number | null;
  attachments?: ChatFile[];
  text: string;
  snapshotSeq: number;
  deliveryMode: DeliveryMode;
  errorCode: string | null;
}
export interface ChatMessage extends ModelInfo {
  finishedAt?: string | null;
  attachments: ChatFile[];
  id: string;
  messageSeq: number;
  role: Role;
  body: string;
  createdAt: string;
  runId: string | null;
  status: RunStatus | null;
  errorCode: string | null;
  snapshotSeq: number | null;
}
export interface History {
  messages: ChatMessage[];
  nextBeforeMessageSeq: number | null;
  activeRun: ActiveRun | null;
}
export interface Delta {
  kind: typeof EVENT.delta;
  runId: string;
  seq: number;
  text: string;
}
export interface Terminal {
  kind: typeof EVENT.terminal;
  runId: string;
}
export type ChatEvent = Delta | Terminal | { kind: typeof EVENT.heartbeat };

export interface ModelChoice {
  outputType: OutputType;
  modelId: string;
  modelVersion: string;
  displayName: string;
  provider: string;
  supportsMultimodal: boolean;
  textFiles: boolean;
  fileTypes?: { images: string[]; text: string[]; documents: string[] };
  reasoningEfforts: string[];
}
export interface ChatFile {
  id: string;
  fileName: string;
  mimeType: string;
  byteSize: number;
}
export interface SendOptions {
  outputType?: OutputType;
  modelId: string;
  modelVersion: string;
  reasoningEffort?: string;
  allowProviderChange?: boolean;
  attachmentIds?: string[];
}
export type RetryOptions = SendOptions | { allowProviderChange?: boolean; outputType?: OutputType };
export interface ModelInfo {
  outputType?: OutputType;
  modelId?: string;
  modelName?: string;
  provider?: string;
  reasoningEffort?: string;
}

export interface Provisional { value: AcceptedRun; text: string | null; files?: ChatFile[]; replaces?: string }
