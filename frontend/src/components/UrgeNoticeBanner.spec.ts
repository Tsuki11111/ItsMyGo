import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { setStoredUser, setToken } from '@/api/http'
import { fetchNotifications, markNotificationRead } from '@/api/notifications'
import UrgeNoticeBanner from './UrgeNoticeBanner.vue'

const { pushMock } = vi.hoisted(() => ({ pushMock: vi.fn() }))

vi.mock('vue-router', () => ({ useRouter: () => ({ push: pushMock }) }))
vi.mock('@/api/notifications', () => ({
  fetchNotifications: vi.fn(),
  markNotificationRead: vi.fn(),
}))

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

function notice(overrides: Record<string, unknown> = {}) {
  return {
    id: 5,
    type: 'URGE_SHIPMENT',
    title: '买家催发货',
    content: '订单 UG1 已支付，当前待发货。',
    link: '/merchant/orders?orderId=1',
    read: false,
    createdAt: '2026-12-06T09:59:30',
    ...overrides,
  }
}

function mountBanner() {
  return mount(UrgeNoticeBanner, {
    global: {
      stubs: {
        'el-icon': { template: '<span><slot /></span>' },
      },
    },
  })
}

describe('UrgeNoticeBanner', () => {
  beforeEach(() => {
    memory.clear()
    setActivePinia(createPinia())
    setToken('jwt-token')
    setStoredUser({
      userId: 1,
      username: 'merchant',
      nickname: '',
      role: 'MERCHANT',
      merchantStatus: 'ACTIVE',
    })
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-12-06T10:00:00'))
    vi.mocked(markNotificationRead).mockResolvedValue(1)
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.clearAllMocks()
  })

  it('只展示 60 秒内最新的一条未读催办通知', async () => {
    vi.mocked(fetchNotifications).mockResolvedValue({
      unreadCount: 3,
      items: [
        notice({ id: 5, createdAt: '2026-12-06T09:59:30' }),
        notice({ id: 4, type: 'URGE_REFUND', title: '买家催退款',
          createdAt: '2026-12-06T09:58:00' }),
        notice({ id: 3, type: 'ORDER_PAID', title: '新订单待发货',
          createdAt: '2026-12-06T09:59:50' }),
      ],
    })

    const wrapper = mountBanner()
    await flushPromises()

    expect(wrapper.find('.urge-banner').exists()).toBe(true)
    expect(wrapper.text()).toContain('买家催发货')
    expect(wrapper.text()).not.toContain('买家催退款')
    expect(wrapper.text()).not.toContain('新订单待发货')
    wrapper.unmount()
  })

  it('60 秒窗口到期后自动消失', async () => {
    vi.mocked(fetchNotifications).mockResolvedValue({
      unreadCount: 1,
      items: [notice({ createdAt: '2026-12-06T09:59:30' })],
    })

    const wrapper = mountBanner()
    await flushPromises()
    expect(wrapper.find('.urge-banner').exists()).toBe(true)

    // 通知创建于 09:59:30，剩余窗口 30 秒
    await vi.advanceTimersByTimeAsync(30_100)
    expect(wrapper.find('.urge-banner').exists()).toBe(false)
    wrapper.unmount()
  })

  it('点击标记已读并跳转到通知里的订单页', async () => {
    vi.mocked(fetchNotifications).mockResolvedValue({
      unreadCount: 1,
      items: [notice()],
    })

    const wrapper = mountBanner()
    await flushPromises()
    await wrapper.find('.urge-banner').trigger('click')
    await flushPromises()

    expect(markNotificationRead).toHaveBeenCalledWith(5)
    expect(pushMock).toHaveBeenCalledWith('/merchant/orders?orderId=1')
    expect(wrapper.find('.urge-banner').exists()).toBe(false)
    wrapper.unmount()
  })

  it('管理员点击商家链接时改走管理端路由', async () => {
    setStoredUser({ userId: 2, username: 'admin', nickname: '', role: 'ADMIN' })
    vi.mocked(fetchNotifications).mockResolvedValue({
      unreadCount: 1,
      items: [notice({ link: '/merchant/orders?orderId=9' })],
    })

    const wrapper = mountBanner()
    await flushPromises()
    await wrapper.find('.urge-banner').trigger('click')
    await flushPromises()

    expect(pushMock).toHaveBeenCalledWith('/admin/orders?orderId=9')
    wrapper.unmount()
  })
})
