import { inventory } from '../api'
import { Button } from '../components/ui/button'
import { Empty, Modal, Notice } from '../components/shared'
import { draftLine, money, type Item } from '../domain'
import { useData, useWorkspace } from '../workspace'

export const labels = { OUT: '已缺货', LOW: '库存不足', NORMAL: '正常' }

export function Items({ rows, compact = false }: { rows?: Item[]; compact?: boolean }) {
  const { inspect, buy } = useWorkspace()
  return (
    <div className="table-wrap">
      <table>
        <thead>
          <tr>
            <th>商品 / SKU</th>
            {!compact && (
              <>
                <th>分类</th>
                <th>供应商</th>
                <th>单价</th>
              </>
            )}
            <th>现货</th>
            <th>在途</th>
            <th>安全库存</th>
            <th>状态</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          {rows?.map((i) => (
            <tr key={i.sku}>
              <td>
                <button className="name" onClick={() => inspect(i.sku)}>
                  {i.name}
                  <small>{i.sku}</small>
                </button>
              </td>
              {!compact && (
                <>
                  <td>{i.category}</td>
                  <td>{i.supplier}</td>
                  <td>{money(i.unitPriceCents)}</td>
                </>
              )}
              <td>{i.onHand}</td>
              <td>{i.inTransit}</td>
              <td>{i.safetyQty}</td>
              <td>
                <span className={'badge ' + i.status}>{labels[i.status]}</span>
              </td>
              <td>
                <Button size="sm" variant="link" onClick={() => buy([draftLine(i)])}>
                  采购
                </Button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {rows?.length === 0 && <Empty />}
    </div>
  )
}

export function StockDetail({ sku, close }: { sku: string; close: () => void }) {
  const { data: i, error, retry } = useData<Item>(inventory + '/products/' + encodeURIComponent(sku))
  const { buy } = useWorkspace()
  return (
    <Modal title="商品详情" close={close}>
      {i ? (
        <>
          <div className="modal-body">
            <h3>
              {i.name} <small>{i.sku}</small>
            </h3>
            <dl>
              {Object.entries({
                分类: i.category,
                默认供应商: i.supplier,
                采购单价: money(i.unitPriceCents),
                现货: i.onHand,
                在途: i.inTransit,
                预计库存: i.onHand + i.inTransit,
                安全库存: i.safetyQty,
                目标库存: i.targetQty,
                建议采购: i.suggestedQty + ' 件',
              }).map(([k, v]) => (
                <div key={k}>
                  <dt>{k}</dt>
                  <dd>{v}</dd>
                </div>
              ))}
            </dl>
          </div>
          <footer>
            <Button onClick={() => buy([draftLine(i)])}>创建采购单</Button>
          </footer>
        </>
      ) : (
        <Notice error={error} retry={retry} />
      )}
    </Modal>
  )
}
