import { useState, type ReactNode } from 'react'
import { Button } from '../components/ui/button'
import { Notice, Pager } from '../components/shared'
import { inventory, orders } from '../api'
import { Items } from '../inventory/Stock'
import { Metrics } from '../inventory/Inventory'
import { Suggestions } from '../inventory/Replenishment'
import { OrderCard } from '../purchase/OrderDetail'
import { OrderList } from '../purchase/Orders'
import { amount, draftLine, money, validQty, type Item, type Page, type Result } from '../domain'
import { useData, useWorkspace, url, type Filters, type Workspace } from '../workspace'
import { ChartPanel } from './ChartPanel'
import {
  chartTypes,
  orderChart,
  overviewChart,
  planChart,
  purchaseChart,
  stockChart,
  type ChartName,
} from './chartData'
import type { Widget, WidgetOptions } from './library'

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

export const defaultView: Record<Result['kind'], Widget> = {
  item: 'InventoryList',
  items: 'InventoryList',
  overview: 'MetricCard',
  plan: 'ReplenishmentPlan',
  orders: 'DataTable',
  order: 'PurchaseOrderCard',
}

// Only this turn's result supplies records, amounts, and identifiers.
export function resultView(
  name: Widget,
  data: Result,
  workspace: Workspace,
  { quantity, fields = [] }: WidgetOptions = {},
): ReactNode {
  const filters = criteriaOf(data)
  const chart = Object.hasOwn(chartTypes, name) ? (name as ChartName) : null
  const { go, inspect, openOrder } = workspace
  switch (data.kind) {
    case 'overview':
      if (name === 'MetricCard') return <Metrics data={data.value} criteria={filters} />
      if (chart) {
        const series = overviewChart(data.value, fields[0], (filter) =>
          go('inventory', { ...filters, ...filter }),
        )
        return <ChartPanel initial={chart} data={series} />
      }
      break
    case 'items':
      if (chart || name === 'InventoryList' || name === 'DataTable') {
        return (
          <>
            {filters.status === 'ALERT' && (
              <p className="meta">库存预警（含缺货） · 共 {data.value.total} 种</p>
            )}
            <PagedResult path={inventory + '/products'} initial={data.value} filters={filters}>
              {(page) => {
                if (!chart) return <Items rows={page.records} compact />
                const series = stockChart(page.records, fields, inspect)
                return (
                  <ChartPanel initial={chart} data={series}>
                    <Items rows={page.records} compact metrics={series.series} />
                  </ChartPanel>
                )
              }}
            </PagedResult>
          </>
        )
      }
      break
    case 'item':
      if (name === 'PurchaseForm') return <Preview item={data.value} quantity={quantity} />
      if (name === 'InventoryList' || name === 'DataTable') return <Items rows={[data.value]} compact />
      if (chart) return <ChartPanel initial={chart} data={stockChart([data.value], fields, inspect)} />
      break
    case 'plan':
      if (name === 'ReplenishmentPlan') return <Suggestions plan={data.value} />
      if (chart) return <ChartPanel initial={chart} data={planChart(data.value, fields[0])} />
      break
    case 'orders':
      if (chart || name === 'DataTable')
        return (
          <PagedResult initial={data.value} path={orders} filters={filters}>
            {(page) => {
              const list = <OrderList rows={page.records} snapshot />
              if (!chart) return list
              const points = page.records.map((o) => ({
                name: o.orderNo,
                quantity: o.totalQty,
                cents: o.totalCents,
              }))
              const series = purchaseChart(points, fields[0], `本页 ${page.records.length} 张采购单`, (i) =>
                openOrder(points[i].name),
              )
              return (
                <ChartPanel initial={chart} data={series}>
                  {list}
                </ChartPanel>
              )
            }}
          </PagedResult>
        )
      break
    case 'order':
      if (name === 'PurchaseOrderCard') return <OrderCard data={data.value} compact />
      if (chart) return <ChartPanel initial={chart} data={orderChart(data.value, fields[0])} />
  }
  return null
}
