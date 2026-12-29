import { useState, type ReactNode } from 'react'
import { Renderer } from '@openuidev/react-lang'
import { OctagonX, Sparkles } from 'lucide-react'
import { Button } from '../components/ui/button'
import { Notice, Pager } from '../components/shared'
import { inventory, orders } from '../api'
import { Chart, Distribution } from '../inventory/Charts'
import { Items } from '../inventory/Stock'
import { Metrics } from '../inventory/Inventory'
import { Suggestions } from '../inventory/Replenishment'
import { OrderCard } from '../purchase/OrderDetail'
import { OrderList } from '../purchase/Orders'
import { amount, draftLine, money, validQty, type Item, type Page, type Result } from '../domain'
import { useData, useWorkspace, url, type Filters } from '../workspace'
import { library, ViewContext, type Widget } from './library'
import type { Turn } from './useConversation'

function PagedResult<T>({
  initial,
  path,
  filters,
  children,
}: {
  initial: Page<T>
  path: string
  filters: Filters
  children: (data: Page<T>) => ReactNode
}) {
  const [page, setPage] = useState(initial.page)
  const { go } = useWorkspace()
  const first = page === initial.page
  const query = useData<Page<T>>(
    first ? null : url(path, { ...filters, page: String(page), size: String(initial.size) }),
  )
  const data = first ? initial : query.data
  if (!data) return <Notice error={query.error} retry={query.retry} />
  return (
    <div className="response-page">
      {children(data)}
      {(data.total > data.size || page > 1) && (
        <Pager page={page} total={data.total} size={data.size} change={setPage} />
      )}
      <Button size="sm" variant="link" onClick={() => go(path === orders ? 'orders' : 'inventory', filters)}>
        {path === orders ? '在采购订单中筛选' : '在库存管理中筛选'}
      </Button>
    </div>
  )
}

function criteriaOf(result: Result) {
  const filters: Filters = {}
  for (const [key, value] of Object.entries(result.filter ?? {})) {
    if (value != null) filters[key] = String(value)
  }
  return filters
}

function Preview({ item, quantity }: { item: Item; quantity?: number }) {
  const { buy } = useWorkspace()
  const qty = quantity
  if (qty === undefined || !validQty(qty)) return <p>请重新指定有效的采购数量。</p>
  return (
    <div className="widget">
      <h3>
        {item.name}
        <small>{item.supplier}</small>
      </h3>
      <div className="preview">
        <span>
          {money(item.unitPriceCents)} × {qty} 件
        </span>
        <strong>{money(amount(item, qty))}</strong>
        <Button onClick={() => buy([draftLine(item, qty)])}>核对采购单</Button>
      </div>
    </div>
  )
}

function resultView(name: Widget, data: Result, qty?: number): ReactNode {
  const filters = criteriaOf(data)
  switch (data.kind) {
    case 'overview':
      if (name === 'MetricCard') return <Metrics data={data.value} criteria={filters} />
      if (name === 'PieChart') return <Distribution data={data.value} criteria={filters} />
      break
    case 'items':
      if (name === 'BarChart' || name === 'InventoryList' || name === 'DataTable') {
        return (
          <>
            {filters.status === 'ALERT' && (
              <p className="meta">库存预警（含缺货） · 共 {data.value.total} 种</p>
            )}
            <PagedResult path={inventory + '/products'} initial={data.value} filters={filters}>
              {(page) =>
                name === 'BarChart' ? <Chart data={page} /> : <Items rows={page.records} compact />
              }
            </PagedResult>
          </>
        )
      }
      break
    case 'item':
      if (name === 'PurchaseForm') return <Preview item={data.value} quantity={qty} />
      if (name === 'InventoryList') return <Items rows={[data.value]} compact />
      break
    case 'plan':
      if (name === 'ReplenishmentPlan') return <Suggestions plan={data.value} />
      break
    case 'orders':
      if (name === 'DataTable')
        return (
          <PagedResult initial={data.value} path={orders} filters={filters}>
            {(page) => <OrderList rows={page.records} snapshot />}
          </PagedResult>
        )
      break
    case 'order':
      if (name === 'PurchaseOrderCard') return <OrderCard data={data.value} compact />
  }
  return null
}

export default function Answer({ turn }: { turn: Turn }) {
  const { latest, openOrder } = useWorkspace()
  const [invalid, setInvalid] = useState(false)
  const streaming = turn.status === 'streaming'
  const start = turn.response.search(/root\s*=\s*/)
  const program = start < 0 ? '' : turn.response.slice(start).replace(/\x60{3}\s*$/, '')
  const fallback = invalid || (!streaming && !program)
  const views: Record<Result['kind'], Widget> = {
    item: 'InventoryList',
    items: 'InventoryList',
    overview: 'MetricCard',
    plan: 'ReplenishmentPlan',
    orders: 'DataTable',
    order: 'PurchaseOrderCard',
  }
  return (
    <article className="turn">
      <div className="question">{turn.question}</div>
      <div className="answer">
        <div className="assistant-tag">
          <Sparkles size={16} />
          采序助手
        </div>
        {streaming && !program && (
          <div className="thinking" role="status">
            {start < 0 && turn.response && !turn.response.includes('root') ? turn.response : '正在查询…'}
          </div>
        )}
        <div inert={turn.status !== 'done' || fallback} className="rendered">
          {program && !invalid && (
            <ViewContext.Provider
              value={{
                results: turn.results,
                render: resultView,
                missing: streaming ? undefined : () => setInvalid(true),
              }}
            >
              <Renderer
                library={library}
                response={program}
                isStreaming={streaming}
                publishObservability={false}
                onError={(errors) => {
                  if (!streaming && errors.some((e) => e.severity !== 'warning')) setInvalid(true)
                }}
              />
            </ViewContext.Provider>
          )}
          {fallback && (
            <>
              {turn.response && !invalid ? (
                <p>{turn.response}</p>
              ) : (
                !turn.error && <p>未能生成完整界面，请在库存或采购单页核对。</p>
              )}
              {turn.results.map((result) => (
                <div key={result.ref}>{resultView(views[result.kind], result)}</div>
              ))}
            </>
          )}
        </div>
        {(fallback || turn.error) && (
          <div className="recovery">
            {turn.recentOrder && (
              <button onClick={() => openOrder(turn.recentOrder!)}>查看最近操作的采购单</button>
            )}
            <a href="#inventory">查看库存</a>
            <a href="#orders">查看采购单</a>
          </div>
        )}
        {turn.error && (
          <p role="alert" className="notice">
            <OctagonX size={16} />
            {turn.error}
          </p>
        )}
        {turn.receipts.map((id) => (
          <div className="receipt" key={id}>
            <strong>系统回执 · 采购单已创建</strong>
            {latest[id] ? (
              <OrderCard data={latest[id]} compact />
            ) : (
              <Button variant="link" onClick={() => openOrder(id)}>
                查看单据 {id}
              </Button>
            )}
          </div>
        ))}
      </div>
    </article>
  )
}
