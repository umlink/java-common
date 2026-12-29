import { useState } from 'react'
import { ChevronRight } from 'lucide-react'
import { inventory } from '../api'
import { Button } from '../components/ui/button'
import { Empty, Notice } from '../components/shared'
import { amount, draftLine, money, validQty, type Plan } from '../domain'
import { useData, useWorkspace, url, type Filters } from '../workspace'

function SupplierPlan({ group }: { group: Plan['groups'][number] }) {
  const { buy } = useWorkspace()
  const [lines, setLines] = useState(() =>
    group.items.map((item) => ({ ...draftLine(item), selected: true })),
  )
  const selected = lines.filter((line) => line.selected)
  const valid = selected.every(({ qty }) => validQty(qty))
  const subtotal = valid ? selected.reduce((sum, { item, qty }) => sum + amount(item, qty), 0n) : 0n
  function edit(sku: string, patch: { selected?: boolean; qty?: number }) {
    setLines(lines.map((line) => (line.item.sku === sku ? { ...line, ...patch } : line)))
  }
  return (
    <div className="group-block">
      <h4>
        {group.supplier}
        <span>
          已选 {selected.length} 种 · {valid ? money(subtotal) : '请核对数量'}
        </span>
      </h4>
      <div className="table-wrap">
        <table>
          <thead>
            <tr>
              <th>商品</th>
              <th>现货 + 在途</th>
              <th>安全 / 目标</th>
              <th>建议</th>
              <th>采购数量</th>
              <th>预计库存</th>
              <th>金额</th>
            </tr>
          </thead>
          <tbody>
            {lines.map(({ item: i, qty, selected }) => (
              <tr key={i.sku}>
                <td>
                  <label className="pick-item">
                    <input
                      type="checkbox"
                      checked={selected}
                      onChange={(e) => edit(i.sku, { selected: e.target.checked })}
                    />
                    {i.name}
                  </label>
                </td>
                <td>
                  {i.onHand} + {i.inTransit}
                </td>
                <td>
                  {i.safetyQty} / {i.targetQty}
                </td>
                <td>{i.suggestedQty}</td>
                <td>
                  <input
                    type="number"
                    className="plan-qty"
                    min={1}
                    aria-label={i.name + '计划数量'}
                    disabled={!selected}
                    value={Number.isNaN(qty) ? '' : qty}
                    onChange={(e) => edit(i.sku, { qty: e.target.valueAsNumber })}
                  />
                </td>
                <td>
                  {!selected ? i.onHand + i.inTransit : validQty(qty) ? i.onHand + i.inTransit + qty : '—'}
                </td>
                <td>{selected && validQty(qty) ? money(amount(i, qty)) : '—'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="actions">
        <Button variant="outline" disabled={!valid || !selected.length} onClick={() => buy(selected)}>
          核对采购单
          <ChevronRight />
        </Button>
      </div>
    </div>
  )
}

export function Suggestions({ plan }: { plan: Plan }) {
  if (!plan.groups.length) return <Empty text="当前范围无需补货，现货或在途已覆盖安全库存" />
  return (
    <section className="widget">
      <h3>
        补货建议 <small>原建议合计 {money(plan.totalCents)}</small>
      </h3>
      <p className="meta">预计库存低于安全线，建议补至目标库存。可按供应商勾选和改量。</p>
      {plan.groups.map((group) => (
        <SupplierPlan key={group.supplier} group={group} />
      ))}
    </section>
  )
}

export function PlanPanel({ filters }: { filters: Filters }) {
  const { data, error, retry } = useData<Plan>(url(inventory + '/replenishment', filters))
  return data ? <Suggestions plan={data} /> : <Notice error={error} retry={retry} />
}
