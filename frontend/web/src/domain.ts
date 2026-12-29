export type Item = {
  sku: string
  name: string
  category: string
  supplier: string
  unitPriceCents: string
  onHand: number
  inTransit: number
  safetyQty: number
  targetQty: number
  version: number
  status: 'OUT' | 'LOW' | 'NORMAL'
  shortage: number
  suggestedQty: number
}
export type Overview = {
  total: number
  out: number
  low: number
  normal: number
  categories: Record<string, number>
}
export type Page<T> = { records: T[]; total: number; page: number; size: number }
export type Plan = {
  groups: { supplier: string; items: Item[]; subtotalCents: string }[]
  totalCents: string
}
export type Order = {
  orderNo: string
  supplier: string
  status: 'PENDING' | 'RECEIVED' | 'CANCELLED'
  createdAt: string
  totalCents: string
  totalQty: number
}
export type OrderDetail = Order & {
  items: { sku: string; name: string; quantity: number; unitPriceCents: string; subtotalCents: string }[]
  remark?: string
  finishedAt?: string
}
export type Result = { ref: string; filter?: Record<string, string | boolean | null> } & (
  | { kind: 'overview'; value: Overview }
  | { kind: 'items'; value: Page<Item> }
  | { kind: 'item'; value: Item }
  | { kind: 'plan'; value: Plan }
  | { kind: 'orders'; value: Page<Order> }
  | { kind: 'order'; value: OrderDetail }
)

export const validQty = (qty: number) => Number.isSafeInteger(qty) && qty > 0 && qty <= 2147483647
export const amount = (item: Item, qty: number) => BigInt(item.unitPriceCents) * BigInt(qty)
export const draftLine = (item: Item, qty = item.suggestedQty || 1) => ({ item, qty })
export type PurchaseDraft = ReturnType<typeof draftLine>[]

export function money(cents: string | bigint) {
  const value = BigInt(cents)
  return '¥' + (value / 100n).toLocaleString('zh-CN') + '.' + (value % 100n).toString().padStart(2, '0')
}
