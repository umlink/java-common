import { createContext, useContext, useEffect, type ReactNode } from 'react'
import { createLibrary, defineComponent } from '@openuidev/react-lang'
import { z } from 'zod'
import type { Result } from '../domain'

export const components = {
  MetricCard: '库存概况指标。使用 overview 引用',
  PieChart: '分类占比。使用 overview 引用',
  InventoryList: '库存列表或商品详情。使用 items 或 item 引用',
  DataTable: '分页查询表格。使用 items 或 orders 引用',
  BarChart: '按商品展示现货与安全线。使用 items 引用',
  ReplenishmentPlan: '按供应商展示补货建议。使用 plan 引用',
  PurchaseOrderCard: '采购单详情。使用 order 引用',
} as const
export type Widget = keyof typeof components | 'PurchaseForm'
type View = {
  results: Result[]
  render: (name: Widget, data: Result, qty?: number) => ReactNode
  missing?: () => void
}
export const ViewContext = createContext<View | null>(null)

function Bound({ name, source, qty }: { name: Widget; source: string; qty?: number }) {
  const view = useContext(ViewContext)!
  const data = view.results.find((item) => item.ref === source)
  const component = data ? view.render(name, data, qty) : null
  const missing = component == null ? view.missing : undefined
  useEffect(() => {
    missing?.()
  }, [missing])
  return component
}

const widgets = (Object.keys(components) as (keyof typeof components)[]).map((name) =>
  defineComponent({
    name,
    description: components[name],
    props: z.object({ source: z.string() }),
    component: ({ props }) => <Bound name={name} source={props.source} />,
  }),
)
const form = defineComponent({
  name: 'PurchaseForm',
  description: '指定商品采购预览。仅用 item 引用，quantity 是用户指定的件数。',
  props: z.object({ source: z.string(), quantity: z.number().int().positive() }),
  component: ({ props }) => <Bound name="PurchaseForm" source={props.source} qty={props.quantity} />,
})
const reply = defineComponent({
  name: 'Reply',
  description: '简短中文答复，内容组件按需放入数组。单纯澄清时数组为空。',
  props: z.object({ text: z.string(), blocks: z.array(z.union([...widgets.map((w) => w.ref), form.ref])) }),
  component: ({ props, renderNode }) => (
    <div className="reply">
      <p>{props.text}</p>
      {renderNode(props.blocks)}
    </div>
  ),
})
export const library = createLibrary({ components: [reply, ...widgets, form], root: 'Reply' })
