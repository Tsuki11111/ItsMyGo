<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import DOMPurify from 'dompurify'
import { marked } from 'marked'
import {
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  Clock,
  Delete,
  Loading,
  Plus,
  Promotion,
  Service,
  Setting,
  VideoPause,
} from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  deleteAgentSession,
  fetchAgentActions,
  fetchAgentHistory,
  fetchAgentPreferences,
  fetchAgentSessions,
  saveAgentPreferences,
  stopAgent,
  streamAgentMessage,
} from '@/api/agent'
import { fetchOrders } from '@/api/order'
import AgentActionCard from './AgentActionCard.vue'
import AgentFormCard from './AgentFormCard.vue'
import AgentProductCardView from './AgentProductCard.vue'
import { messageBlocks } from './messageBlocks'
import { dedupeProductCards } from './productCards'
import { useUserStore } from '@/stores/user'
import type {
  AgentActionView,
  AgentFormRequest,
  AgentFormResult,
  AgentImage,
  AgentPreferences,
  AgentProductCard,
  AgentSessionView,
  AgentStreamEvent,
  AgentTraceEvent,
  AgentUsageEvent,
  ChatScope,
  Order,
} from '@/api/types'

interface UiMessage {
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

const props = defineProps<{ mode: ChatScope }>()
const emit = defineEmits<{ back: [] }>()

const userStore = useUserStore()

const messages = ref<UiMessage[]>([])
const actions = ref<AgentActionView[]>([])
const sessions = ref<AgentSessionView[]>([])
const input = ref('')
const streaming = ref(false)
const loadingHistory = ref(false)
const sessionId = ref<string | null>(null)
/** 「历史」popover 的开关：选择会话 / 删除后主动收起 */
const sessionPopoverVisible = ref(false)
const runId = ref('')
const scrollEl = ref<HTMLElement>()
/** 执行流默认折叠；按消息 id 记录展开状态 */
const expandedTraces = ref<Record<string, boolean>>({})
const activeAssistantId = ref<string | null>(null)
/** 已提交的表单（按 formId）：本轮置灰，等下一轮回复 */
const submittedForms = ref<Record<string, boolean>>({})
/** 智能下单确认后生成、仍未支付的订单；用轻提示条给「去支付」入口（不占用位卡片） */
const unpaidOrders = ref<Order[]>([])
/** 流式输出开启时，最终回答到达后逐字展示（中间轮次文本不回放） */
let typingTimer: ReturnType<typeof setInterval> | null = null
/** 当前正在打字的 assistant；done(final) 会先清 activeAssistantId，不能只靠它 */
let typingAssistantId: string | null = null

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
    void scrollToBottom()
    if (shown >= answer.length) {
      assistant.typing = false
      stopTyping()
    }
  }, 16)
}

/** 客服设置弹窗：默认值与后端一致（推广关 / 联网开 / 流式关），打开时再拉真实值 */
const settingsVisible = ref(false)
const settingsLoading = ref(false)
const settingsSaving = ref(false)
const preferences = ref<AgentPreferences>({
  webSearchEnabled: true,
  streamEnabled: false,
})

let abortController: AbortController | null = null
let assistantSeq = 0

// 只有「真正离开本站」的外链才新开标签页（模型答案里的参考链接）；
// 站内锚点 / 相对链接保持当前页，避免把用户的会话现场顶掉。
DOMPurify.addHook('afterSanitizeAttributes', (node) => {
  if (node.tagName !== 'A') return
  const href = node.getAttribute('href') || ''
  const external = /^https?:\/\//i.test(href) && !href.startsWith(window.location.origin)
  if (external) {
    node.setAttribute('target', '_blank')
    node.setAttribute('rel', 'noopener noreferrer')
  } else {
    node.removeAttribute('target')
    node.removeAttribute('rel')
  }
})

/** 模型回复是 Markdown：先渲染，再用 DOMPurify 消毒后交给 v-html */
function renderMarkdown(text: string): string {
  if (!text) return ''
  const html = marked.parse(text, { async: false, breaks: true, gfm: true }) as string
  return DOMPurify.sanitize(html)
}

/** 模板里调用可测的 messageBlocks，并把 Markdown 渲染器注入进去 */
function renderBlocks(message: UiMessage) {
  return messageBlocks(message, renderMarkdown)
}

/**
 * 召回图片来自 RAG 自己的 MinIO（http://<host>:9000/rag-helper-knowledge-files/...）。
 * 展示时改成同源 /rag-images/<bucket>/<path>，由 Nginx 反代到 MinIO：
 * 页面与图片同源，部署地址变化或以后上 HTTPS 都不影响历史图片。
 */
const RAG_BUCKET = 'rag-helper-knowledge-files'
function sameOriginImage(url: string): string {
  if (!url) return ''
  try {
    const { pathname } = new URL(url, window.location.origin)
    const marker = `/${RAG_BUCKET}/`
    const index = pathname.indexOf(marker)
    return index >= 0 ? `/rag-images${pathname.slice(index)}` : url
  } catch {
    return url
  }
}

const sessionKey = computed(() =>
  userStore.user ? `its-my-go:agent-session:${userStore.user.userId}` : '',
)

// 「用户点了新会话、但还没发出第一条消息」也要记住：
// 面板会随 /agent 路由卸载重挂，没有这个标记时 onMounted 会把最近一次旧会话
// 自动恢复出来，用户的输入就落进了旧会话。
const newSessionKey = computed(() =>
  userStore.user ? `its-my-go:agent-session-new:${userStore.user.userId}` : '',
)

const intro = computed(() =>
  props.mode === 'CUSTOMER'
    ? '可以帮你查询商品信息、使用方法和售后问题。'
    : '可以帮你查询商品信息、产品参数和售后问题。',
)

const suggestions = computed(() =>
  props.mode === 'CUSTOMER'
    ? ['打印机怎么安装墨盒？', '这款路由器怎么设置？', '售后怎么处理？']
    : ['这款商品的参数在哪里看？', '打印机怎么安装墨盒？', '售后怎么处理？'],
)

const canSend = computed(() => input.value.trim().length > 0 && !streaming.value)

/**
 * 只展示还需要用户关注的卡片：
 * - 待确认 / 执行中 / 失败：保留
 * - 已取消 / 已过期：隐藏
 * - 已完成：默认隐藏；但下单成功且订单还没支付时保留，否则用户没有「去支付」入口
 */
/**
 * 底部只展示「还要用户操作」的卡片：待确认 / 执行中。
 * 确认、取消、过期、失败后立即从视图消失，不留下历史卡。
 */
const visibleActions = computed(() =>
  actions.value.filter(
    (action) => action.status === 'PENDING_CONFIRM' || action.status === 'EXECUTING',
  ),
)

/**
 * 同一时刻只显示一张卡：按创建顺序（先进先出）。
 * 用户确认/取消后这张卡消失，下一张待确认卡才出现 —— 多件商品就按顺序逐张弹。
 */
const activeAction = computed(() => visibleActions.value[0] || null)

/**
 * 执行过程只展示用户可读的动作，不暴露工具名、参数或工具返回原文。
 * 新事件由 agent 侧直接下发中文文案；旧历史里可能存着工具名/参数，
 * 这里对 JSON 形状的 detail 做兜底隐藏。
 */
function safeTraceDetail(detail: string): string {
  const value = (detail || '').trim()
  // 旧历史的 detail 可能是工具参数 JSON 或整段任务说明，只放行短动作文案
  if (!value || value.length > 24 || /[{}[\]"'=]/.test(value)) return ''
  return value
}

/** 执行主体：主 agent 或子智能体的用户可读名字，统一用「名字正在…」口吻 */
const TRACE_DEFAULT_ACTOR = '买小购'
const TRACE_ACTORS = new Set(['买小购', '产品知识库智能体', '商品导购智能体', '平台政策智能体', '订单服务智能体'])
/** 升级前存档的是名词标签，这里换成能直接接在「正在」后面的动词短语 */
const LEGACY_TRACE_DETAILS: Record<string, string> = {
  商品推荐: '推荐商品',
  产品资料检索: '检索资料',
  查询政策: '查询政策',
  订单服务: '处理您的订单',
}
/** 升级前的节点来源标签，映射到新的子智能体名字 */
const LEGACY_TRACE_ACTORS: Record<string, string> = {
  产品资料检索: '产品知识库智能体',
  商品推荐: '商品导购智能体',
  产品知识库: '产品知识库智能体',
  商品导购: '商品导购智能体',
  订单服务: '订单服务智能体',
}

function safeTraceActor(agent: string): string {
  const raw = (agent || '').trim()
  const mapped = LEGACY_TRACE_ACTORS[raw] || raw
  return TRACE_ACTORS.has(mapped) ? mapped : TRACE_DEFAULT_ACTOR
}

function traceLine(trace: AgentTraceEvent): string {
  const actor = safeTraceActor(trace.agent)
  const raw = safeTraceDetail(trace.detail)
  const detail = LEGACY_TRACE_DETAILS[raw] || raw
  if (trace.kind === 'tool' || trace.kind === 'delegate') {
    return `${actor}正在${detail || '处理'}`
  }
  if (trace.kind === 'result') return `${actor}已完成一步`
  if (trace.kind === 'node') return `${actor}正在${detail || '检索资料'}`
  if (trace.kind === 'reply') return `${actor}正在生成回复`
  if (trace.kind === 'form') return `${actor}正在整理表单信息`
  return `${actor}正在处理`
}

function toggleTraces(messageId: string) {
  expandedTraces.value = {
    ...expandedTraces.value,
    [messageId]: !expandedTraces.value[messageId],
  }
}

function isActiveAssistant(message: UiMessage): boolean {
  return streaming.value && activeAssistantId.value === message.id
}

function traceSummary(message: UiMessage): string {
  if (!message.traces.length) return '正在思考…'
  if (isActiveAssistant(message)) {
    return traceLine(message.traces[message.traces.length - 1])
  }
  return `执行过程 · ${message.traces.length} 步`
}

function usageText(usage: AgentUsageEvent): string {
  return `${usage.calls} 次调用 · ${usage.totalTokens} tokens · ¥${usage.cost.toFixed(4)} · ${(usage.elapsedMs / 1000).toFixed(1)}s`
}

function findMessage(id: string): UiMessage | undefined {
  return messages.value.find((item) => item.id === id)
}

function onActionUpdated(updated: AgentActionView) {
  void refreshUnpaidOrders()
  const index = actions.value.findIndex((item) => item.actionNo === updated.actionNo)
  if (index >= 0) actions.value[index] = updated
  else actions.value.push(updated)
  // 催办和下单成功后 agent 都写了一条回复；刷新历史把它显示出来
  const shouldReload =
    ((updated.type === 'URGE_SHIPMENT' || updated.type === 'URGE_REFUND')
      && (updated.status === 'SUCCEEDED' || updated.status === 'FAILED'))
    || (updated.type === 'CREATE_ORDER' && updated.status === 'SUCCEEDED')
  if (shouldReload && sessionId.value) {
    void loadHistory(sessionId.value)
  }
}

/** 商品卡上的「让买小购下单」：把商品名与规格带回对话，由导购/订单子 agent 继续 */
function buyProduct(product: AgentProductCard) {
  const spec = product.specText ? `，规格：${product.specText}` : ''
  void sendMessage(`帮我买这个商品：${product.name}${spec}`, undefined,
                   { dedupeProducts: true })
}

/** 用户去订单页支付 / 商家处理退款后回到聊天：重新拉一次动作，卡片状态才会更新 */
function onVisibilityChange() {
  if (document.visibilityState === 'visible' && sessionId.value && !streaming.value) {
    void loadActions(sessionId.value)
    void refreshUnpaidOrders()
  }
}

async function scrollToBottom() {
  await nextTick()
  const el = scrollEl.value
  if (el) el.scrollTop = el.scrollHeight
}

async function refreshUnpaidOrders() {
  try {
    const page = await fetchOrders({ status: 'PENDING_PAYMENT', size: 5, previewLimit: 0 })
    unpaidOrders.value = (page.records || []).map((item) => item.order)
  } catch {
    unpaidOrders.value = []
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

async function loadHistory(savedSessionId: string) {
  loadingHistory.value = true
  try {
    const view = await fetchAgentHistory(savedSessionId, 30)
    messages.value = view.messages.map((item, index) => {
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
    await loadActions(savedSessionId)
    await scrollToBottom()
  } catch {
    // 历史加载失败不销毁会话，用户仍可继续发送
  } finally {
    loadingHistory.value = false
  }
}

function persistSession(id: string | null) {
  if (!sessionKey.value) return
  if (id) localStorage.setItem(sessionKey.value, id)
  else localStorage.removeItem(sessionKey.value)
}

/** 记住 / 忘记「这是用户显式新建的会话」，让面板重挂载时不自动恢复旧会话 */
function markNewSession(marked: boolean) {
  if (!newSessionKey.value) return
  if (marked) localStorage.setItem(newSessionKey.value, '1')
  else localStorage.removeItem(newSessionKey.value)
}

async function refreshSessions() {
  try {
    sessions.value = await fetchAgentSessions(20)
  } catch {
    // 会话列表失败不影响当前对话
  }
}

async function selectSession(id: string) {
  if (streaming.value || !id) return
  markNewSession(false)
  sessionPopoverVisible.value = false
  sessionId.value = id
  persistSession(id)
  stopTyping()
  messages.value = []
  actions.value = []
  await loadHistory(id)
}

/** 删除会话：二次确认后调后端；删的是当前会话就回到空白新会话 */
async function removeSession(item: AgentSessionView) {
  if (streaming.value && item.sessionId === sessionId.value) {
    ElMessage.warning('正在回复中，请先停止再删除')
    return
  }
  try {
    await ElMessageBox.confirm(
      `删除「${item.title || item.sessionId}」后不可恢复，确定删除吗？`,
      '删除会话',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await deleteAgentSession(item.sessionId)
    sessions.value = sessions.value.filter(
      (session) => session.sessionId !== item.sessionId)
    if (sessionId.value === item.sessionId) {
      newSession()
    }
    ElMessage.success('会话已删除')
    void refreshSessions()
  } catch {
    ElMessage.error('删除失败，请稍后再试')
  }
}

async function sendMessage(preset?: string, formResult?: AgentFormResult,
                          options?: { dedupeProducts?: boolean }) {
  const content = (preset ?? input.value).trim()
  if (!content || streaming.value) return

  input.value = ''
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
    text: content,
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
  await scrollToBottom()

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
    void scrollToBottom()
  }

  try {
    await streamAgentMessage(
      {
        sessionId: sessionId.value,
        message: content,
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
    await scrollToBottom()
  }
}

/**
 * 表单提交：把 formResult 带回下一轮 Converse，并立即置灰本轮卡片。
 * Java 侧 message 必填，这里用一句用户可读的摘要充当本轮消息。
 */
function onFormSubmit(form: AgentFormRequest, values: Record<string, string>) {
  if (streaming.value || submittedForms.value[form.formId]) return
  submittedForms.value = { ...submittedForms.value, [form.formId]: true }
  void sendMessage(`已提交：${form.title || form.formType}`, {
    formId: form.formId,
    values,
  })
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
}

function onEnter(event: KeyboardEvent) {
  if (event.isComposing) return
  event.preventDefault()
  void sendMessage()
}

/** 打开设置：每次都重新拉，避免多端改过之后本地还是旧值 */
async function openSettings() {
  settingsVisible.value = true
  settingsLoading.value = true
  try {
    preferences.value = await fetchAgentPreferences()
  } catch {
    ElMessage.error('设置加载失败，请稍后再试')
  } finally {
    settingsLoading.value = false
  }
}

/** 保存设置：三个开关全量覆盖；成功后下一轮对话才生效 */
async function saveSettings() {
  settingsSaving.value = true
  try {
    preferences.value = await saveAgentPreferences(preferences.value)
    ElMessage.success('设置已保存')
    settingsVisible.value = false
  } catch {
    ElMessage.error('设置保存失败，请稍后再试')
  } finally {
    settingsSaving.value = false
  }
}

onMounted(async () => {
  document.addEventListener('visibilitychange', onVisibilityChange)
  try {
    preferences.value = await fetchAgentPreferences()
  } catch {
    // 偏好加载失败不影响聊天
  }
  await refreshSessions()
  void refreshUnpaidOrders()
  const saved = sessionKey.value ? localStorage.getItem(sessionKey.value) : null
  // 用户显式点过「新会话」：即使本地还存着上一次的 sessionId，也保持空白
  const explicitNew = newSessionKey.value
    ? localStorage.getItem(newSessionKey.value) === '1'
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
})

onBeforeUnmount(() => {
  stopTyping()
  document.removeEventListener('visibilitychange', onVisibilityChange)
  abortController?.abort()
  if (streaming.value && sessionId.value && runId.value) {
    void stopAgent(sessionId.value, runId.value).catch(() => undefined)
  }
})
</script>

<template>
  <section class="agent-panel">
    <header class="window-head">
      <button type="button" class="back-btn" title="返回会话列表" @click="emit('back')">
        <el-icon><ArrowLeft /></el-icon>
      </button>

      <span class="avatar">
        <el-icon><Service /></el-icon>
      </span>
      <div class="who">
        <p class="name">买小购</p>
        <p class="status">{{ streaming ? '正在回复…' : '智能客服' }}</p>
      </div>

      <div class="head-actions">
        <el-button link size="small" title="客服设置" @click="openSettings">
          <el-icon><Setting /></el-icon>
        </el-button>
        <el-popover
          v-if="sessions.length"
          v-model:visible="sessionPopoverVisible"
          trigger="click"
          placement="bottom-end"
          :width="320"
        >
          <template #reference>
            <el-button link size="small">
              <el-icon><Clock /></el-icon>
              <span>历史</span>
            </el-button>
          </template>
          <div class="session-list">
            <div
              v-for="item in sessions"
              :key="item.sessionId"
              class="session-row"
              :class="{ active: item.sessionId === sessionId }"
            >
              <button
                type="button"
                class="session-main"
                @click="selectSession(item.sessionId)"
              >
                <span class="session-title">{{ item.title || item.sessionId }}</span>
                <span class="session-count">{{ item.count }} 条</span>
              </button>
              <el-button
                link
                type="danger"
                size="small"
                title="删除会话"
                :disabled="streaming && item.sessionId === sessionId"
                @click="removeSession(item)"
              >
                <el-icon><Delete /></el-icon>
              </el-button>
            </div>
          </div>
        </el-popover>
        <el-button v-if="streaming" link type="primary" size="small" @click="stop">
          <el-icon><VideoPause /></el-icon>
          <span>停止</span>
        </el-button>
        <el-button link size="small" @click="newSession">
          <el-icon><Plus /></el-icon>
          <span>新会话</span>
        </el-button>
      </div>
    </header>

    <div ref="scrollEl" v-loading="loadingHistory" class="messages">
      <template v-if="messages.length">
        <div
          v-for="message in messages"
          :key="message.id"
          class="msg-row"
          :class="{ mine: message.role === 'user' }"
        >
          <span v-if="message.role === 'assistant'" class="bot-avatar">
            <el-icon><Service /></el-icon>
          </span>

          <div class="bubble" :class="{ 'agent-bubble': message.role === 'assistant' }">
            <div
              v-if="message.traces.length || (isActiveAssistant(message) && !message.error)"
              class="trace-box"
            >
              <button type="button" class="trace-summary" @click="toggleTraces(message.id)">
                <el-icon
                  class="trace-icon"
                  :class="{ 'is-loading': isActiveAssistant(message) }"
                >
                  <Loading v-if="isActiveAssistant(message)" />
                  <ArrowDown v-else-if="expandedTraces[message.id]" />
                  <ArrowRight v-else />
                </el-icon>
                <span class="trace-text">{{ traceSummary(message) }}</span>
                <span v-if="message.traces.length" class="trace-action">
                  {{ expandedTraces[message.id] ? '收起' : '展开' }}
                </span>
              </button>

              <div v-if="expandedTraces[message.id] && message.traces.length" class="trace-list">
                <p
                  v-for="(trace, index) in message.traces"
                  :key="index"
                  class="trace-line"
                  :class="{
                    latest: isActiveAssistant(message) && index === message.traces.length - 1,
                  }"
                >
                  <span class="trace-index">{{ index + 1 }}</span>
                  <span class="trace-detail">{{ traceLine(trace) }}</span>
                </p>
              </div>
            </div>

            <p v-if="message.role === 'user' && message.text" class="answer plain">
              {{ message.text }}
            </p>
            <div
              v-else-if="message.role === 'assistant' && (message.text || message.products.length || message.images.length)"
              class="answer"
            >
              <template v-for="(block, blockIndex) in renderBlocks(message)" :key="blockIndex">
                <div
                  v-if="block.type === 'text'"
                  class="answer-block markdown-body"
                  v-html="block.html"
                ></div>
                <div v-else-if="block.type === 'card'" class="product-inline">
                  <AgentProductCardView
                    :product="block.product"
                    :busy="streaming"
                    @buy="buyProduct"
                  />
                </div>
                <div v-else-if="block.type === 'image'" class="image-inline">
                  <figure class="image-item">
                    <div class="image-wrap">
                      <el-image
                        :src="sameOriginImage(block.image.url)"
                        :preview-src-list="message.images.map((item) => sameOriginImage(item.url))"
                        :initial-index="block.index - 1"
                        preview-teleported
                        fit="contain"
                        class="answer-image"
                        :alt="block.image.caption || '聊天图片'"
                      />
                      <span class="image-index">图 {{ block.index }}</span>
                    </div>
                    <figcaption v-if="block.image.caption">{{ block.image.caption }}</figcaption>
                  </figure>
                </div>
                <div v-else-if="block.type === 'images'" class="images">
                  <figure
                    v-for="item in block.images"
                    :key="item.index"
                    class="image-item"
                  >
                    <div class="image-wrap">
                      <el-image
                        :src="sameOriginImage(item.image.url)"
                        :preview-src-list="message.images.map((image) => sameOriginImage(image.url))"
                        :initial-index="item.index - 1"
                        preview-teleported
                        fit="contain"
                        class="answer-image"
                        :alt="item.image.caption || '聊天图片'"
                      />
                      <span class="image-index">图 {{ item.index }}</span>
                    </div>
                    <figcaption v-if="item.image.caption">{{ item.image.caption }}</figcaption>
                  </figure>
                </div>
                <div v-else class="product-grid">
                  <AgentProductCardView
                    v-for="product in block.products"
                    :key="product.productId"
                    :product="product"
                    :busy="streaming"
                    @buy="buyProduct"
                  />
                </div>
              </template>
            </div>

            <p v-if="message.webOnly" class="web-only">本轮仅联网结果，知识库未命中</p>

            <div v-if="message.forms.length" class="form-list">
              <AgentFormCard
                v-for="form in message.forms"
                :key="form.formId"
                :form="form"
                :readonly="message.formsReadonly"
                :submitted="!!submittedForms[form.formId]"
                @submit="(values) => onFormSubmit(form, values)"
              />
            </div>

            <p v-if="message.usage" class="usage">{{ usageText(message.usage) }}</p>
            <p v-if="message.error" class="error">{{ message.error }}</p>
            <p v-if="message.stopped" class="stopped">已停止生成</p>
          </div>
        </div>
      </template>

      <div v-else-if="!visibleActions.length" class="welcome">
        <p class="greeting">你好，我是买小购。</p>
        <p>{{ intro }}</p>
        <p class="pending">可以问我产品使用、参数或售后问题。</p>

        <div class="suggestions">
          <p class="tip">你可以问：</p>
          <div class="chips">
            <button
              v-for="item in suggestions"
              :key="item"
              type="button"
              class="chip"
              :disabled="streaming"
              @click="sendMessage(item)"
            >
              {{ item }}
            </button>
          </div>
        </div>
      </div>

      <div v-if="activeAction" class="action-list">
        <AgentActionCard
          :key="activeAction.actionNo"
          :action="activeAction"
          @updated="onActionUpdated"
        />
      </div>

      <router-link
        v-if="unpaidOrders.length"
        :to="`/order/${unpaidOrders[0].id}`"
        class="pay-tip"
      >
        <span class="pay-tip-text">
          待支付：订单 {{ unpaidOrders[0].orderNo }}
          <template v-if="unpaidOrders.length > 1">等 {{ unpaidOrders.length }} 笔</template>
        </span>
        <span class="pay-tip-amount">¥{{ Number(unpaidOrders[0].totalAmount || 0).toFixed(2) }}</span>
        <span class="pay-tip-action">去支付 →</span>
      </router-link>
    </div>

    <div class="composer">
      <el-input
        v-model="input"
        type="textarea"
        :autosize="{ minRows: 2, maxRows: 5 }"
        resize="none"
        :disabled="streaming"
        placeholder="问问买小购，比如：打印机怎么装墨盒？"
        @keydown.enter.exact="onEnter"
      />
      <el-button type="primary" :loading="streaming" :disabled="!canSend" @click="sendMessage()">
        <el-icon><Promotion /></el-icon>
        <span>发送</span>
      </el-button>
    </div>

    <el-dialog v-model="settingsVisible" title="客服设置" width="420px" append-to-body>
      <div v-loading="settingsLoading" class="settings-body">
        <div class="settings-row">
          <div class="settings-text">
            <p class="settings-name">联网搜索</p>
            <p class="settings-desc">允许联网查询最新信息</p>
          </div>
          <el-switch v-model="preferences.webSearchEnabled" />
        </div>
        <div class="settings-row">
          <div class="settings-text">
            <p class="settings-name">流式输出</p>
            <p class="settings-desc">流式下发最终回复</p>
          </div>
          <el-switch v-model="preferences.streamEnabled" />
        </div>
      </div>
      <template #footer>
        <el-button @click="settingsVisible = false">取消</el-button>
        <el-button type="primary" :loading="settingsSaving" @click="saveSettings">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.agent-panel {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  background: var(--c-fill);
}

.window-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
  padding: 10px 14px;
  background: #fff;
  border-bottom: 1px solid var(--c-border);
}

.back-btn {
  display: none;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  color: var(--c-text-2);
  background: none;
  border: none;
  border-radius: 50%;
  cursor: pointer;
}

.back-btn:hover {
  background: var(--c-pink-tint);
  color: var(--c-pink);
}

.avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  flex: none;
  font-size: 18px;
  color: #fff;
  background: linear-gradient(135deg, var(--c-pink), var(--c-pink-hover));
  border-radius: var(--radius-sm);
}

.who {
  flex: 1;
  min-width: 0;
}

.name {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
}

.status {
  margin: 2px 0 0;
  font-size: 11px;
  color: var(--c-text-3);
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: none;
}

.session-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 320px;
  overflow-y: auto;
}

.session-row {
  display: flex;
  align-items: center;
  gap: 4px;
  padding-right: 4px;
  border-radius: var(--radius-sm);
}

.session-row:hover {
  background: var(--c-fill);
}

.session-row.active {
  background: var(--c-pink-tint);
}

.session-main {
  flex: 1;
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 6px 8px;
  border: none;
  background: none;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.session-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-count {
  flex: none;
  margin-left: auto;
  font-size: 11px;
  color: var(--c-text-3);
}

.messages {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  padding: 16px 14px;
}

.welcome {
  max-width: 560px;
  padding: 14px 16px;
  font-size: 14px;
  line-height: 1.7;
  color: var(--c-text);
  background: #fff;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
}

.action-list {
  margin-top: 4px;
}

.pay-tip {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 8px;
  padding: 8px 12px;
  font-size: 12px;
  color: #8a5a00;
  text-decoration: none;
  background: #fff8e6;
  border: 1px solid #ffe1a8;
  border-radius: var(--radius-sm);
}

.pay-tip-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pay-tip-amount {
  flex: none;
  font-weight: 600;
  color: var(--c-danger);
}

.pay-tip-action {
  flex: none;
  font-weight: 600;
  color: var(--c-pink);
}

.action-history-toggle {
  margin: 4px 0 2px;
  padding: 0;
  font-size: 12px;
  color: var(--c-text-3);
  background: none;
  border: none;
  cursor: pointer;
}

.action-history-toggle:hover {
  color: var(--c-pink);
}

.welcome p {
  margin: 0;
}

.greeting {
  margin-bottom: 6px !important;
  font-weight: 600;
}

.pending {
  margin-top: 8px !important;
  font-size: 12px;
  color: var(--c-text-3);
}

.suggestions {
  margin-top: 16px;
}

.tip {
  margin: 0 0 8px;
  font-size: 12px;
  color: var(--c-text-3);
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.chip {
  padding: 7px 12px;
  font-size: 12px;
  font-family: inherit;
  color: var(--c-pink);
  background: var(--c-pink-tint);
  border: none;
  border-radius: var(--radius-btn);
  cursor: pointer;
}

.chip:hover:not(:disabled) {
  background: var(--c-pink-soft);
}

.chip:disabled {
  color: var(--c-text-3);
  cursor: not-allowed;
}

.msg-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  margin-bottom: 12px;
}

.msg-row.mine {
  justify-content: flex-end;
}

.bot-avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  flex: none;
  font-size: 14px;
  color: #fff;
  background: linear-gradient(135deg, var(--c-pink), var(--c-pink-hover));
  border-radius: var(--radius-sm);
}

.bubble {
  max-width: 78%;
  min-width: 0;
  padding: 9px 12px;
  font-size: 14px;
  line-height: 1.65;
  color: var(--c-text);
  background: var(--c-pink-soft);
  border-radius: var(--radius-lg);
  overflow-wrap: anywhere;
}

.agent-bubble {
  /* 固定宽度：思考 / 执行条不随回答内容长短伸缩 */
  flex: none;
  width: calc(100% - 34px);
  max-width: 88%;
  background: #fff;
  border: 1px solid var(--c-border);
}

.answer {
  margin: 0;
  word-break: break-word;
}

.answer.plain {
  white-space: pre-wrap;
}

.markdown-body {
  line-height: 1.7;
}

.markdown-body :deep(p) {
  margin: 0 0 8px;
}

.markdown-body :deep(p:last-child) {
  margin-bottom: 0;
}

.markdown-body :deep(ul),
.markdown-body :deep(ol) {
  margin: 4px 0 8px;
  padding-left: 20px;
}

.markdown-body :deep(li) {
  margin: 2px 0;
}

.markdown-body :deep(strong) {
  font-weight: 600;
}

.markdown-body :deep(h1),
.markdown-body :deep(h2),
.markdown-body :deep(h3),
.markdown-body :deep(h4) {
  margin: 10px 0 6px;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.5;
}

.markdown-body :deep(code) {
  padding: 1px 4px;
  font-family: "JetBrains Mono", Consolas, monospace;
  font-size: 12px;
  background: var(--c-pink-tint);
  border-radius: var(--radius-xs);
}

.markdown-body :deep(pre) {
  margin: 8px 0;
  padding: 10px;
  overflow-x: auto;
  background: #f6f8fa;
  border-radius: var(--radius-sm);
}

.markdown-body :deep(pre code) {
  padding: 0;
  background: none;
}

.markdown-body :deep(blockquote) {
  margin: 8px 0;
  padding-left: 10px;
  color: var(--c-text-2);
  border-left: 3px solid var(--c-border);
}

.markdown-body :deep(a) {
  color: var(--c-pink);
}

.markdown-body :deep(hr) {
  margin: 10px 0;
  border: none;
  border-top: 1px solid var(--c-border);
}

.markdown-body :deep(table) {
  width: 100%;
  margin: 8px 0;
  font-size: 13px;
  border-collapse: collapse;
}

.markdown-body :deep(th),
.markdown-body :deep(td) {
  padding: 4px 6px;
  border: 1px solid var(--c-border);
}

.markdown-body :deep(img) {
  max-width: 100%;
  border-radius: var(--radius-xs);
}

.trace-box {
  min-width: 0;
  max-width: 100%;
  margin-bottom: 8px;
  padding-bottom: 6px;
  overflow: hidden;
  border-bottom: 1px dashed var(--c-border);
}

.trace-summary {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  min-width: 0;
  padding: 0;
  font-family: inherit;
  font-size: 11px;
  line-height: 1.5;
  color: var(--c-text-3);
  text-align: left;
  background: none;
  border: none;
  cursor: pointer;
}

.trace-icon {
  flex: none;
  font-size: 12px;
}

.trace-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trace-action {
  flex: none;
  color: var(--c-pink);
}

.trace-list {
  max-height: 200px;
  min-width: 0;
  max-width: 100%;
  margin-top: 6px;
  padding-right: 4px;
  padding-left: 2px;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior: contain;
}

.trace-line {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
  max-width: 100%;
  margin: 3px 0;
  font-size: 11px;
  line-height: 1.5;
  color: var(--c-text-3);
}

.trace-line.latest {
  color: var(--c-pink);
}

.trace-index {
  flex: none;
  width: 16px;
  color: var(--c-text-3);
}

.trace-detail {
  min-width: 0;
  max-width: 100%;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.images {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 12px;
  align-items: start;
  margin-top: 12px;
}

.image-inline {
  max-width: 520px;
  margin-top: 10px;
}

.image-inline .answer-image {
  height: 240px;
}

.image-item {
  min-width: 0;
  margin: 0;
}

.image-wrap {
  position: relative;
  width: 100%;
}

.image-index {
  position: absolute;
  top: 6px;
  left: 6px;
  padding: 2px 7px;
  font-size: 11px;
  line-height: 1.4;
  color: #fff;
  background: rgba(0, 0, 0, 0.55);
  border-radius: var(--radius-md);
}

.image-item figcaption {
  margin-top: 6px;
  font-size: 11px;
  line-height: 1.5;
  color: var(--c-text-3);
}

.answer-image {
  display: block;
  width: 100%;
  height: 280px;
  background: #fff;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-sm);
  cursor: zoom-in;
}

.answer-block {
  display: block;
}

/* 穿插在推荐理由之间的单张商品卡：固定窄卡宽，不拉满整行 */
.product-inline {
  width: 240px;
  max-width: 100%;
  margin: 10px 0 14px;
}

.product-grid {
  display: grid;
  /* 单张卡不再拉满整行（约 220px 宽）；多张自动排多列，最多 4 列 */
  grid-template-columns: repeat(auto-fit, minmax(180px, 220px));
  justify-content: start;
  gap: 10px;
  margin-top: 12px;
}

.web-only {
  margin: 8px 0 0;
  padding: 5px 8px;
  font-size: 11px;
  color: #b88230;
  background: #fff8e6;
  border-radius: var(--radius-xs);
}

.usage {
  margin: 8px 0 0;
  font-size: 10px;
  color: var(--c-text-3);
}

.error {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--c-danger);
}

.stopped {
  margin: 8px 0 0;
  font-size: 11px;
  color: var(--c-text-3);
}

.composer {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  flex: none;
  padding: 10px 14px 12px;
  background: #fff;
  border-top: 1px solid var(--c-border);
}

.composer .el-button span {
  margin-left: 4px;
}

.settings-body {
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding: 4px 2px;
}

.settings-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.settings-name {
  margin: 0;
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text);
}

.settings-desc {
  margin: 2px 0 0;
  font-size: 12px;
  color: var(--c-text-3);
}

@media (max-width: 820px) {
  .back-btn {
    display: inline-flex;
  }
}
</style>
