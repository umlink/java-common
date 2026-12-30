import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@openuidev/react-ui/Table'
import { inventory } from '../api'
import { Button } from '../components/ui/button'
import { Empty, Modal, Notice } from '../components/shared'
import { draftLine, money, type Item } from '../domain'
import { useData, useWorkspace } from '../workspace'

export const labels = { OUT: '已缺货', LOW: '库存不足', NORMAL: '正常' }

type ItemsProps = {
  rows?: Item[]
  compact?: boolean
  metrics?: { name: string; values: number[] }[]
}

export function Items({ rows, compact = false, metrics = [] }: ItemsProps) {
  const { inspect, buy } = useWorkspace()
  const extra = metrics.filter((s) => !['现货', '在途', '安全库存'].includes(s.name))
  return (
    <>
      <Table containerClassName="table-wrap">
        <TableHeader>
          <TableRow>
            <TableHead>商品 / SKU</TableHead>
            {!compact && (
              <>
                <TableHead>分类</TableHead>
                <TableHead>供应商</TableHead>
                <TableHead>单价</TableHead>
              </>
            )}
            <TableHead>现货</TableHead>
            <TableHead>在途</TableHead>
            <TableHead>安全库存</TableHead>
            {extra.map((s) => (
              <TableHead key={s.name}>{s.name}</TableHead>
            ))}
            <TableHead>状态</TableHead>
            <TableHead>操作</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {rows?.map((i, index) => (
            <TableRow key={i.sku}>
              <TableCell>
                <button className="name" onClick={() => inspect(i.sku)}>
                  {i.name}
                  <small>{i.sku}</small>
                </button>
              </TableCell>
              {!compact && (
                <>
                  <TableCell>{i.category}</TableCell>
                  <TableCell>{i.supplier}</TableCell>
                  <TableCell>{money(i.unitPriceCents)}</TableCell>
                </>
              )}
              <TableCell>{i.onHand}</TableCell>
              <TableCell>{i.inTransit}</TableCell>
              <TableCell>{i.safetyQty}</TableCell>
              {extra.map((s) => (
                <TableCell key={s.name}>{s.values[index]}</TableCell>
              ))}
              <TableCell>
                <span className={'badge ' + i.status}>{labels[i.status]}</span>
              </TableCell>
              <TableCell>
                <Button size="sm" variant="link" onClick={() => buy([draftLine(i)])}>
                  采购
                </Button>
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {rows?.length === 0 && <Empty />}
    </>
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
