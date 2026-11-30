/** 活动卡片的状态由「管理端状态 + 起止时间」共同决定 */

export type ActivityPhase = 'NOT_STARTED' | 'ONGOING' | 'ENDED'

export interface ActivityTimeLike {
  status: number
  startAt: string
  /** 结束时间；null 表示无限期 */
  endAt: string | null
}

export function activityPhase(activity: ActivityTimeLike, now: number): ActivityPhase {
  if (activity.status === 2) {
    return 'ENDED'
  }
  const startAt = new Date(activity.startAt).getTime()
  if (now < startAt) {
    return 'NOT_STARTED'
  }
  // 无限期活动没有结束时间，开始后一直进行中
  if (activity.endAt === null) {
    return 'ONGOING'
  }
  const endAt = new Date(activity.endAt).getTime()
  if (now > endAt) {
    return 'ENDED'
  }
  return 'ONGOING'
}

export function activityPhaseLabel(phase: ActivityPhase): string {
  if (phase === 'NOT_STARTED') return '未开始'
  if (phase === 'ENDED') return '已结束'
  return '进行中'
}

/** 首页轮播只放进行中的活动；顺序沿用后端返回（开始时间倒序） */
export function ongoingActivities<T extends ActivityTimeLike>(activities: T[], now: number): T[] {
  return activities.filter((activity) => activityPhase(activity, now) === 'ONGOING')
}

/** 卡片上的日期只显示到天，避免长表格换行；无限期活动显示「长期有效」 */
export function formatActivityDate(value: string | null): string {
  if (value === null) return '长期有效'
  return value.replace('T', ' ').slice(0, 10)
}
