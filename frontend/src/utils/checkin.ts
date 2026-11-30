/** 签到页纯函数：能量规则与月历布局，方便单测 */

/** 工作日 10 能量、周末 20 能量（与后端 CheckinServiceImpl 保持一致） */
export function energyFor(date: Date): number {
  const day = date.getDay()
  return day === 0 || day === 6 ? 20 : 10
}

/**
 * 生成月历格子：周一开头，月初补空格，天数按 1..daysInMonth。
 * month 从 1 开始（和接口返回的 yyyy-MM 一致）。
 */
export function buildCalendar(year: number, month: number): (number | null)[] {
  const first = new Date(year, month - 1, 1)
  const daysInMonth = new Date(year, month, 0).getDate()
  // getDay(): 0=周日；转成周一开头后周日排最后
  const leading = (first.getDay() + 6) % 7
  const cells: (number | null)[] = Array.from({ length: leading }, () => null)
  for (let day = 1; day <= daysInMonth; day++) {
    cells.push(day)
  }
  return cells
}

/** 当月全勤能拿到的总能量，用来算进度条 */
export function monthEnergyTotal(year: number, month: number): number {
  const daysInMonth = new Date(year, month, 0).getDate()
  let total = 0
  for (let day = 1; day <= daysInMonth; day++) {
    total += energyFor(new Date(year, month - 1, day))
  }
  return total
}
