import assert from 'node:assert/strict'
import { test } from 'node:test'
import * as order from '../src/utils/order.ts'
import type { OrderQuery } from '../src/api/order.ts'
import { createOrderList } from '../src/views/order/list-state.ts'

for (const [refundStatus, payStatus, label] of [
  ['REQUESTED', 1, '退款处理中'], ['PROCESSING', 3, '退款处理中'],
  ['VERIFYING', 2, '退款待核验'], ['SUCCESS', 2, '退款成功'],
  ['CLOSED', 1, '退款已关闭'], ['ABNORMAL', 4, '退款异常'],
  [null, 2, '退款待核验'], [null, 3, '退款处理中'], [null, 4, '退款异常'],
  [null, 1, ''], [null, 0, ''], ['UNKNOWN', 2, '退款待核验'],
] as const) {
  test(`refund ${refundStatus}, pay ${payStatus} is represented without assuming money returned`, () => {
    assert.equal(typeof order.orderRefundLabel, 'function')
    assert.equal(order.orderRefundLabel({ refundStatus, payStatus }), label)
  })
}
test('unknown order status does not invent a refund lifecycle', () => {
  assert.equal(order.orderStatusLabel(7), '未知状态')
})

test('refund search starts at page one, survives pagination and clears when the tab changes', async () => {
  const queries: OrderQuery[] = []
  const list = createOrderList({ getPage: async query => {
    queries.push(query)
    return { data: { code: 1, data: { records: [], total: 32 } } }
  } })
  list.state.page = 3
  list.state.refundFilter = 'ATTENTION'
  await list.search()
  await list.setPage(2)
  await list.setStatus(5)
  assert.deepEqual(queries.map(q => [q.page, q.refundFilter]), [[1, 'ATTENTION'], [2, 'ATTENTION'], [1, undefined]])
})

test('only authorized staff can recheck an unresolved simulated refund', () => {
  const row = { id: 1, number: 'A', status: 6, amount: 8, payStatus: 4, paymentChannel: 'MOCK', refundStatus: 'ABNORMAL' }
  const authorized = (action: string) => action === 'order:refund'
  assert.equal(order.canRetryMockRefund(row, authorized), true)
  assert.equal(order.canRetryMockRefund(row, () => false), false)
  for (const paymentChannel of ['WECHAT', '', undefined]) {
    assert.equal(order.canRetryMockRefund({ ...row, paymentChannel }, authorized), false)
  }
  for (const refundStatus of ['SUCCESS', 'UNKNOWN', null]) {
    assert.equal(order.canRetryMockRefund({ ...row, refundStatus }, authorized), false)
  }
  assert.equal(order.canRetryMockRefund({ ...row, externalPayAmount: 0 }, authorized), false)
})
