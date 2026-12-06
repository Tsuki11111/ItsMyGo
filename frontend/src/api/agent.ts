import { UNAUTHORIZED_EVENT, clearAuth, del, get, getToken, post, put } from './http'
import type {
  AgentActionView,
  AgentConversePayload,
  AgentHistoryView,
  AgentPreferences,
  AgentSessionView,
  AgentStreamEvent,
} from './types'

/**
 * 发一条消息并消费 SSE 事件流。
 *
 * 用 fetch 而不是 EventSource：这里的事件流只属于本次 POST 调用，
 * 且 POST 可以带 Authorization，不需要把 token 放进 URL。
 */
export async function streamAgentMessage(
  payload: AgentConversePayload,
  onEvent: (event: AgentStreamEvent) => void,
  signal?: AbortSignal,
): Promise<void> {
  const token = getToken()
  const response = await fetch('/api/agent/converse', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: JSON.stringify(payload),
    signal,
  })

  if (response.status === 401) {
    clearAuth()
    window.dispatchEvent(new Event(UNAUTHORIZED_EVENT))
    throw new Error('登录已过期，请重新登录')
  }

  const contentType = response.headers.get('content-type') || ''
  if (!response.ok || !contentType.includes('text/event-stream')) {
    const body = await response.json().catch(() => null)
    throw new Error(body?.message || '客服服务暂时不可用')
  }
  if (!response.body) {
    throw new Error('当前浏览器不支持流式响应')
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''

  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n')
      let boundary = buffer.indexOf('\n\n')
      while (boundary >= 0) {
        const frame = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + 2)
        handleFrame(frame, onEvent)
        boundary = buffer.indexOf('\n\n')
      }
    }
    buffer += decoder.decode()
    if (buffer.trim()) {
      handleFrame(buffer, onEvent)
    }
  } finally {
    reader.releaseLock()
  }
}

export function stopAgent(sessionId: string, runId: string): Promise<boolean> {
  return post<boolean>('/agent/stop', { sessionId, runId })
}

/**
 * 订阅「会话有更新」事件（D61）：回访等后台写入会话后，Java 只推一个
 * `session-updated` 信号（带 sessionId），前端收到后自己刷新对应会话。
 * 与对话流一样用 fetch（可以带 Authorization），断线重连由调用方控制。
 */
export async function subscribeAgentEvents(
  onSessionUpdated: (sessionId: string) => void,
  signal?: AbortSignal,
): Promise<void> {
  const token = getToken()
  const response = await fetch('/api/agent/events', {
    headers: {
      Accept: 'text/event-stream',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    signal,
  })

  if (response.status === 401) {
    clearAuth()
    window.dispatchEvent(new Event(UNAUTHORIZED_EVENT))
    throw new Error('登录已过期，请重新登录')
  }
  if (!response.ok || !response.body) {
    throw new Error('会话事件订阅失败')
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''

  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n')
      let boundary = buffer.indexOf('\n\n')
      while (boundary >= 0) {
        const frame = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + 2)
        const sessionId = parseSessionUpdated(frame)
        if (sessionId) onSessionUpdated(sessionId)
        boundary = buffer.indexOf('\n\n')
      }
    }
  } finally {
    reader.releaseLock()
  }
}

/** 只认 session-updated 帧；connected 与心跳注释都忽略 */
export function parseSessionUpdated(frame: string): string | null {
  let event = ''
  const dataLines: string[] = []
  for (const line of frame.split('\n')) {
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trimStart())
    }
  }
  if (event !== 'session-updated' || dataLines.length === 0) return null
  try {
    const data = JSON.parse(dataLines.join('\n'))
    return typeof data.sessionId === 'string' ? data.sessionId : null
  } catch {
    return null
  }
}

export function fetchAgentHistory(
  sessionId: string,
  limit = 20,
): Promise<AgentHistoryView> {
  return get<AgentHistoryView>('/agent/history', { sessionId, limit })
}

/** 当前用户的历史会话（跨设备）；agent 和 Java 都会按用户过滤 */
export function fetchAgentSessions(limit = 20): Promise<AgentSessionView[]> {
  return get<AgentSessionView[]>('/agent/sessions', { limit })
}

/** 删除会话（不可恢复）；正在回复中的会话后端会返回 429 */
export function deleteAgentSession(sessionId: string): Promise<boolean> {
  return del<boolean>(`/agent/sessions/${encodeURIComponent(sessionId)}`)
}

/** 某个会话里的待确认 / 已执行动作（刷新页面后卡片也能恢复） */
export function fetchAgentActions(sessionId: string): Promise<AgentActionView[]> {
  return get<AgentActionView[]>('/agent/actions', { sessionId })
}

/** 客服设置：没保存过时后端返回默认值（推广关 / 联网开 / 流式关） */
export function fetchAgentPreferences(): Promise<AgentPreferences> {
  return get<AgentPreferences>('/agent/preferences')
}

/** 客服设置：三个开关全量覆盖 */
export function saveAgentPreferences(prefs: AgentPreferences): Promise<AgentPreferences> {
  return put<AgentPreferences>('/agent/preferences', prefs)
}

export function confirmAgentAction(actionNo: string): Promise<AgentActionView> {
  return post<AgentActionView>(`/agent/actions/${encodeURIComponent(actionNo)}/confirm`)
}

export interface AgentOrderDraftPayload {
  addressId: number
  items: Array<{ productId: number; skuId: number; quantity: number }>
}

/** 修改待确认的下单草稿（地址/数量）；确认后不能再改 */
export function updateAgentOrderDraft(
  actionNo: string,
  payload: AgentOrderDraftPayload,
): Promise<AgentActionView> {
  return put<AgentActionView>(`/agent/actions/${encodeURIComponent(actionNo)}/order-draft`, payload)
}

/** 已取消/已过期的下单草稿重新生成待确认卡片 */
export function reprepareAgentOrder(actionNo: string): Promise<AgentActionView> {
  return post<AgentActionView>(`/agent/actions/${encodeURIComponent(actionNo)}/reprepare`)
}

export function cancelAgentAction(actionNo: string): Promise<AgentActionView> {
  return post<AgentActionView>(`/agent/actions/${encodeURIComponent(actionNo)}/cancel`)
}

function handleFrame(frame: string, onEvent: (event: AgentStreamEvent) => void) {
  let event = ''
  const dataLines: string[] = []

  for (const line of frame.split('\n')) {
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trimStart())
    }
  }

  if (!event || dataLines.length === 0) return
  try {
    const data = JSON.parse(dataLines.join('\n'))
    onEvent({ type: event, ...data } as AgentStreamEvent)
  } catch {
    // 忽略无法解析的帧，不要让整条流崩掉
  }
}
