import { describe, expect, it } from 'vitest'
import { activityPhase, activityPhaseLabel, formatActivityDate, ongoingActivities } from './activity'

const activity = {
  status: 1,
  startAt: '2026-12-01T10:00:00',
  endAt: '2026-12-03T10:00:00',
}

function at(value: string): number {
  return new Date(value).getTime()
}

describe('activityPhase', () => {
  it('开始前返回未开始', () => {
    expect(activityPhase(activity, at('2026-11-30T10:00:00'))).toBe('NOT_STARTED')
  })

  it('时间内返回进行中', () => {
    expect(activityPhase(activity, at('2026-12-02T10:00:00'))).toBe('ONGOING')
  })

  it('结束后返回已结束', () => {
    expect(activityPhase(activity, at('2026-12-04T10:00:00'))).toBe('ENDED')
  })

  it('管理端手动结束后即使时间未到也算已结束', () => {
    expect(activityPhase({ ...activity, status: 2 }, at('2026-12-02T10:00:00'))).toBe('ENDED')
  })

  it('没有结束时间时开始后一直进行中', () => {
    expect(activityPhase({ ...activity, endAt: null }, at('2030-01-01T00:00:00'))).toBe('ONGOING')
  })

  it('没有结束时间但未到开始时间返回未开始', () => {
    expect(activityPhase({ ...activity, endAt: null }, at('2026-11-30T10:00:00'))).toBe('NOT_STARTED')
  })

  it('没有结束时间但管理端手动结束也算已结束', () => {
    expect(activityPhase({ ...activity, endAt: null, status: 2 }, at('2026-12-02T10:00:00'))).toBe('ENDED')
  })
})

describe('activityPhaseLabel', () => {
  it('三种状态对应中文', () => {
    expect(activityPhaseLabel('NOT_STARTED')).toBe('未开始')
    expect(activityPhaseLabel('ONGOING')).toBe('进行中')
    expect(activityPhaseLabel('ENDED')).toBe('已结束')
  })
})

describe('formatActivityDate', () => {
  it('只保留日期', () => {
    expect(formatActivityDate('2026-12-01T10:00:00')).toBe('2026-12-01')
  })

  it('无限期显示长期有效', () => {
    expect(formatActivityDate(null)).toBe('长期有效')
  })
})

describe('ongoingActivities', () => {
  it('只保留进行中的活动，顺序不变', () => {
    const list = [
      { id: 1, ...activity },
      { id: 2, ...activity, startAt: '2026-12-05T10:00:00', endAt: '2026-12-06T10:00:00' },
      { id: 3, ...activity, endAt: '2026-11-29T10:00:00' },
    ]
    expect(ongoingActivities(list, at('2026-12-02T10:00:00')).map((item) => item.id)).toEqual([1])
  })

  it('管理端已结束的活动即使时间未到也不展示', () => {
    const list = [{ id: 1, ...activity, status: 2 }]
    expect(ongoingActivities(list, at('2026-12-02T10:00:00'))).toEqual([])
  })

  it('无限期活动算进行中', () => {
    const list = [{ id: 9, ...activity, endAt: null }]
    expect(ongoingActivities(list, at('2030-01-01T00:00:00')).map((item) => item.id)).toEqual([9])
  })
})
