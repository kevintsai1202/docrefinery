import { useEffect, useRef, useState } from 'react'

/**
 * 「剛結束」停留：busy 由 true 變 false 時，回傳 true 持續 ms 毫秒，之後回 false。
 * 用在處理動畫跑完後先停留一下再收成完成列，讓最後一關的動畫看得到。
 * 一開始就不是 busy（例如打開已處理完的舊紀錄）不會停留。
 */
export function useHold(busy: boolean, ms = 2000): boolean {
  const [holding, setHolding] = useState(false)
  const prev = useRef(busy)
  useEffect(() => {
    if (prev.current && !busy) {
      setHolding(true)
      const t = setTimeout(() => setHolding(false), ms)
      prev.current = busy
      return () => clearTimeout(t)
    }
    prev.current = busy
    return undefined
  }, [busy, ms])
  return holding
}
