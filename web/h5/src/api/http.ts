import { object, string } from "./decode.ts";
import type { Decoder } from "./decode.ts";

export const REQUEST_TIMEOUT_MS = 12_000;

export function requestSignal(signal?: AbortSignal) {
  const deadline = AbortSignal.timeout(REQUEST_TIMEOUT_MS);
  return signal ? AbortSignal.any([signal, deadline]) : deadline;
}

export class HttpError extends Error {
  readonly status: number;
  readonly code: string;
  readonly retryAfterMs: number | null;
  readonly traceId: string | null;

  constructor(status: number, code: string, retryAfterMs: number | null, traceId: string | null = null) {
    super(code);
    this.status = status;
    this.code = code;
    this.retryAfterMs = retryAfterMs;
    this.traceId = traceId;
  }
}

export async function httpError(response: Response): Promise<HttpError> {
  let code = "REQUEST_REJECTED";
  let traceId = response.headers.get("X-Trace-Id");
  try {
    const value = object(await response.json());
    if (typeof value.code === "string") code = value.code;
    if (!traceId && typeof value.traceId === "string") traceId = value.traceId;
  } catch {
    // An empty or non-JSON error still has an authoritative HTTP status.
  }
  const seconds = Number(response.headers.get("Retry-After"));
  return new HttpError(response.status, code, seconds > 0 && Number.isFinite(seconds) ? seconds * 1000 : null, traceId);
}

export async function jsonResponse<T>(response: Response, decode: Decoder<T>): Promise<T> {
  if (!response.ok) throw await httpError(response);
  const data = object(await response.json());
  if (string(data.code) !== "OK") throw new HttpError(response.status, string(data.code), null);
  return decode(data.data);
}

export async function postJson(url: string, body: object, signal?: AbortSignal) {
  return fetch(url, {
    method: "POST", credentials: "same-origin", cache: "no-store", signal: requestSignal(signal),
    headers: { "Content-Type": "application/json", Accept: "application/json", "X-H5-Client": "web" },
    body: JSON.stringify(body),
  });
}
