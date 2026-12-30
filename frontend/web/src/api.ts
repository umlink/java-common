import { EventSourceParserStream } from 'eventsource-parser/stream'
import type { Result } from './domain'

export class ApiFailure extends Error {
  constructor(
    message: string,
    public status: number,
    public code: string,
  ) {
    super(message)
  }
}

const prefix = import.meta.env.VITE_API_PREFIX || '/api'
export const inventory = '/inventory/web'
export const orders = '/purchase/web/orders'

export function api(token: string) {
  async function request(
    path: string,
    body?: unknown,
    options: { key?: string; signal?: AbortSignal; stream?: boolean } = {},
  ) {
    const signal = options.signal
    const res = await fetch(prefix + path, {
      method: body === undefined ? 'GET' : 'POST',
      headers: {
        Authorization: 'Bearer ' + token,
        Accept: options.stream ? 'text/event-stream, application/json' : 'application/json',
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
        ...(options.key ? { 'Idempotency-Key': options.key } : {}),
      },
      body: JSON.stringify(body),
      signal: options.stream
        ? signal
        : AbortSignal.any([...(signal ? [signal] : []), AbortSignal.timeout(20000)]),
    })
    if (!res.ok) {
      const fault = res.headers.get('content-type')?.includes('json') ? await res.json() : null
      throw new ApiFailure(fault?.message || '请求失败，请检查服务连接', res.status, fault?.code)
    }
    return res
  }

  return {
    async json<T>(
      path: string,
      body?: unknown,
      options?: { key?: string; signal?: AbortSignal },
    ): Promise<T> {
      const response = await request(path, body, options)
      return (await response.json()).data
    },
    async chat(
      conversationId: string,
      message: string,
      signal: AbortSignal,
      emit: (part: Result | string) => void,
      recentOrder?: string,
      selectedSku?: string,
    ) {
      const res = await request(
        '/assistant/web/chat',
        { conversationId, message, recentOrder, selectedSku },
        { signal, stream: true },
      )
      if (!res.body || !res.headers.get('content-type')?.includes('text/event-stream')) {
        throw Error('未收到对话流，请检查 API 地址')
      }
      const reader = res.body
        .pipeThrough(new TextDecoderStream())
        .pipeThrough(new EventSourceParserStream())
        .getReader()
      try {
        while (true) {
          const { done, value } = await reader.read()
          if (done) throw Error('连接中断，请重新提问')
          const data = JSON.parse(value.data)
          switch (value.event) {
            case 'data':
              emit(data)
              break
            case 'ui.delta':
              emit(data.text)
              break
            case 'done':
              return
            case 'error':
              throw Error(data.message)
          }
        }
      } catch (error) {
        await reader.cancel()
        throw error
      } finally {
        reader.releaseLock()
      }
    },
  }
}
export type Client = ReturnType<typeof api>
