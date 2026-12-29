import { useState } from 'react'
import { ArrowUpRight, Search } from 'lucide-react'
import { inventory } from '../api'
import { Button } from '../components/ui/button'
import { Notice, Pager } from '../components/shared'
import type { Item, Overview, Page } from '../domain'
import { useData, useListFilters, useWorkspace, url, type Filters } from '../workspace'
import { Items, labels } from './Stock'
import { PlanPanel } from './Replenishment'

export function Metrics({
  data,
  filter,
  criteria = {},
}: {
  data: Overview
  filter?: (status: string) => void
  criteria?: Filters
}) {
  const { go } = useWorkspace()
  return (
    <div className="metrics">
      {[
        ['商品总数', data.total, ''],
        ['库存正常', data.normal, 'NORMAL'],
        ['库存不足', data.low, 'LOW'],
        ['已缺货', data.out, 'OUT'],
      ].map(([label, count, key]) => (
        <button
          key={key}
          className={String(key)}
          onClick={() =>
            filter
              ? filter(String(key))
              : go('inventory', key ? { ...criteria, status: String(key) } : criteria)
          }
        >
          <span>
            {label}
            <ArrowUpRight size={14} />
          </span>
          <strong>{count}</strong>
          <small>种</small>
        </button>
      ))}
    </div>
  )
}

export function Inventory({ initial }: { initial: Filters }) {
  const { fields, filters, page, setPage, search, select, clear } = useListFilters(initial)
  const [plan, setPlan] = useState(false)
  const all = useData<Overview>(inventory + '/overview')
  const scoped = Object.values(filters).some(Boolean)
  const subset = useData<Overview>(scoped ? url(inventory + '/overview', filters) : null)
  const stats = scoped ? subset : all
  const items = useData<Page<Item>>(
    plan ? null : url(inventory + '/products', { ...filters, page: String(page) }),
  )
  return (
    <div className="page">
      {stats.data ? (
        <Metrics data={stats.data} filter={(v) => select('status', v)} />
      ) : (
        <Notice error={stats.error} retry={stats.retry} />
      )}
      <div className="filters">
        <label className="search">
          <Search size={16} />
          <input
            type="search"
            placeholder="搜索商品名称或 SKU"
            aria-label="商品名称或 SKU"
            value={fields.keyword || ''}
            onChange={(e) => search('keyword', e.target.value)}
          />
        </label>
        <select
          aria-label="分类"
          value={filters.category || ''}
          onChange={(e) => select('category', e.target.value)}
        >
          <option value="">全部分类</option>
          {Object.keys(all.data?.categories || {}).map((c) => (
            <option key={c}>{c}</option>
          ))}
        </select>
        <select
          aria-label="状态"
          value={filters.status || ''}
          onChange={(e) => select('status', e.target.value)}
        >
          <option value="">全部状态</option>
          <option value="ALERT">库存预警（含缺货）</option>
          {Object.entries(labels).map(([k, v]) => (
            <option key={k} value={k}>
              {v}
            </option>
          ))}
        </select>
        <select
          aria-label="在途"
          value={filters.hasTransit || ''}
          onChange={(e) => select('hasTransit', e.target.value)}
        >
          <option value="">全部在途情况</option>
          <option value="true">有在途</option>
          <option value="false">无在途</option>
        </select>
        <select
          aria-label="补货需求"
          value={filters.needsReplenishment || ''}
          onChange={(e) => select('needsReplenishment', e.target.value)}
        >
          <option value="">全部补货需求</option>
          <option value="true">仍需补货</option>
          <option value="false">无需补货</option>
        </select>
        <Button variant="ghost" onClick={clear}>
          清空
        </Button>
        <Button onClick={() => setPlan(!plan)}>{plan ? '返回库存' : '生成补货建议'}</Button>
      </div>
      {plan ? (
        <PlanPanel filters={filters} />
      ) : (
        <section className="panel">
          <h3>
            商品库存 <small>按安全缺口排序</small>
          </h3>
          <Items rows={items.data?.records} />
          {items.data ? (
            <Pager page={page} size={items.data.size} total={items.data.total} change={setPage} />
          ) : (
            <Notice error={items.error} retry={items.retry} />
          )}
        </section>
      )}
    </div>
  )
}
