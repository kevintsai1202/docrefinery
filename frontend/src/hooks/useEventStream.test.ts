import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useEventStream } from './useEventStream'

/** 假的 EventSource：記錄具名事件的監聽器，測試可手動送事件。 */
class FakeEventSource {
  static CLOSED = 2
  static instances: FakeEventSource[] = []
  readyState = 1
  onopen: (() => void) | null = null
  onerror: (() => void) | null = null
  onmessage: ((e: MessageEvent) => void) | null = null
  listeners: Record<string, ((e: MessageEvent) => void)[]> = {}
  readonly url: string

  constructor(url: string) {
    this.url = url
    FakeEventSource.instances.push(this)
  }

  addEventListener(name: string, fn: (e: MessageEvent) => void) {
    ;(this.listeners[name] ??= []).push(fn)
  }

  close() {
    this.readyState = FakeEventSource.CLOSED
  }

  /** 模擬後端送出具名事件。 */
  emit(name: string, data: string) {
    this.listeners[name]?.forEach((fn) => fn(new MessageEvent(name, { data })))
  }
}

describe('useEventStream', () => {
  beforeEach(() => {
    FakeEventSource.instances = []
    vi.stubGlobal('EventSource', FakeEventSource)
  })
  afterEach(() => vi.unstubAllGlobals())

  it('接收具名事件的 JSON，done 時關閉連線', () => {
    const { result } = renderHook(() => useEventStream<{ n: number }>('/api/x/events', 'run'))
    const es = FakeEventSource.instances[0]
    expect(es.url).toBe('/api/x/events')
    expect(result.current.status).toBe('connecting')

    act(() => es.emit('run', '{"n":1}'))
    expect(result.current.data).toEqual({ n: 1 })
    expect(result.current.status).toBe('open')

    // 不是指定名稱的事件不影響資料
    act(() => es.emit('timeline', '{"n":9}'))
    expect(result.current.data).toEqual({ n: 1 })

    act(() => es.emit('done', 'done'))
    expect(result.current.status).toBe('done')
    expect(es.readyState).toBe(FakeEventSource.CLOSED)
  })

  it('網址為 null 時不連線；卸載時關閉', () => {
    const { result, rerender, unmount } = renderHook(({ url }) => useEventStream(url, 'run'), {
      initialProps: { url: null as string | null },
    })
    expect(FakeEventSource.instances).toHaveLength(0)
    expect(result.current.status).toBe('idle')

    rerender({ url: '/api/y/events' })
    const es = FakeEventSource.instances[0]
    unmount()
    expect(es.readyState).toBe(FakeEventSource.CLOSED)
  })
})
