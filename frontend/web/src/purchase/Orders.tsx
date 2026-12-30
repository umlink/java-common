import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@openuidev/react-ui/Table'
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
    <>
      <Table containerClassName="table-wrap">
        <TableHeader>
          <TableRow>
            <TableHead>采购单号 / 时间</TableHead>
            <TableHead>供应商</TableHead>
            <TableHead>件数</TableHead>
            <TableHead>总额</TableHead>
            <TableHead>状态</TableHead>
            <TableHead>操作</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {rows?.map((o) => {
            const status =
              snapshot && o.status === 'PENDING' ? (latest[o.orderNo]?.status ?? o.status) : o.status
            return (
              <TableRow key={o.orderNo}>
                <TableCell>
                  <button className="name" onClick={() => openOrder(o.orderNo)}>
                    {o.orderNo}
                    <small>{date(o.createdAt)}</small>
                  </button>
                </TableCell>
                <TableCell>{o.supplier}</TableCell>
                <TableCell>{o.totalQty}</TableCell>
                <TableCell>{money(o.totalCents)}</TableCell>
                <TableCell>
                  <span className={'badge ' + status}>{states[status]}</span>
                </TableCell>
                <TableCell>
                  <Button variant="link" size="sm" onClick={() => openOrder(o.orderNo)}>
                    查看详情
                  </Button>
                </TableCell>
              </TableRow>
            )
          })}
        </TableBody>
      </Table>
      {rows?.length === 0 && <Empty />}
    </>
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
