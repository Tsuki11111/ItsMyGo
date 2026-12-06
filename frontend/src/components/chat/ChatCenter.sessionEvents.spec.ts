import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ChatCenter from '@/components/chat/ChatCenter.vue'

/**
 * D61 补充：SSE 推送的会话更新不是当前打开的会话时，
 * 不切换当前对话，而是弹站内提示（点击直达对应会话）；
 * 是当前会话时只刷新聊天记录，不弹提示。
 */

const notificationSpy = vi.hoisted(() =>
  vi.fn((_options: { title: string; message?: string; onClick?: () => void }) => ({ close: vi.fn() })),
)

vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn() },
  ElNotification: notificationSpy,
}))

const agentStoreMock = vi.hoisted(() => ({
  sessionId: null as string | null,
  refreshSessions: vi.fn(),
  refreshHistory: vi.fn(),
}))

vi.mock('@/stores/agentChat', () => ({
  useAgentChatStore: () => agentStoreMock,
}))

vi.mock('@/stores/chat', () => ({
  useChatStore: () => ({
    connect: vi.fn(),
    refreshUnread: vi.fn(),
    onEvent: () => () => {},
    release: vi.fn(),
    setUnreadFor: vi.fn(),
  }),
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => ({ user: { userId: 1 } }),
}))

const chatApiMock = vi.hoisted(() => ({
  fetchConversations: vi.fn(),
  fetchConversation: vi.fn(),
  fetchMessages: vi.fn(),
  sendMessage: vi.fn(),
  markConversationRead: vi.fn(),
  fetchAdminConversations: vi.fn(),
  fetchAdminConversation: vi.fn(),
  fetchAdminMessages: vi.fn(),
  sendAdminMessage: vi.fn(),
  markAdminConversationRead: vi.fn(),
  fetchMerchantConversations: vi.fn(),
  fetchMerchantConversation: vi.fn(),
  fetchMerchantMessages: vi.fn(),
  sendMerchantMessage: vi.fn(),
  markMerchantConversationRead: vi.fn(),
}))

vi.mock('@/api/chat', () => chatApiMock)

// 订阅永不结束（模拟长连接）；用例里手动触发服务端回调
const sseMock = vi.hoisted(() => ({
  callback: null as ((sessionId: string) => void) | null,
}))

vi.mock('@/api/agent', () => ({
  subscribeAgentEvents: vi.fn((callback: (sessionId: string) => void) => {
    sseMock.callback = callback
    return new Promise<void>(() => {})
  }),
}))

vi.mock('@/components/chat/ConversationList.vue', () => ({
  default: { name: 'ConversationList', template: '<div />' },
}))
vi.mock('@/components/chat/ChatWindow.vue', () => ({
  default: { name: 'ChatWindow', template: '<div />' },
}))
vi.mock('@/components/chat/AgentChatPanel.vue', () => ({
  default: { name: 'AgentChatPanel', template: '<div />' },
}))

async function mountCenter(path: string) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/user/messages/:conversationId?', component: { template: '<div />' } }],
  })
  await router.push(path)
  await router.isReady()
  const wrapper = mount(ChatCenter, {
    props: { mode: 'CUSTOMER' },
    global: { plugins: [router] },
  })
  await flushPromises()
  return { wrapper, router }
}

describe('ChatCenter 会话实时更新', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    sseMock.callback = null
    agentStoreMock.sessionId = null
    chatApiMock.fetchConversations.mockResolvedValue({ records: [], total: 0 })
  })

  it('更新落在别的会话时弹站内提示，点击直达该会话', async () => {
    const { router } = await mountCenter('/user/messages')

    expect(sseMock.callback).not.toBeNull()
    sseMock.callback!('other-session')
    await flushPromises()

    // 刷新会话列表，但不刷新当前聊天记录、不切换页面
    expect(agentStoreMock.refreshSessions).toHaveBeenCalled()
    expect(agentStoreMock.refreshHistory).not.toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/user/messages')

    expect(notificationSpy).toHaveBeenCalledTimes(1)
    const options = notificationSpy.mock.calls[0][0] as {
      title: string
      onClick: () => void
    }
    expect(options.title).toBe('买小购')

    options.onClick()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/user/messages/agent')
    expect(router.currentRoute.value.query.sessionId).toBe('other-session')
  })

  it('更新落在当前打开的会话时只刷新聊天记录，不弹提示', async () => {
    agentStoreMock.sessionId = 'current-session'
    await mountCenter('/user/messages/agent')

    sseMock.callback!('current-session')
    await flushPromises()

    expect(agentStoreMock.refreshHistory).toHaveBeenCalledWith('current-session')
    expect(notificationSpy).not.toHaveBeenCalled()
  })

  it('同一会话 15 秒内重复推送只提示一次', async () => {
    await mountCenter('/user/messages')

    sseMock.callback!('other-session')
    sseMock.callback!('other-session')
    await flushPromises()

    expect(notificationSpy).toHaveBeenCalledTimes(1)
  })
})
