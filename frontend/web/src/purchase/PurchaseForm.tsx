import { useState } from 'react'
import { Minus, Plus, Trash2 } from 'lucide-react'
import { ApiFailure, inventory, orders } from '../api'
import { Button } from '../components/ui/button'
import { Empty, Modal, Notice } from '../components/shared'
import { amount, money, validQty, type Item, type Page, type PurchaseDraft } from '../domain'
import { useData, useWorkspace, url } from '../workspace'

export function PurchaseForm({ draft, close }: { draft: PurchaseDraft; close: () => void }) {
  const { client, changed, notify } = useWorkspace()
  const [selection, setSelection] = useState(draft)
  const skus = draft.map(({ item }) => item.sku).join(',')
  const snapshot = useData<Page<Item>>(url(inventory + '/products', { skus, size: '100' }))
  const [remark, setRemark] = useState('')
  const [status, setStatus] = useState<'editing' | 'saving' | 'unknown' | 'stale'>('editing')
  const [error, setError] = useState('')
  const [key, setKey] = useState(() => crypto.randomUUID())
  if (!snapshot.data) {
    return (
      <Modal title="确认采购" close={close}>
        <Notice error={snapshot.error} retry={snapshot.retry} />
      </Modal>
    )
  }
  const current = new Map(snapshot.data.records.map((item) => [item.sku, item]))
  const rows = selection.map(({ item, qty }) => ({ item: current.get(item.sku) ?? item, qty }))
  const updated = selection.some(({ item }) => current.get(item.sku)?.version !== item.version)
  const locked = status === 'saving' || status === 'unknown'
  const supplier = rows[0]?.item.supplier
  const ready =
    rows.length > 0 &&
    rows.every((r) => current.has(r.item.sku) && validQty(r.qty) && r.item.supplier === supplier)
  const total = ready ? rows.reduce((sum, r) => sum + amount(r.item, r.qty), 0n) : 0n
  const edit = (sku: string, qty: number) =>
    setSelection(selection.map((r) => (r.item.sku === sku ? { ...r, qty } : r)))

  function refresh() {
    setKey(crypto.randomUUID())
    setStatus('editing')
    setError('')
    snapshot.retry()
  }
  async function submit() {
    setStatus('saving')
    setError('')
    try {
      const result = await client.json<{ orderNo: string }>(
        orders,
        {
          supplier,
          remark,
          items: rows.map(({ item, qty }) => ({ sku: item.sku, quantity: qty, version: item.version })),
        },
        { key },
      )
      changed(result.orderNo)
      notify('采购单已确认，请查看最新状态')
    } catch (e) {
      if (!(e instanceof ApiFailure) || e.status >= 500) {
        setStatus('unknown')
        setError('提交结果暂未确认。请用原内容核实，或关闭后到采购单页查询，勿重复创建。')
      } else {
        setStatus(e.code === 'STATE_CONFLICT' ? 'stale' : 'editing')
        setError(e.message)
      }
    }
  }
  return (
    <Modal title="确认采购" close={close} locked={status === 'saving'}>
      <div className="modal-body">
        <h3>
          {supplier || '未选择商品'} <small>{rows.length} 种商品</small>
        </h3>
        {updated && <p className="notice">商品数据已变化，请重新核对库存、价格和采购数量。</p>}
        {!rows.length && <Empty text="请返回重新选择商品" />}
        {rows.map(({ item: i, qty }) => (
          <div key={i.sku} className="draft-line">
            <div>
              <strong>{i.name}</strong>
              {!current.has(i.sku) && <span className="OUT"> · 已停用，请移除</span>}
              {i.supplier !== supplier && <span className="OUT"> · {i.supplier}，请分开采购</span>}
              <small>
                {i.sku} · {money(i.unitPriceCents)} / 件
              </small>
              <p>
                现货 {i.onHand} · 在途 {i.inTransit} · 建议采购 {i.suggestedQty}
              </p>
            </div>
            <div className="line-right">
              <div className="stepper">
                <button
                  disabled={locked || qty <= 1}
                  onClick={() => edit(i.sku, qty - 1)}
                  aria-label="减少数量"
                >
                  <Minus size={14} />
                </button>
                <input
                  aria-label={i.name + '采购数量'}
                  type="number"
                  min={1}
                  disabled={locked}
                  value={Number.isNaN(qty) ? '' : qty}
                  onChange={(e) => edit(i.sku, e.target.valueAsNumber)}
                />
                <button disabled={locked} onClick={() => edit(i.sku, qty + 1)} aria-label="增加数量">
                  <Plus size={14} />
                </button>
                <button
                  disabled={locked}
                  onClick={() => setSelection(selection.filter((r) => r.item.sku !== i.sku))}
                  aria-label="移除商品"
                >
                  <Trash2 size={15} />
                </button>
              </div>
              <p>
                {validQty(qty)
                  ? '预计库存 ' + (i.onHand + i.inTransit + qty) + ' · ' + money(amount(i, qty))
                  : '数量须为正整数'}
              </p>
            </div>
          </div>
        ))}
        <label className="field">
          采购备注
          <input
            placeholder="选填"
            disabled={locked}
            value={remark}
            maxLength={255}
            onChange={(e) => setRemark(e.target.value)}
          />
        </label>
        {error && (
          <p role="alert" className="notice">
            {error}
          </p>
        )}
      </div>
      <footer>
        <div className="total">
          合计 <b>{ready ? money(total) : '—'}</b>
        </div>
        <Button variant="outline" disabled={status === 'saving'} onClick={close}>
          {status === 'unknown' ? '关闭' : '取消'}
        </Button>
        {status === 'stale' ? (
          <Button onClick={refresh}>刷新商品</Button>
        ) : (
          <Button disabled={!ready || status === 'saving'} onClick={submit}>
            {status === 'unknown' ? '核实原提交' : status === 'saving' ? '处理中…' : '确认采购'}
          </Button>
        )}
      </footer>
    </Modal>
  )
}
