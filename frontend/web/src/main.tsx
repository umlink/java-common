import { useCallback, useEffect, useMemo, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { Boxes, ClipboardList, Layers3, LogOut, MessageSquareText, Plus, UserRound } from 'lucide-react'
import { api, type Client } from './api'
import { WorkspaceContext, type Destination, type Filters } from './workspace'
import { Assistant } from './assistant/Assistant'
import { useConversation } from './assistant/useConversation'
import { Inventory } from './inventory/Inventory'
import { StockDetail } from './inventory/Stock'
import { OrderModal } from './purchase/OrderDetail'
import { Orders } from './purchase/Orders'
import { PurchaseForm } from './purchase/PurchaseForm'
import { Button } from './components/ui/button'
import type { OrderDetail, PurchaseDraft } from './domain'
import './styles.css'

const pages = {
  assistant: { label: '采购助手', icon: MessageSquareText },
  inventory: { label: '库存管理', icon: Boxes },
  orders: { label: '采购订单', icon: ClipboardList },
}
type Dialog =
  { type: 'buy'; draft: PurchaseDraft } | { type: 'item'; sku: string } | { type: 'order'; id: string }

function Brand() {
  return (
    <div className="brand">
      <span>
        <Layers3 size={23} />
      </span>
      采序 <small>采购工作台</small>
    </div>
  )
}

function route() {
  const hash = location.hash.slice(1)
  return Object.hasOwn(pages, hash) ? (hash as Destination) : 'assistant'
}

function Workbench({ client, signOut }: { client: Client; signOut: () => void }) {
  const [page, setPage] = useState<Destination>(route)
  const [filters, setFilters] = useState<Filters>({})
  const [revision, setRevision] = useState(0)
  const [latest, setLatest] = useState<Record<string, OrderDetail>>({})
  const [dialog, setDialog] = useState<Dialog>()
  const [notice, notify] = useState('')
  const chat = useConversation(client)
  useEffect(() => {
    const navigate = () => setPage(route())
    window.addEventListener('hashchange', navigate)
    return () => window.removeEventListener('hashchange', navigate)
  }, [])
  useEffect(() => {
    if (notice) {
      const t = setTimeout(() => notify(''), 4500)
      return () => clearTimeout(t)
    }
  }, [notice])
  function go(next: Destination, criteria: Filters = {}) {
    setFilters(criteria)
    setPage(next)
    location.hash = next
  }
  function openOrder(id: string) {
    chat.rememberOrder(id)
    setDialog({ type: 'order', id })
  }
  const update = useCallback((order: OrderDetail) => {
    setLatest((old) => ({ ...old, [order.orderNo]: order }))
  }, [])
  function changed(orderNo: string) {
    if (page === 'assistant' && dialog?.type === 'buy') chat.recordPurchase(orderNo)
    setRevision((r) => r + 1)
    openOrder(orderNo)
  }
  const close = () => setDialog(undefined)
  const clearChat = () => chat.clear().catch(() => notify('已打开新会话，旧会话未能立即清除'))
  return (
    <WorkspaceContext.Provider
      value={{
        client,
        revision,
        go,
        openOrder,
        changed,
        latest,
        update,
        notify,
        inspect: (sku) => {
          chat.selectItem(sku)
          setDialog({ type: 'item', sku })
        },
        buy: (draft) => {
          chat.selectItem(draft.length === 1 ? draft[0].item.sku : undefined)
          setDialog({ type: 'buy', draft })
        },
      }}
    >
      <div className="workbench">
        <aside>
          <Brand />
          <Button
            className="new"
            variant="outline"
            onClick={() => {
              go('assistant')
              void clearChat()
            }}
          >
            <Plus />
            新对话
          </Button>
          <nav>
            {(Object.keys(pages) as Destination[]).map((id) => {
              const { label, icon: Icon } = pages[id]
              return (
                <a
                  key={id}
                  aria-current={page === id ? 'page' : undefined}
                  href={'#' + id}
                  onClick={() => setFilters({})}
                >
                  <Icon size={18} />
                  {label}
                </a>
              )
            })}
          </nav>
          <div className="account">
            <span>
              <UserRound size={17} />
            </span>
            <strong>采购员</strong>
            <Button size="icon-sm" variant="ghost" aria-label="退出工作台" onClick={signOut}>
              <LogOut />
            </Button>
          </div>
        </aside>
        <main>
          <header>
            <h2>{pages[page].label}</h2>
            <span>
              <span className="dot" />
              演示仓库
            </span>
            <button onClick={signOut} aria-label="退出工作台">
              <LogOut size={16} />
            </button>
          </header>
          {page === 'assistant' ? (
            <Assistant key={chat.session} chat={chat} clearChat={clearChat} />
          ) : page === 'inventory' ? (
            <Inventory initial={filters} />
          ) : (
            <Orders initial={filters} />
          )}
        </main>
      </div>
      {dialog?.type === 'item' && <StockDetail sku={dialog.sku} close={close} />}
      {dialog?.type === 'buy' && <PurchaseForm draft={dialog.draft} close={close} />}
      {dialog?.type === 'order' && <OrderModal id={dialog.id} close={close} />}
      {notice && (
        <div role="status" className="toast">
          {notice}
        </div>
      )}
    </WorkspaceContext.Provider>
  )
}

function App() {
  const [token, setToken] = useState('')
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  const client = useMemo(() => api(token), [token])
  if (token) return <Workbench client={client} signOut={() => setToken('')} />
  return (
    <div className="connect">
      <form
        onSubmit={async (e) => {
          e.preventDefault()
          const entry = String(new FormData(e.currentTarget).get('token'))
            .trim()
            .replace(/^Bearer\s+/i, '')
          setLoading(true)
          setError('')
          try {
            await api(entry).json('/inventory/web/overview')
            setToken(entry)
          } catch (err) {
            setError((err as Error).message)
          } finally {
            setLoading(false)
          }
        }}
      >
        <Brand />
        <h1>连接采购工作台</h1>
        <label className="field">
          演示访问令牌
          <input autoComplete="off" type="password" required name="token" placeholder="粘贴短期 JWT" />
        </label>
        {error && (
          <p role="alert" className="notice">
            {error}
          </p>
        )}
        <Button disabled={loading} type="submit">
          {loading ? '连接中…' : '进入工作台'}
        </Button>
        <small>仅在当前页面使用，刷新或退出后清除。</small>
      </form>
    </div>
  )
}
createRoot(document.getElementById('root')!).render(<App />)
