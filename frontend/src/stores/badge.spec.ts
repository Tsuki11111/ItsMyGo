import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { fetchBadges } from '@/api/badge'
import { fetchChatUnread } from '@/api/chat'
import { setStoredUser, setToken } from '@/api/http'
import { useBadgeStore } from './badge'
import { useChatStore } from './chat'

vi.mock('@/api/badge', () => ({ fetchBadges: vi.fn() }))
vi.mock('@/api/chat', () => ({
  fetchChatUnread: vi.fn(),
  createChatStreamTicket: vi.fn(),
}))
vi.mock('@/api/coupon', () => ({ fetchCouponCenter: vi.fn() }))
vi.mock('@/api/cart', () => ({ fetchCartCount: vi.fn() }))

// jsdom 环境的 localStorage 在 Node 25 下会被实验性实现遮蔽，用内存实现替代。
const memory = new Map<string, string>()
Object.defineProperty(window, 'localStorage', {
  configurable: true,
  value: {
    getItem: (key: string) => memory.get(key) ?? null,
    setItem: (key: string, value: string) => void memory.set(key, value),
    removeItem: (key: string) => void memory.delete(key),
    clear: () => memory.clear(),
  },
})

describe('badge polling', () => {
  beforeEach(() => {
    memory.clear()
    setActivePinia(createPinia())
    // 角标轮询只对登录用户生效
    setToken('jwt-token')
    setStoredUser({ userId: 1, username: 'customer', nickname: '', role: 'CUSTOMER' })
    vi.useFakeTimers()
    vi.mocked(fetchBadges).mockResolvedValue({
      cartCount: 1,
      chat: { customerUnread: 2, merchantUnread: 0 },
      claimableCoupons: 3,
    })
    vi.mocked(fetchChatUnread).mockResolvedValue({ customerUnread: 7, merchantUnread: 0 })
  })

  afterEach(() => {
    useBadgeStore().stopPolling()
    vi.useRealTimers()
    vi.clearAllMocks()
  })

  it('polls the lightweight chat unread every 10s', async () => {
    const badge = useBadgeStore()
    const chat = useChatStore()
    badge.startPolling()

    await vi.advanceTimersByTimeAsync(10_000)

    expect(fetchChatUnread).toHaveBeenCalledTimes(1)
    expect(chat.customerUnread).toBe(7)
  })

  it('refreshes all badges at once when the page becomes visible again', async () => {
    const badge = useBadgeStore()
    badge.startPolling()

    // 不等 10s / 30s 定时器，回到前台立刻补一轮
    document.dispatchEvent(new Event('visibilitychange'))
    await vi.advanceTimersByTimeAsync(0)

    expect(fetchBadges).toHaveBeenCalledTimes(1)
    expect(badge.cartCount).toBe(1)
    expect(badge.claimableCoupons).toBe(3)
    expect(useChatStore().customerUnread).toBe(7)
  })
})
