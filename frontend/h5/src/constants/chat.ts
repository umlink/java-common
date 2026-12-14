const routes = globalThis.document?.documentElement.dataset;
export const CHAT_BASE = routes?.chatApi ?? "/api/chat/h5";
export const AUTH_BASE = routes?.authApi ?? "/api/user/h5";
export const OUTPUT = { text: "text", image: "image" } as const;
export const RUN = {
  pending: "PENDING",
  running: "RUNNING",
  completed: "COMPLETED",
  failed: "FAILED",
  interrupted: "INTERRUPTED",
  cancelled: "CANCELLED",
} as const;
export const DELIVERY = { stream: "STREAM", snapshot: "SNAPSHOT_ONLY" } as const;
export const CONNECTION = {
  opening: "opening", live: "live", polling: "polling", recovering: "recovering",
  confirming: "confirming", closed: "closed",
} as const;
export const EVENT = { delta: "delta", terminal: "terminal", heartbeat: "heartbeat" } as const;
export const ROLE = { user: "user", assistant: "assistant" } as const;
export const CHAT_ERROR = {
  refused: "MODEL_REFUSED",
  busy: "SESSION_BUSY",
  systemBusy: "SYSTEM_BUSY",
  rejected: "EXECUTOR_REJECTED",
  conflict: "KEY_CONFLICT",
  retryNotAllowed: "RETRY_NOT_ALLOWED",
  throttled: "TOO_MANY_REQUESTS",
  queueTimeout: "QUEUE_TIMEOUT",
  documentTimeout: "DOCUMENT_TIMEOUT",
  streamBroken: "STREAM_BROKEN",
  leaseExpired: "LEASE_EXPIRED",
  modelTimeout: "MODEL_TIMEOUT",
  modelChanged: "MODEL_CHANGED",
  confirmProvider: "CONFIRM_PROVIDER",
  providerBlocked: "PROVIDER_BLOCKED",
  attachmentUnavailable: "ATTACHMENT_UNAVAILABLE",
  outputLimit: "OUTPUT_LIMIT",
  contextLimit: "CONTEXT_LIMIT",
  unsupportedFile: "UNSUPPORTED_FILE",
} as const;

export const PAGE_SIZE = 20;
export const SILENCE_MS = 20_000;
export const RECOVERY_MAX_MS = 8_000;
export const RECONNECT_MIN_MS = 500;
export const POLL_MIN_MS = 2_000;
export const MAX_SSE_EVENT_BYTES = 256 * 1024;

export const isActive = (status: (typeof RUN)[keyof typeof RUN]) =>
  status === RUN.pending || status === RUN.running;
export const isRetryable = (status: (typeof RUN)[keyof typeof RUN] | null) =>
  status === RUN.failed || status === RUN.interrupted || status === RUN.cancelled;
