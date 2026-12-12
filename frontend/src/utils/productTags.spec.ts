import { describe, expect, it } from 'vitest'
import { productTags } from './productTags'

/** 造一个最小可用的商品对象，只带标签用到的字段 */
function product(overrides: Partial<{ merchantId: number; hasSpecs: number; stock: number }> = {}) {
  return { merchantId: 2, hasSpecs: 0, stock: 100, ...overrides }
}

describe('productTags', () => {
  it('marks the platform self-operated store', () => {
    const tags = productTags(product({ merchantId: 1 }))
    expect(tags.map((t) => t.label)).toContain('平台自营')
  })

  it('marks multi-spec products', () => {
    const tags = productTags(product({ hasSpecs: 1 }))
    expect(tags.map((t) => t.label)).toContain('多规格')
  })

  it('shows low stock only between 1 and 9', () => {
    expect(productTags(product({ stock: 5 })).map((t) => t.label)).toContain('仅剩 5 件')
    expect(productTags(product({ stock: 10 })).map((t) => t.label)).not.toContain('仅剩 10 件')
    expect(productTags(product({ stock: 0 })).map((t) => t.label)).not.toContain('仅剩 0 件')
  })

  it('always offers the after-sale tag when there is room', () => {
    expect(productTags(product()).map((t) => t.label)).toContain('支持售后')
  })

  it('keeps at most two tags, dropping after-sale first', () => {
    const tags = productTags(product({ merchantId: 1, hasSpecs: 1, stock: 3 }))
    expect(tags.map((t) => t.label)).toEqual(['平台自营', '仅剩 3 件'])
  })

  it('sorts low stock after the platform tag', () => {
    const tags = productTags(product({ merchantId: 1, stock: 8 }))
    expect(tags.map((t) => t.label)).toEqual(['平台自营', '仅剩 8 件'])
  })
})
