import { getSilent } from './http'
import type { BadgeView } from './types'

/**
 * 顶栏角标聚合：一次请求拿齐购物车 / 消息未读 / 可领券计数。
 * 登录后由 badge store 每 30 秒轮询，失败必须静默（getSilent），
 * 由下一轮自动恢复；明细页仍走各自模块的接口。
 */
export function fetchBadges(): Promise<BadgeView> {
  return getSilent<BadgeView>('/badges')
}
