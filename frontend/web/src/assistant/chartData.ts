import { money, type Item, type OrderDetail, type Overview, type Plan } from '../domain'

export const chartTypes = {
  LineChart: '折线图',
  AreaChart: '面积图',
  BarChart: '柱状图',
  HorizontalBarChart: '水平条形图',
  RadarChart: '雷达图',
  PieChart: '饼图',
  RadialChart: '径向图',
  SingleStackedBarChart: '单条堆叠图',
  ScatterChart: '散点图',
}
export type ChartName = keyof typeof chartTypes
export const chartNames = Object.keys(chartTypes) as ChartName[]
export const stockFields = {
  现货: (i: Item) => i.onHand,
  安全库存: (i: Item) => i.safetyQty,
  在途: (i: Item) => i.inTransit,
  预计库存: (i: Item) => i.onHand + i.inTransit,
  目标库存: (i: Item) => i.targetQty,
  安全缺口: (i: Item) => i.shortage,
  建议补货: (i: Item) => i.suggestedQty,
}
type StockField = keyof typeof stockFields

export type ChartData = {
  labels: string[]
  series: { name: string; values: number[]; formatted?: string[] }[]
  scope: string
  unit: string
  select?: (index: number) => void
}

function productLabels(rows: Pick<Item, 'name' | 'sku'>[]) {
  const names = rows.map((item) => item.name)
  return new Set(names).size === rows.length ? names : rows.map((item) => item.name + ' · ' + item.sku)
}

export function stockChart(rows: Item[], fields: string[], inspect: (sku: string) => void): ChartData {
  const selected = fields.filter((key): key is StockField => Object.hasOwn(stockFields, key))
  const keys: StockField[] = selected.length ? [...new Set(selected)] : ['现货', '安全库存']
  return {
    labels: productLabels(rows),
    series: keys.map((name) => ({ name, values: rows.map(stockFields[name]) })),
    scope: `本页 ${rows.length} 种商品`,
    unit: '件',
    select: (index) => inspect(rows[index].sku),
  }
}

export function overviewChart(
  data: Overview,
  field: string,
  drill: (filter: Record<string, string>) => void,
): ChartData {
  const status = field === '库存状态'
  const counts = status ? { 库存正常: data.normal, 库存不足: data.low, 已缺货: data.out } : data.categories
  const labels = Object.keys(counts)
  return {
    labels,
    series: [{ name: status ? '库存状态' : '商品分类', values: Object.values(counts) }],
    scope: `筛选范围共 ${data.total} 种商品`,
    unit: '种',
    select: (index) =>
      drill(status ? { status: ['NORMAL', 'LOW', 'OUT'][index] } : { category: labels[index] }),
  }
}

type PurchasePoint = { name: string; quantity: number; cents: string }

export function purchaseChart(
  rows: PurchasePoint[],
  field: string,
  scope: string,
  select?: (index: number) => void,
): ChartData {
  const amount = field === '采购金额'
  return {
    labels: rows.map((r) => r.name),
    series: [
      {
        name: amount ? '采购金额' : '采购数量',
        values: rows.map((r) => (amount ? Number(r.cents) / 100 : r.quantity)),
        formatted: amount ? rows.map((r) => money(r.cents)) : undefined,
      },
    ],
    scope,
    unit: amount ? '元' : '件',
    select,
  }
}

export function planChart(plan: Plan, field: string) {
  return purchaseChart(
    plan.groups.map((group) => ({
      name: group.supplier,
      quantity: group.items.reduce((sum, item) => sum + item.suggestedQty, 0),
      cents: group.subtotalCents,
    })),
    field,
    '建议补货 · 按供应商',
  )
}

export function orderChart(order: OrderDetail, field: string) {
  const labels = productLabels(order.items)
  return purchaseChart(
    order.items.map((row, index) => ({
      name: labels[index],
      quantity: row.quantity,
      cents: row.subtotalCents,
    })),
    field,
    '采购单 ' + order.orderNo,
  )
}
