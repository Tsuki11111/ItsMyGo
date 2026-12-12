import { beforeEach, describe, expect, it } from 'vitest'
import {
  clearAuth,
  fallbackErrorMessage,
  getStoredUser,
  getToken,
  setStoredUser,
  setToken,
  shouldToast,
} from './http'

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

describe('auth storage', () => {
  beforeEach(() => memory.clear())

  it('reads back the token it wrote', () => {
    expect(getToken()).toBeNull()
    setToken('jwt-token')
    expect(getToken()).toBe('jwt-token')
  })

  it('reads back the stored user', () => {
    setStoredUser({
      userId: 1,
      username: 'testuser',
      nickname: '测试员小张',
      role: 'CUSTOMER',
    })
    expect(getStoredUser()).toMatchObject({ userId: 1, username: 'testuser' })
  })

  it('treats corrupted user JSON as logged out and removes it', () => {
    window.localStorage.setItem('its-my-go:user', '{broken')
    expect(getStoredUser()).toBeNull()
    expect(window.localStorage.getItem('its-my-go:user')).toBeNull()
  })

  it('clears both token and user', () => {
    setToken('jwt-token')
    setStoredUser({ userId: 1, username: 'u', nickname: 'n', role: 'CUSTOMER' })
    clearAuth()
    expect(getToken()).toBeNull()
    expect(getStoredUser()).toBeNull()
  })
})

describe('gateway error message', () => {
  it('says service unavailable for gateway errors', () => {
    expect(fallbackErrorMessage(502)).toBe('服务暂时不可用，请稍后重试')
    expect(fallbackErrorMessage(503)).toBe('服务暂时不可用，请稍后重试')
    expect(fallbackErrorMessage(504)).toBe('服务暂时不可用，请稍后重试')
  })

  it('keeps the network message for timeouts and other errors', () => {
    expect(fallbackErrorMessage(undefined)).toBe('网络异常，请稍后重试')
    expect(fallbackErrorMessage(500)).toBe('网络异常，请稍后重试')
  })
})

describe('error toast dedupe', () => {
  it('shows the same message only once inside the window', () => {
    expect(shouldToast('重复-甲', 1_000)).toBe(true)
    expect(shouldToast('重复-甲', 3_000)).toBe(false)
  })

  it('shows it again after the window or when the message differs', () => {
    expect(shouldToast('重复-乙', 20_000)).toBe(true)
    expect(shouldToast('重复-乙', 23_999)).toBe(false)
    // 4 秒整已出窗口，允许再弹
    expect(shouldToast('重复-乙', 24_000)).toBe(true)
    expect(shouldToast('重复-丙', 24_001)).toBe(true)
  })
})
