import { useEffect, useRef, useState } from 'react'
import type { Client } from '../api'
import type { Result } from '../domain'

export type Turn = {
  question: string
  results: Result[]
  recentOrder?: string
  receipts: string[]
  response: string
  status: 'streaming' | 'done' | 'failed'
  error?: string
}

export function useConversation(client: Client) {
  const [session, setSession] = useState(() => crypto.randomUUID())
  const recentOrder = useRef<string | undefined>(undefined)
  const selectedSku = useRef<string | undefined>(undefined)
  const pending = useRef<AbortController | null>(null)
  const [turns, setTurns] = useState<Turn[]>([])
  const busy = turns.at(-1)?.status === 'streaming'
  useEffect(() => () => pending.current?.abort(), [])

  async function ask(input: string) {
    const question = input.trim()
    if (!question || pending.current) return
    const controller = new AbortController()
    pending.current = controller
    const turn: Turn = {
      question,
      results: [],
      recentOrder: recentOrder.current,
      receipts: [],
      response: '',
      status: 'streaming',
    }
    setTurns((previous) => [...previous, turn])
    function update(fn: (last: Turn) => Turn) {
      setTurns((previous) => (previous.length ? [...previous.slice(0, -1), fn(previous.at(-1)!)] : previous))
    }
    try {
      await client.chat(
        session,
        question,
        controller.signal,
        (part) => {
          if (pending.current !== controller) return
          update((last) =>
            typeof part === 'string'
              ? { ...last, response: last.response + part }
              : { ...last, results: [...last.results, part] },
          )
        },
        recentOrder.current,
        selectedSku.current,
      )
      if (pending.current === controller) update((last) => ({ ...last, status: 'done' }))
    } catch (error) {
      let message = (error as Error).message
      if (pending.current === controller && controller.signal.aborted) {
        // A proxy may keep the upstream connection alive after fetch has been aborted.
        try {
          await client.json(
            '/assistant/web/chat/stop',
            { conversationId: session },
            { signal: AbortSignal.timeout(3000) },
          )
          message = '已停止生成'
        } catch {
          message = '已断开，未能确认服务端停止。请稍后再提问。'
        }
      }
      if (pending.current === controller)
        update((last) => ({
          ...last,
          status: 'failed',
          error: message,
        }))
    } finally {
      if (pending.current === controller) pending.current = null
    }
  }
  function clear() {
    pending.current?.abort()
    pending.current = null
    const conversationId = session
    setSession(crypto.randomUUID())
    recentOrder.current = undefined
    selectedSku.current = undefined
    setTurns([])
    return client.json('/assistant/web/chat/clear', { conversationId })
  }
  return {
    session,
    turns,
    busy,
    ask,
    clear,
    rememberOrder: (orderNo: string) => {
      recentOrder.current = orderNo
    },
    recordPurchase: (orderNo: string) => {
      setTurns((previous) => {
        const last = previous.at(-1)
        if (!last) return previous
        return [...previous.slice(0, -1), { ...last, receipts: [...last.receipts, orderNo] }]
      })
    },
    selectItem: (sku?: string) => {
      selectedSku.current = sku
    },
    stop: () => pending.current?.abort(),
  }
}
