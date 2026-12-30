import { readFileSync } from 'node:fs'
import { createParser } from '@openuidev/react-lang'
import { openuiChatLibrary, openuiLibrary } from '@openuidev/react-ui/genui-lib'
import { expect, it, vi } from 'vitest'
import type { Item, OrderDetail } from '../domain'
import { chartNames, orderChart, overviewChart, purchaseChart, stockChart } from './chartData'
import { library } from './library'

it('exposes every official and procurement component to the renderer and the model', () => {
  const prompt = readFileSync('../../backend/src/main/resources/assistant/openui.txt', 'utf8')
  const official = { ...openuiLibrary.components, ...openuiChatLibrary.components }
  expect(Object.keys(official)).toHaveLength(86)
  const business = [
    'InventoryList',
    'DataTable',
    'MetricCard',
    'ReplenishmentPlan',
    'PurchaseForm',
    'PurchaseOrderCard',
  ]
  expect(Object.keys(library.components).sort()).toEqual([...Object.keys(official), ...business].sort())
  for (const name of Object.keys(library.components)) expect(prompt).toContain(name + '(')
})

it('parses the full chart catalog and business views inside official tabs', () => {
  const parser = createParser(library.toJSONSchema(), library.root)
  expect(chartNames).toHaveLength(9)
  for (const chart of chartNames) {
    const program = `root = Card([Tabs([TabItem("plot", "图表", [${chart}("r1")]), TabItem("list", "明细", [DataTable("r1")])]), FollowUpBlock([FollowUpItem("换成折线图")])])`
    const parsed = parser.parse(program)
    expect(parsed.meta.errors).toEqual([])
    expect(parsed.root).not.toBeNull()
  }
  const prompt = readFileSync('../../backend/src/main/resources/assistant/openui.txt', 'utf8')
  for (const program of prompt.split('\n').filter((line) => line.startsWith('root = '))) {
    expect(parser.parse(program).meta.errors).toEqual([])
  }
})

it('plots the ordered stock snapshot without removing zero values and drills down by SKU', () => {
  const select = vi.fn()
  const chart = stockChart(
    [
      { name: '数据线', sku: 'HDMI', onHand: 0, safetyQty: 10, inTransit: 3 },
      { name: '机械键盘', sku: 'K87', onHand: 6, safetyQty: 10, inTransit: 5 },
    ] as Item[],
    ['现货', '安全库存', '预计库存'],
    select,
  )
  expect(chart.labels).toEqual(['数据线', '机械键盘'])
  expect(chart.series).toEqual([
    { name: '现货', values: [0, 6] },
    { name: '安全库存', values: [10, 10] },
    { name: '预计库存', values: [3, 11] },
  ])
  chart.select?.(1)
  expect(select).toHaveBeenCalledWith('K87')
  const overview = overviewChart(
    { total: 50, normal: 42, low: 6, out: 2, categories: {} },
    '库存状态',
    select,
  )
  expect(overview.series[0].values).toEqual([42, 6, 2])
  overview.select?.(2)
  expect(select).toHaveBeenLastCalledWith({ status: 'OUT' })
})

it('distinguishes same-name SKUs in stock and purchase order charts', () => {
  const items = [
    { name: '键盘', sku: 'K87' },
    { name: '键盘', sku: 'K96' },
  ] as Item[]
  const order = {
    orderNo: 'PO1',
    items: items.map(({ sku, name }, index) => ({ sku, name, quantity: index + 1, subtotalCents: '100' })),
  } as OrderDetail
  const labels = ['键盘 · K87', '键盘 · K96']
  expect(stockChart(items, [], vi.fn()).labels).toEqual(labels)
  const detail = orderChart(order, '采购数量')
  expect(detail.labels).toEqual(labels)
  expect(detail.series[0].values).toEqual([1, 2])
})

it('preserves exact cents for purchase table display', () => {
  const chart = purchaseChart(
    [{ name: '华东电子', quantity: 1, cents: '9007199254740993' }],
    '采购金额',
    '供应商',
  )
  expect(chart.series[0].formatted).toEqual(['¥90,071,992,547,409.93'])
})
