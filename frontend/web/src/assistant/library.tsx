import { createContext, useContext, useEffect, type ReactNode } from 'react'
import { defineComponent } from '@openuidev/react-lang'
import { openuiChatLibrary, openuiLibrary } from '@openuidev/react-ui/genui-lib'
import { z } from 'zod'
import { chartNames, chartTypes, type ChartName } from './chartData'

const widgets = {
  MetricCard: '库存概况指标。使用 overview 引用',
  InventoryList: '可选品的库存列表或商品详情。使用 items 或 item 引用',
  DataTable: '可翻页、下钻的商品或采购单表格。使用 items 或 orders 引用',
  ReplenishmentPlan: '按供应商分组、可调整的补货建议。使用 plan 引用',
  PurchaseOrderCard: '采购单详情。使用 order 引用',
} as const
export type Widget = keyof typeof widgets | ChartName | 'PurchaseForm'
export type WidgetOptions = { quantity?: number; fields?: string[] }
type View = {
  render: (name: Widget, source: string, options: WidgetOptions) => ReactNode
  missing?: () => void
}
export const ViewContext = createContext<View | null>(null)

function Bound({ name, source, ...options }: WidgetOptions & { name: Widget; source: string }) {
  const view = useContext(ViewContext)!
  const content = view.render(name, source, options)
  const missing = content == null ? view.missing : undefined
  useEffect(() => {
    missing?.()
  }, [missing])
  return content
}

// OpenUI uses the schema object identity to resolve each component reference.
const source = { source: z.string() }
const business = (Object.keys(widgets) as (keyof typeof widgets)[]).map((name) =>
  defineComponent({
    name,
    description: widgets[name],
    props: z.object(source),
    component: ({ props }) => <Bound name={name} {...props} />,
  }),
)
const form = defineComponent({
  name: 'PurchaseForm',
  description: '指定商品采购预览。仅用 item 引用，quantity 是用户指定的件数。',
  props: z.object({ ...source, quantity: z.number().int().positive() }),
  component: ({ props }) => <Bound name="PurchaseForm" {...props} />,
})

// The official chart renderers receive trusted rows instead of model-transcribed numbers.
const charts = chartNames.map((name) =>
  defineComponent({
    name,
    description: chartTypes[name] + '。传本轮数据引用和可选的中文指标名数组',
    props: z.object({ ...source, fields: z.array(z.string()).optional() }),
    component: ({ props }) => <Bound name={name} {...props} />,
  }),
)

const slots = ['Card', 'TabItem', 'AccordionItem', 'SectionItem']
export const library = openuiChatLibrary.extend({
  components: {
    add: [
      { component: openuiLibrary.components.Stack, slots },
      { component: openuiLibrary.components.Modal, slots: ['Card'] },
      ...[...business, form].map((component) => ({ component, slots })),
    ],
    override: charts,
  },
})
