import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useHold } from './useHold'

/** 跑完停留：busy 由 true 變 false 後停留 ms 毫秒；一開始就不是 busy 不停留。 */
describe('useHold', () => {
  beforeEach(() => vi.useFakeTimers())
  afterEach(() => vi.useRealTimers())

  it('剛結束時停留 2 秒後放開', () => {
    const { result, rerender } = renderHook(({ busy }) => useHold(busy, 2000), { initialProps: { busy: true } })
    expect(result.current).toBe(false)
    rerender({ busy: false })
    expect(result.current).toBe(true)
    act(() => vi.advanceTimersByTime(1999))
    expect(result.current).toBe(true)
    act(() => vi.advanceTimersByTime(2))
    expect(result.current).toBe(false)
  })

  it('一開始就已結束（打開舊紀錄）不停留', () => {
    const { result } = renderHook(() => useHold(false, 2000))
    expect(result.current).toBe(false)
  })
})
