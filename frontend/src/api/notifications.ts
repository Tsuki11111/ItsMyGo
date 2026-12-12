import { get, getSilent, post } from './http'
import type { NotificationListView } from './types'

/**
 * 最近通知 + 未读数。
 * `silent` 为真时失败不弹提示 —— 催办条每 10 秒轮询用；
 * 铃铛点开时主动拉的列表不带 silent，失败要让用户知道。
 */
export function fetchNotifications(
  limit = 20,
  silent = false,
): Promise<NotificationListView> {
  const params = { limit }
  return silent
    ? getSilent<NotificationListView>('/notifications', params, 15000)
    : get<NotificationListView>('/notifications', params, 15000)
}

/** 未读数（铃铛每 30 秒轮询用，轻量；失败静默，由下一轮自动恢复） */
export function fetchNotificationUnreadCount(): Promise<number> {
  return getSilent<number>('/notifications/unread-count', undefined, 10000)
}

export function markNotificationRead(id: number): Promise<number> {
  return post<number>(`/notifications/${id}/read`)
}

export function markAllNotificationsRead(): Promise<number> {
  return post<number>('/notifications/read-all')
}
