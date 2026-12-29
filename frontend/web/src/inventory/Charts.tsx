import { useState } from 'react'
import { Button } from '../components/ui/button'
import { Empty } from '../components/shared'
import type { Item, Overview, Page } from '../domain'
import { useWorkspace, type Filters } from '../workspace'
import { Items } from './Stock'

const colors = ['#168674', '#6a91c8', '#df994b', '#9a83bf', '#83b8b9', '#6d788c']

export function Distribution({ data, criteria = {} }: { data: Overview; criteria?: Filters }) {
  const { go } = useWorkspace()
  if (!data.total) return <Empty />
  let percent = 0
  const categories = Object.entries(data.categories)
  const segments = categories.map(([, count], i) => {
    const from = percent
    percent += (100 * count) / data.total
    return colors[i % colors.length] + ' ' + from + '% ' + percent + '%'
  })
  return (
    <section className="widget">
      <h3>商品分类占比</h3>
      <div className="pie">
        <div className="donut" style={{ background: 'conic-gradient(' + segments.join(',') + ')' }}>
          <div>
            <strong>{data.total}</strong>种商品
          </div>
        </div>
        <div className="legend">
          {categories.map(([cat, count], i) => (
            <button key={cat} onClick={() => go('inventory', { ...criteria, category: cat })}>
              <i style={{ background: colors[i % colors.length] }} />
              {cat}
              <b>{count} 种</b>
              <span>{+((count * 100) / data.total).toFixed(1)}%</span>
            </button>
          ))}
        </div>
      </div>
    </section>
  )
}

export function Chart({ data }: { data: Page<Item> }) {
  const [table, setTable] = useState(false)
  const { inspect } = useWorkspace()
  const max = Math.max(...data.records.map((r) => Math.max(r.onHand, r.safetyQty)), 1)
  if (!data.records.length) return <Empty />
  return (
    <section className="widget">
      <h3>
        现货与安全线 <small>本页 {data.records.length} 种，单位为件</small>
        <Button size="sm" variant="outline" onClick={() => setTable(!table)}>
          {table ? '柱状图' : '切回表格'}
        </Button>
      </h3>
      {table ? (
        <Items rows={data.records} compact />
      ) : (
        <div className="bars">
          {data.records.map((r) => (
            <button key={r.sku} onClick={() => inspect(r.sku)} className={r.status}>
              <span>{r.name}</span>
              <div>
                <i style={{ width: (100 * r.onHand) / max + '%' }} />
                <em style={{ left: (100 * r.safetyQty) / max + '%' }} />
              </div>
              <b>
                {r.onHand} / {r.safetyQty}
              </b>
            </button>
          ))}
        </div>
      )}
    </section>
  )
}
