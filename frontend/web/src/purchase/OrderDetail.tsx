import { useEffect, useState } from 'react'
import { orders } from '../api'
import { Button } from '../components/ui/button'
import { Modal, Notice } from '../components/shared'
import { money, type OrderDetail } from '../domain'
import { useData, useWorkspace } from '../workspace'

export const states = { PENDING: '待入库', RECEIVED: '已入库', CANCELLED: '已取消' }
export const date = (value: string) => new Date(value).toLocaleString('zh-CN', { hour12: false })

export function OrderCard({ data, compact = false }: { data: OrderDetail; compact?: boolean }) {
  const { openOrder, latest } = useWorkspace()
  const order = compact && data.status === 'PENDING' ? (latest[data.orderNo] ?? data) : data
  return (
    <section className={compact ? 'widget' : 'order-detail'}>
      <h3>
        {order.supplier}
        <span className={'badge ' + order.status}>{states[order.status]}</span>
      </h3>
      <p className="meta">
        {order.orderNo} · {date(order.createdAt)}
      </p>
      <div className="table-wrap">
        <table>
          <thead>
            <tr>
              <th>商品</th>
              <th>单价</th>
              <th>数量</th>
              <th>小计</th>
            </tr>
          </thead>
          <tbody>
            {order.items.map((item) => (
              <tr key={item.sku}>
                <td>
                  {item.name}
                  <small>{item.sku}</small>
                </td>
                <td>{money(item.unitPriceCents)}</td>
                <td>{item.quantity}</td>
                <td>{money(item.subtotalCents)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="order-total">
        共 {order.totalQty} 件 <strong>{money(order.totalCents)}</strong>
      </div>
      {order.remark && <p className="meta">备注 · {order.remark}</p>}
      {order.finishedAt && (
        <p className="meta">
          {states[order.status]} · {date(order.finishedAt)}
        </p>
      )}
      {compact && (
        <div className="actions">
          <Button variant="outline" onClick={() => openOrder(order.orderNo)}>
            {order.status === 'PENDING' ? '查看详情并处理' : '查看最新详情'}
          </Button>
        </div>
      )}
    </section>
  )
}

export function OrderModal({ id, close }: { id: string; close: () => void }) {
  const { client, changed, notify, update } = useWorkspace()
  const { data, error, retry } = useData<OrderDetail>(orders + '/' + id)
  const [action, setAction] = useState<'receive' | 'cancel'>()
  const [busy, setBusy] = useState(false)
  const [checking, setChecking] = useState(false)
  useEffect(() => {
    if (data) update(data)
  }, [data, update])
  const receiving = action === 'receive'
  async function execute() {
    setBusy(true)
    try {
      await client.json(orders + '/' + id + '/' + action, {})
      notify(receiving ? '已整单入库，现货已更新' : '采购已取消，在途数量已释放')
      setChecking(false)
    } catch {
      setChecking(true)
    } finally {
      changed(id)
      setAction(undefined)
      setBusy(false)
    }
  }
  return (
    <Modal
      title={action ? (receiving ? '确认整单入库' : '确认取消采购') : '采购单详情'}
      close={close}
      locked={busy}
    >
      <div className="modal-body">
        {checking && (
          <p role="status" className="notice">
            {data
              ? '已重新核实，采购单当前状态为' + states[data.status]
              : '原操作结果待核实，请先查询最新状态。'}
          </p>
        )}
        {!data ? (
          <Notice error={error} retry={retry} />
        ) : (
          <>
            <OrderCard data={data} />
            {action && (
              <div className="impact">
                {data.items.map((i) => (
                  <p key={i.sku}>
                    {i.name} · 在途 −{i.quantity} 件，{receiving ? '现货 +' + i.quantity + ' 件' : '现货不变'}
                  </p>
                ))}
              </div>
            )}
          </>
        )}
      </div>
      {data?.status === 'PENDING' && (
        <footer>
          {action ? (
            <>
              <Button variant="outline" disabled={busy} onClick={() => setAction(undefined)}>
                返回
              </Button>
              <Button disabled={busy} variant={receiving ? 'default' : 'destructive'} onClick={execute}>
                {busy ? '处理中…' : receiving ? '确认入库' : '确认取消采购'}
              </Button>
            </>
          ) : (
            <>
              <Button variant="outline" onClick={() => setAction('cancel')}>
                取消采购
              </Button>
              <Button onClick={() => setAction('receive')}>到货入库</Button>
            </>
          )}
        </footer>
      )}
    </Modal>
  )
}
