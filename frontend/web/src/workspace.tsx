import { createContext, useContext, useEffect, useRef, useState } from 'react'
import type { Client } from './api'
import type { OrderDetail, PurchaseDraft } from './domain'

export type Destination = 'assistant' | 'inventory' | 'orders'
export type Filters = Record<string, string>
export type Workspace = {
  client: Client
  revision: number
  go: (page: Destination, filters?: Filters) => void
  buy: (draft: PurchaseDraft) => void
  inspect: (sku: string) => void
  openOrder: (id: string) => void
  changed: (orderNo: string) => void
  update: (order: OrderDetail) => void
  latest: Record<string, OrderDetail>
  notify: (text: string) => void
}
export const WorkspaceContext = createContext<Workspace | null>(null)
export const useWorkspace = () => useContext(WorkspaceContext)!

export function useListFilters(initial: Filters) {
  const [fields, setFields] = useState(initial)
  const [filters, setFilters] = useState(initial)
  const [page, setPage] = useState(1)
  const pending = useRef<number | undefined>(undefined)
  useEffect(() => () => clearTimeout(pending.current), [])

  function change(values: Filters, typing = false) {
    clearTimeout(pending.current)
    setFields(values)
    const apply = () => {
      setFilters(values)
      setPage(1)
    }
    if (typing) pending.current = window.setTimeout(apply, 250)
    else apply()
  }

  return {
    fields,
    filters,
    page,
    setPage,
    select: (key: string, value: string) => change({ ...fields, [key]: value }),
    search: (key: string, value: string) => change({ ...fields, [key]: value }, true),
    clear: () => change({}),
  }
}

export function useData<T>(path: string | null) {
  const { client, revision } = useWorkspace()
  const [retry, setRetry] = useState(0)
  const [state, setState] = useState<{ key: string; data?: T; error?: string }>({ key: '' })
  const key = path + '#' + revision + '#' + retry
  useEffect(() => {
    if (!path) return
    const controller = new AbortController()
    client
      .json<T>(path, undefined, { signal: controller.signal })
      .then((data) => setState({ key, data }))
      .catch((error) => {
        if (!controller.signal.aborted) setState({ key, error: error.message })
      })
    return () => controller.abort()
  }, [client, path, key])
  return { ...(state.key === key ? state : {}), retry: () => setRetry((i) => i + 1) }
}

export function url(path: string, filters: Filters) {
  const params = new URLSearchParams(Object.entries(filters).filter(([, value]) => value !== ''))
  return path + '?' + params
}
