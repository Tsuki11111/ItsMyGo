import { get, post } from './http'
import type { CheckinOverviewView } from './types'

/** 本月签到总览：已签日期、能量与宝箱状态，需要登录 */
export function fetchCheckinOverview(): Promise<CheckinOverviewView> {
  return get<CheckinOverviewView>('/checkin')
}

/** 今天签到一次；重复签到后端返回 400 */
export function signInToday(): Promise<CheckinOverviewView> {
  return post<CheckinOverviewView>('/checkin/sign')
}

/** 开启宝箱；能量不够或本月已领后端返回 400 */
export function openCheckinChest(chestId: number): Promise<CheckinOverviewView> {
  return post<CheckinOverviewView>(`/checkin/chests/${chestId}/open`)
}
