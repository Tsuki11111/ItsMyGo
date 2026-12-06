import { get } from './http'
import type { BadgeView } from './types'

/**
 * 顶栏角标聚合：一次请求拿齐购物车 / 消息未读 / 可领券计数。
 * 登录后由 badge store 每 30 秒轮询；明细页仍走各自模块的接口。
 */
export function fetchBadges(): Promise<BadgeView> {
  return get<BadgeView>('/badges')
}
