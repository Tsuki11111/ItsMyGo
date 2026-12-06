import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { OrderView } from '@/api/types'
import { fetchOrder } from '@/api/order'
import CheckoutResult from './CheckoutResult.vue'

const { pushMock, routeQuery } = vi.hoisted(() => ({
  pushMock: vi.fn(),
  routeQuery: { current: { ids: '1,2' } as Record<string, string> },
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ query: routeQuery.current }),
  useRouter: () => ({ push: pushMock }),
}))
vi.mock('@/api/order', () => ({
  fetchOrder: vi.fn(),
  payOrder: vi.fn(),
}))

function orderView(id: number): OrderView {
  return {
    order: {
      id,
      orderNo: `NO${id}`,
      merchantName: '测试店铺',
      status: 'PENDING_PAYMENT',
      statusLabel: '待支付',
      totalAmount: 10,
      createdAt: '2026-12-06T10:00:00',
      createError: null,
    },
    itemCount: 1,
    items: [],
  } as unknown as OrderView
}

function mountPage() {
  return mount(CheckoutResult, {
    global: {
      stubs: {
        EmptyState: {
          props: ['description'],
          template: '<div class="empty">{{ description }}</div>',
        },
        'el-button': { template: '<button><slot /></button>' },
        'el-tag': { template: '<span><slot /></span>' },
        'el-alert': true,
      },
      directives: { loading: {} },
    },
  })
}

describe('CheckoutResult', () => {
  beforeEach(() => {
    routeQuery.current = { ids: '1,2' }
    vi.mocked(fetchOrder).mockReset()
    pushMock.mockReset()
  })

  it('个别订单不存在时保留其余订单，不让整页抛错', async () => {
    vi.mocked(fetchOrder).mockImplementation((id: number) =>
      id === 2 ? Promise.reject(new Error('订单不存在')) : Promise.resolve(orderView(id)))

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('NO1')
    expect(wrapper.text()).not.toContain('NO2')
    expect(wrapper.find('.empty').exists()).toBe(false)
  })

  it('全部订单都不存在时显示空状态', async () => {
    vi.mocked(fetchOrder).mockRejectedValue(new Error('订单不存在'))

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.find('.empty').text()).toContain('没有找到订单')
  })
})
