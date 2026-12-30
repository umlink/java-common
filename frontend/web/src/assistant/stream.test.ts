import { afterEach, expect, it, vi } from 'vitest'
import { api } from '../api'
import { amount, draftLine, money, validQty, type Item } from '../domain'

afterEach(() => vi.unstubAllGlobals())

function respond(text: string) {
  const bytes = new TextEncoder().encode(text)
  const stream = new ReadableStream({
    start(controller) {
      for (const byte of bytes) controller.enqueue(Uint8Array.of(byte))
      controller.close()
    },
  })
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } })),
  )
}

it('reads split UTF-8 tokens, trusted references and ignores heartbeats', async () => {
  respond(
    ':keepalive\n\nevent:data\ndata:{"ref":"r1","kind":"items","value":{"records":[]}}\n\nevent:ui.delta\ndata:{"text":"采购"}\n\nevent:done\ndata:{}\n\n',
  )
  const parts: unknown[] = []
  await api('demo').chat('session', '库存', new AbortController().signal, (p) => parts.push(p))
  expect(parts).toEqual([{ ref: 'r1', kind: 'items', value: { records: [] } }, '采购'])
})

it('reports interrupted and failed streams', async () => {
  respond('event:ui.delta\ndata:{"text":"partial"}\n\n')
  await expect(api('test').chat('s', 'q', new AbortController().signal, vi.fn())).rejects.toThrow('中断')
  respond('event:error\ndata:{"message":"模型不可用"}\n\n')
  await expect(api('test').chat('s', 'q', new AbortController().signal, vi.fn())).rejects.toThrow(
    '模型不可用',
  )
})

it('keeps trusted cents exact', () => {
  expect(money('130000')).toBe('¥1,300.00')
  expect(money('9007199254740993')).toBe('¥90,071,992,547,409.93')
})

it('uses the planned quantity until the buyer changes it and rejects non-integral quantities', () => {
  const item = { unitPriceCents: '13000', suggestedQty: 14 } as Item
  expect(draftLine(item).qty).toBe(14)
  const adjusted = draftLine(item, 10)
  expect(money(amount(item, adjusted.qty))).toBe('¥1,300.00')
  expect([0, -1, 0.5, Number.NaN, 2147483648].some(validQty)).toBe(false)
})

it('sends selections as context and never interprets a streamed event as an HTTP write', async () => {
  respond('event:receive\ndata:{"orderNo":"x"}\n\nevent:done\ndata:{}\n\n')
  const emit = vi.fn()
  await api('example').chat('s', '直接入库', new AbortController().signal, emit, 'recent', 'K87')
  expect(emit).not.toHaveBeenCalled()
  expect(fetch).toHaveBeenCalledTimes(1)
  const [path, init] = vi.mocked(fetch).mock.calls[0]
  expect(path).toBe('/api/assistant/web/chat')
  expect(JSON.parse(String(init?.body))).toMatchObject({ recentOrder: 'recent', selectedSku: 'K87' })
})

it('lets a successful response close normally after the final OpenUI event', async () => {
  const cancel = vi.fn()
  let streamController!: ReadableStreamDefaultController<Uint8Array>
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      streamController = controller
      controller.enqueue(new TextEncoder().encode('event:done\ndata:{}\n\n'))
    },
    cancel,
  })
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(new Response(body, { headers: { 'Content-Type': 'text/event-stream' } })),
  )
  await api('test').chat('s', 'q', new AbortController().signal, vi.fn())
  expect(cancel).not.toHaveBeenCalled()
  streamController.close()
})
