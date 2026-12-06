import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { streamAgentMessage } from '@/api/agent'
import { setStoredUser, setToken } from '@/api/http'
import { useAgentChatStore } from './agentChat'
import type { AgentStreamEvent } from '@/api/types'

vi.mock('@/api/agent', () => ({
  deleteAgentSession: vi.fn(),
  fetchAgentActions: vi.fn(async () => []),
  fetchAgentHistory: vi.fn(async () => ({ messages: [] })),
  fetchAgentPreferences: vi.fn(async () => ({ webSearchEnabled: true, streamEnabled: false })),
  fetchAgentSessions: vi.fn(async () => []),
  saveAgentPreferences: vi.fn(),
  stopAgent: vi.fn(async () => true),
  streamAgentMessage: vi.fn(),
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

// streamAgentMessage 是一个一直挂着的事件流；测试里手动 emit 事件、手动收尾
let emit: ((event: AgentStreamEvent) => void) | null = null
let finish: (() => void) | null = null
let capturedSignal: AbortSignal | undefined

beforeEach(() => {
  memory.clear()
  setActivePinia(createPinia())
  setToken('jwt-token')
  setStoredUser({ userId: 1, username: 'customer', nickname: '', role: 'CUSTOMER' })
  emit = null
  finish = null
  capturedSignal = undefined
  vi.clearAllMocks()
  vi.mocked(streamAgentMessage).mockImplementation(async (_payload, onEvent, signal) => {
    emit = onEvent
    capturedSignal = signal
    await new Promise<void>((resolve, reject) => {
      finish = resolve
      signal?.addEventListener('abort', () => {
        reject(new DOMException('aborted', 'AbortError'))
      })
    })
  })
})

describe('agent chat store', () => {
  it('keeps streaming in the store, so a panel remount does not drop the run', async () => {
    const store = useAgentChatStore()
    await store.init()

    const running = store.sendMessage('你好')
    expect(store.streaming).toBe(true)
    expect(store.messages).toHaveLength(2)

    emit!({ type: 'start', sessionId: 'session-1', runId: 'run-1' })
    expect(store.sessionId).toBe('session-1')

    // 模拟切走页面再回来：面板重新挂载会再调一次 init，
    // 此时不能被历史覆盖，也不能把进行中的一轮丢掉
    await store.init()
    expect(store.messages).toHaveLength(2)
    expect(store.streaming).toBe(true)

    emit!({ type: 'final', answer: '在的', images: [], products: [], forms: [], webOnly: false })
    expect(store.messages[1].text).toBe('在的')

    emit!({ type: 'done', reason: 'final' })
    expect(store.streaming).toBe(false)

    finish!()
    await running
  })

  it('aborts the stream and clears the session only when reset (logout)', async () => {
    const store = useAgentChatStore()
    await store.init()

    const running = store.sendMessage('你好')
    emit!({ type: 'start', sessionId: 'session-1', runId: 'run-1' })

    store.reset()

    expect(capturedSignal?.aborted).toBe(true)
    expect(store.streaming).toBe(false)
    expect(store.messages).toHaveLength(0)
    expect(store.sessionId).toBeNull()

    await running
  })
})
