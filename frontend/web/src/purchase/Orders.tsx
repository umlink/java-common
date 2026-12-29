import { Search } from 'lucide-react'
import { orders } from '../api'
import { Button } from '../components/ui/button'
import { Empty, Notice, Pager } from '../components/shared'
import { money, type Order, type Page } from '../domain'
import { useData, useListFilters, useWorkspace, url, type Filters } from '../workspace'
import { date, states } from './OrderDetail'

export function OrderList({ rows, snapshot = false }: { rows?: Order[]; snapshot?: boolean }) {
  const { openOrder, latest } = useWorkspace()
  return (
    <div className="table-wrap">
      <table>
        <thead>
          <tr>
            <th>采购单号 / 时间</th>
            <th>供应商</th>
            <th>件数</th>
            <th>总额</th>
            <th>状态</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          {rows?.map((o) => {
            const status =
              snapshot && o.status === 'PENDING' ? (latest[o.orderNo]?.status ?? o.status) : o.status
            return (
              <tr key={o.orderNo}>
                <td>
                  <button className="name" onClick={() => openOrder(o.orderNo)}>
                    {o.orderNo}
                    <small>{date(o.createdAt)}</small>
                  </button>
                </td>
                <td>{o.supplier}</td>
                <td>{o.totalQty}</td>
                <td>{money(o.totalCents)}</td>
                <td>
                  <span className={'badge ' + status}>{states[status]}</span>
                </td>
                <td>
                  <Button variant="link" size="sm" onClick={() => openOrder(o.orderNo)}>
                    查看详情
                  </Button>
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
      {rows?.length === 0 && <Empty />}
    </div>
  )
}

export function Orders({ initial }: { initial: Filters }) {
  const { fields, filters, page, setPage, search, select, clear } = useListFilters(initial)
  const { data, error, retry } = useData<Page<Order>>(url(orders, { ...filters, page: String(page) }))
  return (
    <div className="page">
      <div className="filters">
        {Object.entries({ orderNo: '采购单号', supplier: '供应商名称', sku: '商品 SKU' }).map(([k, v]) => (
          <label key={k} className="search">
            <Search size={16} />
            <input
              type="search"
              aria-label={v}
              placeholder={v}
              value={fields[k] || ''}
              onChange={(e) => search(k, e.target.value)}
            />
          </label>
        ))}
        <select
          aria-label="采购状态"
          value={filters.status || ''}
          onChange={(e) => select('status', e.target.value)}
        >
          <option value="">全部状态</option>
          {Object.entries(states).map(([k, v]) => (
            <option key={k} value={k}>
              {v}
            </option>
          ))}
        </select>
        <Button variant="ghost" onClick={clear}>
          清空
        </Button>
      </div>
      <section className="panel">
        <h3>我的采购单</h3>
        <OrderList rows={data?.records} />
        {data ? (
          <Pager page={page} total={data.total} size={data.size} change={setPage} />
        ) : (
          <Notice error={error} retry={retry} />
        )}
      </section>
    </div>
  )
}
