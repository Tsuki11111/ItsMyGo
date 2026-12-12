import { get, getSilent, post } from './http'
import type { CouponView, PageResponse, UserCouponView } from './types'

/**
 * 领券中心：匿名可看；登录时 claimed 标记有效。
 * `silent` 为真时失败不弹提示 —— 顶栏可领券角标轮询用，由下一轮自动恢复。
 */
export function fetchCouponCenter(silent = false): Promise<CouponView[]> {
  return silent ? getSilent<CouponView[]>('/coupons') : get<CouponView[]>('/coupons')
}

export function claimCoupon(couponId: number): Promise<void> {
  return post<void>(`/coupons/${couponId}/claim`)
}

export function fetchMyCoupons(
  page = 1,
  size = 10,
  status?: string,
): Promise<PageResponse<UserCouponView>> {
  return get<PageResponse<UserCouponView>>('/coupons/mine', { page, size, status })
}

/** 结算页预校验：按商品总额筛可用券；传 merchantId 时额外包含该店店铺券 */
export function fetchAvailableCoupons(
  amount: number,
  merchantId?: number,
): Promise<UserCouponView[]> {
  return get<UserCouponView[]>('/coupons/mine/available', { amount, merchantId })
}
