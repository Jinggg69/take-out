import assert from 'node:assert/strict'
import { test } from 'node:test'
import { orderBill } from '../src/utils/order.ts'

test('delivery bills use historical store fees if pricing is absent and honor explicit zero', () => {
  const delivery = { amount: 38, fulfillmentType: 'DELIVERY', storeSnapshot: '{"deliveryFee":"4.50"}' }
  assert.deepEqual(orderBill(delivery), { goodsAmount: 33.5, packFee: 0, deliveryFee: 4.5, amount: 38 })
  assert.equal(orderBill({ ...delivery, fulfillmentType: 'PICKUP' }).deliveryFee, 0)
  assert.equal(orderBill({ ...delivery, pricingSnapshot: '{"deliveryFee":0}' }).deliveryFee, 0)
  assert.equal(orderBill({ ...delivery, storeSnapshot: '{"deliveryFee":0}' }).deliveryFee, 0)
  assert.equal(orderBill({ ...delivery, storeSnapshot: '{bad' }).deliveryFee, 6)
})

test('pickup and dine-in bills never invent a delivery charge if the snapshot is missing', () => {
  for (const fulfillmentType of ['PICKUP', 'DINE_IN']) {
    assert.deepEqual(orderBill({ amount: 38, fulfillmentType }), {
      goodsAmount: 38, packFee: 0, deliveryFee: 0, amount: 38,
    })
  }
})

test('order bill uses the immutable pricing snapshot rather than legacy packing count and fixed delivery', () => {
  assert.deepEqual(orderBill({ amount: 57, packAmount: 3, pricingSnapshot: JSON.stringify({ goodsAmount: 45, packFee: 6, deliveryFee: 0, amount: 51 }) }), { goodsAmount: 45, packFee: 6, deliveryFee: 0, amount: 51 })
})
test('legacy orders and malformed snapshots retain the original fee breakdown', () => {
  for (const pricingSnapshot of [undefined, null, '', '{bad', 'null', '[]', '7']) {
    assert.deepEqual(orderBill({ amount: '30', packAmount: '2', pricingSnapshot }), { goodsAmount: 22, packFee: 2, deliveryFee: 6, amount: 30 })
  }
})
test('valid zero and decimal string fields survive while invalid snapshot fields use fallback', () => {
  assert.deepEqual(orderBill({ amount: 30, packAmount: 2, pricingSnapshot: JSON.stringify({ goodsAmount: '0.00', packFee: '1.50', deliveryFee: 0, amount: '1.50' }) }), { goodsAmount: 0, packFee: 1.5, deliveryFee: 0, amount: 1.5 })
  assert.deepEqual(orderBill({ amount: 30, packAmount: 2, pricingSnapshot: JSON.stringify({ goodsAmount: null, packFee: -1, deliveryFee: false, amount: 'invalid' }) }), { goodsAmount: 22, packFee: 2, deliveryFee: 6, amount: 30 })
  assert.deepEqual(orderBill({ amount: 30, packAmount: 2, pricingSnapshot: JSON.stringify({ packFee: 4, deliveryFee: 0 }) }), { goodsAmount: 26, packFee: 4, deliveryFee: 0, amount: 30 })
})
