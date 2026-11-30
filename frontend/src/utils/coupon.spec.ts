import { describe, expect, it } from 'vitest'
import {
  buildCouponSelections,
  couponRateText,
  couponRuleText,
  couponThresholdText,
  isRateCoupon,
} from './coupon'

describe('coupon utils', () => {
  it('满减券按金额展示', () => {
    const coupon = { discountType: 'AMOUNT' as const, discountAmount: 10, thresholdAmount: 100 }
    expect(isRateCoupon(coupon)).toBe(false)
    expect(couponRuleText(coupon)).toBe('满 ¥100.00减 ¥10.00')
  })

  it('折扣券按几折展示', () => {
    const coupon = { discountType: 'RATE' as const, discountRate: 0.7 }
    expect(isRateCoupon(coupon)).toBe(true)
    expect(couponRateText(coupon)).toBe('7')
    expect(couponRuleText(coupon)).toBe('无门槛打 7 折')
  })

  it('带门槛的折扣券', () => {
    expect(couponRuleText({ discountType: 'RATE', discountRate: 0.85, thresholdAmount: 200 }))
      .toBe('满 ¥200.00打 8.5 折')
  })

  it('缺省类型按满减处理', () => {
    expect(couponRuleText({ discountAmount: 5 })).toBe('无门槛减 ¥5.00')
  })

  it('门槛文案', () => {
    expect(couponThresholdText(0)).toBe('无门槛')
    expect(couponThresholdText(100)).toBe('满 ¥100.00 可用')
  })
})

describe('buildCouponSelections', () => {
  it('只提交真正选中的券', () => {
    expect(buildCouponSelections([
      { merchantId: 1, couponId: 10 },
      { merchantId: 2, couponId: null },
    ])).toEqual([{ merchantId: 1, userCouponId: 10 }])
  })

  it('清空后的 undefined 不能漏进提交参数（回归：优惠券不能为空）', () => {
    expect(buildCouponSelections([
      { merchantId: 1, couponId: undefined },
      { merchantId: 2 },
      { merchantId: 3, couponId: 12 },
    ])).toEqual([{ merchantId: 3, userCouponId: 12 }])
  })

  it('全部未选券时提交空数组', () => {
    expect(buildCouponSelections([
      { merchantId: 1, couponId: null },
      { merchantId: 2, couponId: undefined },
    ])).toEqual([])
  })
})
