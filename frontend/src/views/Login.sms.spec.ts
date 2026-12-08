import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import Login from '@/views/Login.vue'
import { sendSmsCode, smsLogin } from '@/api/auth'

/**
 * 短信验证码登录：切到验证码 Tab → 发码后顶部通知显示验证码 → 输入验证码登录成功。
 * 用真实的 Element Plus（顶部通知直接断言 document.body 里的文案）。
 */

const userStoreMock = vi.hoisted(() => ({ save: vi.fn() }))

vi.mock('@/stores/user', () => ({ useUserStore: () => userStoreMock }))

vi.mock('@/api/auth', () => ({
  login: vi.fn(),
  register: vi.fn(),
  sendSmsCode: vi.fn(),
  smsLogin: vi.fn(),
}))

const sendSmsCodeMock = vi.mocked(sendSmsCode)
const smsLoginMock = vi.mocked(smsLogin)

function mountLogin() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div />' } },
      { path: '/terms', component: { template: '<div />' } },
      { path: '/privacy', component: { template: '<div />' } },
    ],
  })
  return {
    router,
    wrapper: mount(Login, { global: { plugins: [router, ElementPlus] } }),
  }
}

describe('Login 短信验证码登录', () => {
  it('发码后顶部通知显示验证码，输入后可登录', async () => {
    sendSmsCodeMock.mockResolvedValue({ code: '123456', expiresInSeconds: 120 })
    smsLoginMock.mockResolvedValue({
      token: 'token-1',
      userId: 1,
      username: 'u13800000001',
      nickname: '手机用户0001',
      avatar: '',
      role: 'CUSTOMER',
    })

    const { wrapper } = mountLogin()

    // 切到「验证码登录」
    const tabs = wrapper.findAll('.auth-tab')
    expect(tabs).toHaveLength(2)
    await tabs[1].trigger('click')

    await wrapper.find('input[placeholder="11 位手机号"]').setValue('13800000001')
    await wrapper.find('.code-btn').trigger('click')
    await flushPromises()

    expect(sendSmsCodeMock).toHaveBeenCalledWith('13800000001')
    expect(document.body.textContent).toContain('验证码：123456')
    expect(wrapper.find('.code-btn').text()).toContain('60s 后重发')

    await wrapper.find('input[placeholder="6 位数字"]').setValue('123456')
    await wrapper.find('.submit-btn').trigger('click')
    await flushPromises()

    expect(smsLoginMock).toHaveBeenCalledWith('13800000001', '123456')
    expect(userStoreMock.save).toHaveBeenCalledWith(expect.objectContaining({ token: 'token-1' }))
  })

  it('手机号不合法时不能获取验证码', async () => {
    const { wrapper } = mountLogin()

    await wrapper.findAll('.auth-tab')[1].trigger('click')
    await wrapper.find('input[placeholder="11 位手机号"]').setValue('12345')

    expect(wrapper.find('.code-btn').attributes('disabled')).toBeDefined()
    expect(wrapper.find('.submit-btn').attributes('disabled')).toBeDefined()
  })
})
