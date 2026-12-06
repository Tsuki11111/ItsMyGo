import { ref } from 'vue'
import { defineStore } from 'pinia'
import {
  deleteAgentSession as deleteAgentSessionApi,
  fetchAgentActions,
  fetchAgentHistory,
  fetchAgentPreferences,
  fetchAgentSessions,
  saveAgentPreferences,
  stopAgent,
  streamAgentMessage,
} from '@/api/agent'
import { dedupeProductCards } from '@/components/chat/productCards'
import { useUserStore } from '@/stores/user'
import type {
  AgentActionView,
  AgentFormRequest,
  AgentFormResult,
  AgentHistoryMessage,
  AgentImage,
  AgentPreferences,
  AgentProductCard,
  AgentSessionView,
  AgentStreamEvent,
  AgentTraceEvent,
  AgentUsageEvent,
} from '@/api/types'

/** 一条已展示的对话消息；流式回答在 final 到达前一直写文本 / 轨迹 */
export interface AgentUiMessage {
  id: string
  role: 'user' | 'assistant'
  text: string
  images: AgentImage[]
  products: AgentProductCard[]
  forms: AgentFormRequest[]
  /** 历史回放的表单只读；流式下发的可交互 */
  formsReadonly: boolean
  traces: AgentTraceEvent[]
  usage: AgentUsageEvent | null
  webOnly: boolean
  error: string
  stopped: boolean
  /** 打字机进行中：messageBlocks 用它决定未引用图片是否先收尾 */
  typing: boolean
  /** final 到达的完整回答；打字机期间 text 是逐步填充的，兜底判断用这个 */
  finalAnswer?: string
}

/**
 * AI 客服（买小购）对话状态与流式生命周期。
 *
 * 必须放在应用级 store：`AgentChatPanel` 只是视图，随路由 / 会话列表切换
 * 挂载和卸载。过去把 `abortController.abort()` 与 `stopAgent()` 写在面板的
 * `onBeforeUnmount` 里，切走页面就会取消这一轮；Java 侧一旦发现 SSE 断开，
 * 也会取消 gRPC 上下文并调用 agent 的 Stop。现在流在 store 里跑完，
 * 页面离开再回来仍能看到过程和结果；只有登出（App.vue 调用 reset）才中止。
 */
export const useAgentChatStore = defineStore('agentChat', () => {
  const messages = ref<AgentUiMessage[]>([])
  const actions = ref<AgentActionView[]>([])
  const sessions = ref<AgentSessionView[]>([])
  const sessionId = ref<string | null>(null)
  const runId = ref('')
  const streaming = ref(false)
  const activeAssistantId = ref<string | null>(null)
  /** 已提交的表单（按 formId）：本轮置灰，等下一轮回复 */
  const submittedForms = ref<Record<string, boolean>>({})
  const loadingHistory = ref(false)
  const preferences = ref<AgentPreferences>({
    webSearchEnabled: true,
    streamEnabled: false,
  })
  /** 每次消息 / 流式事件变化 +1；视图据此滚动到底，不把 DOM 操作塞进 store */
  const viewTick = ref(0)

  let abortController: AbortController | null = null
  let assistantSeq = 0
  let typingTimer: ReturnType<typeof setInterval> | null = null
  /** 当前正在打字的 assistant；done(final) 会先清 activeAssistantId，不能只靠它 */
  let typingAssistantId: string | null = null
  /** 是否已经从 localStorage 恢复过一次会话（恢复后切页面不再重复加载历史） */
  let started = false
  /** store 里当前对话属于哪个用户；换账号时先清空，避免看到上一个用户的消息 */
  let ownerUserId: number | null = null

  function bump() {
    viewTick.value += 1
  }

  function findMessage(id: string): AgentUiMessage | undefined {
    return messages.value.find((item) => item.id === id)
  }

  function sessionStorageKey(): string {
    const user = useUserStore().user
    return user ? `its-my-go:agent-session:${user.userId}` : ''
  }

  function newSessionStorageKey(): string {
    const user = useUserStore().user
    return user ? `its-my-go:agent-session-new:${user.userId}` : ''
  }

  function persistSession(id: string | null) {
    const key = sessionStorageKey()
    if (!key) return
    if (id) localStorage.setItem(key, id)
    else localStorage.removeItem(key)
  }

  /** 记住 / 忘记「这是用户显式新建的会话」，让面板重挂载时不自动恢复旧会话 */
  function markNewSession(marked: boolean) {
    const key = newSessionStorageKey()
    if (!key) return
    if (marked) localStorage.setItem(key, '1')
    else localStorage.removeItem(key)
  }

  function stopTyping() {
    if (typingTimer) {
      clearInterval(typingTimer)
      typingTimer = null
    }
    const id = typingAssistantId || activeAssistantId.value
    if (id) {
      const assistant = findMessage(id)
      if (assistant) assistant.typing = false
    }
    typingAssistantId = null
  }

  function startTyping(assistantId: string, answer: string) {
    stopTyping()
    const assistant = findMessage(assistantId)
    if (!assistant) return
    // 最终回答一次性到达（上游只回放最终回答），这里按约 120 帧的节奏逐字展示
    const step = Math.max(1, Math.ceil(answer.length / 120))
    let shown = 0
    typingAssistantId = assistantId
    assistant.typing = true
    assistant.text = ''
    typingTimer = setInterval(() => {
      shown = Math.min(answer.length, shown + step)
      assistant.text = answer.slice(0, shown)
      bump()
      if (shown >= answer.length) {
        assistant.typing = false
        stopTyping()
      }
    }, 16)
  }

  async function refreshPreferences() {
    preferences.value = await fetchAgentPreferences()
  }

  async function savePreferences(next: AgentPreferences): Promise<AgentPreferences> {
    preferences.value = await saveAgentPreferences(next)
    return preferences.value
  }

  async function refreshSessions() {
    try {
      sessions.value = await fetchAgentSessions(20)
    } catch {
      // 会话列表失败不影响当前对话
    }
  }

  async function loadActions(id: string | null) {
    if (!id) {
      actions.value = []
      return
    }
    try {
      actions.value = await fetchAgentActions(id)
    } catch {
      actions.value = []
    }
  }

  function toUiMessages(viewMessages: AgentHistoryMessage[]): AgentUiMessage[] {
    return viewMessages.map((item, index) => {
      // 只在单条消息内去重：不同轮次的推荐各自保留卡片，
      // 否则历史回放时后面的推荐会被前面出现过的同款商品卡整张吞掉。
      const products = dedupeProductCards(item.products || [])
      return {
        id: `h-${index}`,
        role: item.role === 'user' ? 'user' : 'assistant',
        text: item.text,
        images: item.images || [],
        products,
        // GetHistory 里的表单是历史回放：只读展示，不可再提交
        forms: item.forms || [],
        formsReadonly: true,
        traces: item.traces || [],
        usage: null,
        webOnly: false,
        error: '',
        stopped: false,
        typing: false,
      }
    })
  }

  async function loadHistory(targetSessionId: string) {
    // 正在流式回复时不能用历史覆盖当前消息
    if (streaming.value) return
    loadingHistory.value = true
    try {
      const view = await fetchAgentHistory(targetSessionId, 30)
      messages.value = toUiMessages(view.messages)
      await loadActions(targetSessionId)
      bump()
    } catch {
      // 历史加载失败不销毁会话，用户仍可继续发送
    } finally {
      loadingHistory.value = false
    }
  }

  /**
   * 静默刷新历史（M32）：订单发货 / 退款后 agent 会写入回访消息，
   * 聊天面板打开时每 10 秒拉一次；不显示加载态，也不覆盖正在流式的回答。
   */
  async function refreshHistory(targetSessionId: string | null) {
    if (!targetSessionId || streaming.value || loadingHistory.value) return
    try {
      const view = await fetchAgentHistory(targetSessionId, 30)
      // 请求期间用户可能切了会话或开始新一轮，回来时再确认一次
      if (targetSessionId !== sessionId.value || streaming.value) return
      messages.value = toUiMessages(view.messages)
      await loadActions(targetSessionId)
      bump()
    } catch {
      // 轮询失败保持当前消息，等下一次
    }
  }

  async function selectSession(id: string) {
    if (streaming.value || !id) return
    markNewSession(false)
    sessionId.value = id
    persistSession(id)
    stopTyping()
    messages.value = []
    actions.value = []
    await loadHistory(id)
  }

  /** 删除会话（调用方已做过二次确认）；返回是否删除成功 */
  async function deleteSession(id: string): Promise<boolean> {
    if (streaming.value && id === sessionId.value) return false
    try {
      await deleteAgentSessionApi(id)
      sessions.value = sessions.value.filter((item) => item.sessionId !== id)
      if (sessionId.value === id) newSession()
      void refreshSessions()
      return true
    } catch {
      return false
    }
  }

  function newSession() {
    if (streaming.value) {
      void stop()
    }
    stopTyping()
    sessionId.value = null
    runId.value = ''
    persistSession(null)
    // 标记「显式新建」：面板重新挂载时不要再恢复最近一次旧会话
    markNewSession(true)
    messages.value = []
    actions.value = []
    submittedForms.value = {}
    bump()
  }

  async function sendMessage(content: string, formResult?: AgentFormResult,
                             options?: { dedupeProducts?: boolean }) {
    const text = (content || '').trim()
    if (!text || streaming.value) return

    stopTyping()
    // 购买意图：本轮回复里不再重复展示已经在会话里出现过的商品卡
    const existingProductIds = new Set<string>()
    if (options?.dedupeProducts) {
      for (const message of messages.value) {
        for (const product of message.products) existingProductIds.add(product.productId)
      }
    }
    const userId = `u-${Date.now()}`
    const assistantId = `a-${++assistantSeq}`
    messages.value.push({
      id: userId,
      role: 'user',
      text,
      images: [],
      products: [],
      forms: [],
      formsReadonly: false,
      traces: [],
      usage: null,
      webOnly: false,
      error: '',
      stopped: false,
      typing: false,
    })
    messages.value.push({
      id: assistantId,
      role: 'assistant',
      text: '',
      images: [],
      products: [],
      forms: [],
      formsReadonly: false,
      traces: [],
      usage: null,
      webOnly: false,
      error: '',
      stopped: false,
      typing: false,
    })

    streaming.value = true
    activeAssistantId.value = assistantId
    runId.value = ''
    abortController = new AbortController()
    bump()

    const handleEvent = (event: AgentStreamEvent) => {
      const assistant = findMessage(assistantId)
      if (!assistant) return
      switch (event.type) {
        case 'start':
          sessionId.value = event.sessionId
          runId.value = event.runId
          persistSession(event.sessionId)
          // 新会话已经拿到真实 sessionId，之后重挂载按 saved 恢复即可
          markNewSession(false)
          break
        case 'trace':
          assistant.traces.push({
            kind: event.kind,
            agent: event.agent,
            detail: event.detail,
          })
          break
        case 'delta':
          // 流式开启时上游只回放「最终回答」的增量，最终会由 final 触发的打字机统一展示；
          // 这里不再直接追加，避免整段先出现再重新逐字打一遍
          if (!preferences.value.streamEnabled) assistant.text += event.delta
          break
        case 'final':
          assistant.finalAnswer = event.answer || ''
          if (preferences.value.streamEnabled && event.answer) {
            startTyping(assistantId, event.answer)
          } else {
            assistant.typing = false
            assistant.text = event.answer || assistant.text
          }
          assistant.images = event.images || []
          assistant.products = dedupeProductCards(event.products || []).filter(
            (product) => !existingProductIds.has(product.productId))
          assistant.forms = event.forms || []
          assistant.webOnly = event.webOnly
          break
        case 'usage':
          assistant.usage = {
            calls: event.calls,
            failed: event.failed,
            totalTokens: event.totalTokens,
            cost: event.cost,
            elapsedMs: event.elapsedMs,
            unpricedCalls: event.unpricedCalls,
          }
          break
        case 'error':
          assistant.typing = false
          assistant.error = event.message
          break
        case 'done':
          if (event.reason === 'stopped') {
            assistant.stopped = true
            stopTyping()
            assistant.typing = false
          } else if (event.reason === 'error') {
            stopTyping()
            assistant.typing = false
          }
          // done(final) 紧跟在 final 后面到达：不能在这里清 typing，
          // 否则打字机还没开始，未引用图片会先整批渲染出来。
          streaming.value = false
          activeAssistantId.value = null
          void refreshSessions()
          void loadActions(sessionId.value)
          break
      }
      bump()
    }

    try {
      await streamAgentMessage(
        {
          sessionId: sessionId.value,
          message: text,
          ...(formResult ? { formResult } : {}),
        },
        handleEvent,
        abortController.signal,
      )
      const assistant = findMessage(assistantId)
      if (assistant && !assistant.text && !assistant.finalAnswer
          && !assistant.error && !assistant.stopped
          && assistant.images.length === 0 && assistant.forms.length === 0) {
        assistant.error = '客服没有返回内容，请重试'
      }
    } catch (error) {
      if ((error as Error).name !== 'AbortError') {
        const assistant = findMessage(assistantId)
        if (assistant && !assistant.stopped) {
          assistant.typing = false
          assistant.error = (error as Error).message || '客服服务暂时不可用'
        }
      }
    } finally {
      streaming.value = false
      activeAssistantId.value = null
      abortController = null
      runId.value = ''
      bump()
    }
  }

  async function stop() {
    if (!streaming.value) return
    stopTyping()
    const id = sessionId.value
    const currentRunId = runId.value
    if (id && currentRunId) {
      try {
        await stopAgent(id, currentRunId)
      } catch {
        // 停止失败也要断开本地流
      }
    }
    abortController?.abort()
    const last = messages.value[messages.value.length - 1]
    if (last && last.role === 'assistant' && !last.text) {
      last.stopped = true
    }
    streaming.value = false
    activeAssistantId.value = null
    bump()
  }

  /** 动作卡状态回写；某些动作成功后 agent 会补一条回复，需要重拉历史 */
  function applyActionUpdate(updated: AgentActionView) {
    const index = actions.value.findIndex((item) => item.actionNo === updated.actionNo)
    if (index >= 0) actions.value[index] = updated
    else actions.value.push(updated)
    const shouldReload =
      ((updated.type === 'URGE_SHIPMENT' || updated.type === 'URGE_REFUND')
        && (updated.status === 'SUCCEEDED' || updated.status === 'FAILED'))
      || (updated.type === 'CREATE_ORDER' && updated.status === 'SUCCEEDED')
    if (shouldReload && sessionId.value) {
      void loadHistory(sessionId.value)
    }
    bump()
  }

  /**
   * 面板首次挂载 / 重新挂载时调用。
   * - 首次：按 localStorage 与最近会话恢复（用户显式点过「新会话」则保持空白）；
   * - 之后：保留 store 里的对话与进行中的流，只刷新设置和会话列表。
   */
  async function init(preferredSessionId?: string) {
    const user = useUserStore()
    if (!user.user) return
    if (ownerUserId !== null && ownerUserId !== user.user.userId) {
      reset()
    }
    ownerUserId = user.user.userId

    try {
      await refreshPreferences()
    } catch {
      // 偏好加载失败不影响聊天
    }
    await refreshSessions()

    // 从通知链接进入（如 /user/messages/agent?sessionId=...）：优先打开指定会话，
    // 即使 store 里已经恢复过别的会话。会话必须在当前用户的列表里，防止越权。
    if (preferredSessionId) {
      const known = sessions.value.some(
        (item) => item.sessionId === preferredSessionId)
      if (known && !streaming.value) {
        started = true
        if (sessionId.value !== preferredSessionId) {
          await selectSession(preferredSessionId)
        }
        return
      }
    }

    if (started) {
      bump()
      return
    }
    started = true

    const key = sessionStorageKey()
    const saved = key ? localStorage.getItem(key) : null
    // 用户显式点过「新会话」：即使本地还存着上一次的 sessionId，也保持空白
    const explicitNew = newSessionStorageKey()
      ? localStorage.getItem(newSessionStorageKey()) === '1'
      : false
    const target = explicitNew ? null : (saved || sessions.value[0]?.sessionId || null)
    if (target) {
      markNewSession(false)
      sessionId.value = target
      persistSession(target)
      await loadHistory(target)
      // 老会话第一次加载时 agent 才认领归属，认领后再刷一次列表
      await refreshSessions()
    } else {
      sessionId.value = null
    }
  }

  /** 登出 / 换账号：中止本地流并清空所有对话状态 */
  function reset() {
    abortController?.abort()
    abortController = null
    stopTyping()
    messages.value = []
    actions.value = []
    sessions.value = []
    sessionId.value = null
    runId.value = ''
    streaming.value = false
    activeAssistantId.value = null
    submittedForms.value = {}
    loadingHistory.value = false
    preferences.value = { webSearchEnabled: true, streamEnabled: false }
    started = false
    ownerUserId = null
    bump()
  }

  return {
    messages,
    actions,
    sessions,
    sessionId,
    runId,
    streaming,
    activeAssistantId,
    submittedForms,
    loadingHistory,
    preferences,
    viewTick,
    init,
    reset,
    sendMessage,
    stop,
    newSession,
    selectSession,
    deleteSession,
    loadHistory,
    refreshHistory,
    loadActions,
    refreshSessions,
    refreshPreferences,
    savePreferences,
    applyActionUpdate,
  }
})
