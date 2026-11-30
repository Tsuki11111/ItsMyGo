import { describe, expect, it } from 'vitest'
import { buildCalendar, energyFor, monthEnergyTotal } from './checkin'

describe('energyFor', () => {
  it('工作日 10 能量', () => {
    // 2026-11-30 是周一
    expect(energyFor(new Date(2026, 10, 30))).toBe(10)
    expect(energyFor(new Date(2026, 11, 4))).toBe(10)
  })

  it('周末 20 能量', () => {
    // 2026-12-05 周六，2026-12-06 周日
    expect(energyFor(new Date(2026, 11, 5))).toBe(20)
    expect(energyFor(new Date(2026, 11, 6))).toBe(20)
  })
})

describe('buildCalendar', () => {
  it('周一开头，月初补空位', () => {
    // 2026-12-01 是周二，前面补 1 个空位
    const cells = buildCalendar(2026, 12)
    expect(cells[0]).toBeNull()
    expect(cells[1]).toBe(1)
    expect(cells.length).toBe(1 + 31)
  })

  it('月初正好是周一时不补空位', () => {
    // 2026-06-01 是周一
    const cells = buildCalendar(2026, 6)
    expect(cells[0]).toBe(1)
    expect(cells.length).toBe(30)
  })
})

describe('monthEnergyTotal', () => {
  it('整月能量 = 工作日×10 + 周末×20', () => {
    // 2026-12：23 个工作日、8 个周末日
    expect(monthEnergyTotal(2026, 12)).toBe(23 * 10 + 8 * 20)
  })
})
