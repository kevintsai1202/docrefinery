import { useCallback, useEffect, useState } from 'react'

/**
 * 重播計時：開始後 step 從 1 每隔 intervalMs 加 1，超過 total 自動結束（step 回到 null）。
 * 呼叫端用 step 把完整紀錄還原成「做到第幾步」來畫畫面。
 */
export function useReplay(total: number, intervalMs = 1600) {
  const [step, setStep] = useState<number | null>(null)
  useEffect(() => {
    if (step == null) return
    if (step > total) {
      setStep(null)
      return
    }
    const t = setTimeout(() => setStep((s) => (s == null ? null : s + 1)), intervalMs)
    return () => clearTimeout(t)
  }, [step, total, intervalMs])
  const start = useCallback(() => setStep(1), [])
  const stop = useCallback(() => setStep(null), [])
  return { step, playing: step != null, start, stop }
}
