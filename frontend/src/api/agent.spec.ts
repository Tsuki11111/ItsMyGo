import { describe, expect, it } from 'vitest'
import { parseSessionUpdated } from './agent'

describe('parseSessionUpdated', () => {
  it('解析 session-updated 帧里的 sessionId', () => {
    const frame = 'event: session-updated\ndata: {"sessionId":"sess-1"}'
    expect(parseSessionUpdated(frame)).toBe('sess-1')
  })

  it('忽略 connected 帧与心跳注释', () => {
    expect(parseSessionUpdated('event: connected\ndata: ok')).toBeNull()
    expect(parseSessionUpdated(': ping')).toBeNull()
  })

  it('忽略坏 JSON 与缺少 sessionId 的数据', () => {
    expect(parseSessionUpdated('event: session-updated\ndata: not-json')).toBeNull()
    expect(parseSessionUpdated('event: session-updated\ndata: {}')).toBeNull()
  })
})
