/** 优惠券展示工具：满减券按金额展示，折扣券按「几折」展示 */

export interface CouponTermsLike {
  discountType?: 'AMOUNT' | 'RATE' | null
  discountAmount?: number | null
  discountRate?: number | null
  thresholdAmount?: number | null
}

export function isRateCoupon(coupon: CouponTermsLike): boolean {
  return coupon.discountType === 'RATE' && coupon.discountRate != null
}

/** 0.70 → '7'，0.85 → '8.5'（模板里再补一个「折」字） */
export function couponRateText(coupon: CouponTermsLike): string {
  const rate = coupon.discountRate ?? 1
  return String(Math.round(rate * 1000) / 100)
}

/** 门槛文案：满 ¥100 可用 / 无门槛 */
export function couponThresholdText(threshold?: number | null): string {
  return threshold && threshold > 0 ? `满 ¥${threshold.toFixed(2)} 可用` : '无门槛'
}

/** 券规则一句话：满 ¥100 减 ¥10 / 满 ¥100 打 7 折 / 无门槛减 ¥10 */
export function couponRuleText(coupon: CouponTermsLike): string {
  const threshold = coupon.thresholdAmount ?? 0
  const prefix = threshold > 0 ? `满 ¥${threshold.toFixed(2)}` : '无门槛'
  if (isRateCoupon(coupon)) {
    return `${prefix}打 ${couponRateText(coupon)} 折`
  }
  return `${prefix}减 ¥${(coupon.discountAmount ?? 0).toFixed(2)}`
}

/** 结算页每个店铺分组的选券状态。couponId 允许 undefined：el-select 清空时写的就是 undefined */
export interface CouponGroupLike {
  merchantId: number
  couponId?: number | null
}

export interface CouponSelectionPayload {
  merchantId: number
  userCouponId: number
}

/**
 * 下单提交用的券参数：只带**真正选中**的券。
 *
 * ⚠️ 不能只判断 `!== null` —— Element Plus 的 clearable select 清空时把值写成
 * `undefined`（value-on-clear 默认值），`!== null` 会放它过去，JSON 序列化又把
 * undefined 字段丢掉，后端 `@NotNull` 就会报「优惠券不能为空」。
 * 用户「选了券再清空」就会踩到，所以这里用 `!= null` 同时挡掉 null 和 undefined。
 */
export function buildCouponSelections(groups: CouponGroupLike[]): CouponSelectionPayload[] {
  return groups
    .filter((group) => group.couponId != null)
    .map((group) => ({ merchantId: group.merchantId, userCouponId: group.couponId as number }))
}
