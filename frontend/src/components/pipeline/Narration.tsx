import { motion } from 'framer-motion'
import { Check, CornerDownRight, Loader2 } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { cn } from '@/lib/utils'
import type { StepState } from './Pipeline'

/** 旁白裡一句話的狀態。 */
export type NarrationState = 'done' | 'active' | 'pending'

/**
 * 每一句旁白的狀態：關卡完成＝全部完成；執行中＝走到第 tick 句（之前完成、這句進行中、之後未開始，
 * 走到底就停在最後一句）；其他（排隊、略過、失敗）＝全部未開始。
 *
 * @param n     句數
 * @param state 關卡狀態
 * @param tick  執行中已經走了幾句（0 起算）
 */
export function narrationStates(n: number, state: StepState, tick: number): NarrationState[] {
  if (state === 'done') return Array.from({ length: n }, () => 'done' as const)
  if (state !== 'running') return Array.from({ length: n }, () => 'pending' as const)
  const at = Math.min(tick, n - 1)
  return Array.from({ length: n }, (_, i) => (i < at ? 'done' : i === at ? 'active' : 'pending'))
}

/**
 * 步驟旁白：把一關拆成幾句白話，說明這一步實際做了哪些處理（句子裡帶真實數量）。
 * 執行中時一句句往下走（依時間推進，是解說節奏、不是後端回報的進度），走到最後一句就停住等這一關結束；
 * 完成後全部打勾。最上面一行是「承接」：這一關的輸入來自哪一關的什麼成果，讓各關串成一條資料流。
 *
 * @param steps  旁白句子
 * @param state  關卡狀態
 * @param source 承接來源，例如「解析：12/12 頁」
 * @param stepMs 每句停留多久（毫秒）
 */
export function Narration({ steps, state, source, stepMs = 900 }: { steps: string[]; state: StepState; source?: string; stepMs?: number }) {
  const [tick, setTick] = useState(0)
  // 句子內容或狀態換了就從頭講；只比對句數（句子裡的數量會隨進度更新，不該因此重講）
  const count = steps.length
  useEffect(() => {
    setTick(0)
    if (state !== 'running') return
    const timer = setInterval(() => setTick((t) => (t < count - 1 ? t + 1 : t)), stepMs)
    return () => clearInterval(timer)
  }, [state, count, stepMs])
  const states = narrationStates(count, state, tick)
  // 句子多到要捲動時（例如檢索有八九層），讓進行中的那一句保持在框內；只捲這個框，不動整頁
  const box = useRef<HTMLDivElement>(null)
  const at = states.indexOf('active')
  useEffect(() => {
    const el = box.current
    const li = el?.querySelector<HTMLElement>('li[data-state="active"]')
    if (!el || !li || el.scrollHeight <= el.clientHeight) return
    el.scrollTo?.({ top: li.offsetTop - el.clientHeight / 2, behavior: 'smooth' })
  }, [at])
  return (
    <div ref={box} className="relative flex min-h-0 flex-col gap-2 overflow-y-auto pr-1">
      {source && (
        <motion.p
          initial={{ opacity: 0, x: -16 }}
          animate={{ opacity: 1, x: 0 }}
          transition={{ type: 'spring', stiffness: 240, damping: 24 }}
          className="flex items-start gap-1 rounded-md bg-primary/8 px-2 py-1 text-[11px] text-muted-foreground"
        >
          <CornerDownRight className="mt-0.5 size-3 shrink-0 text-primary" />
          <span className="shrink-0">承接</span>
          <span className="min-w-0 font-medium text-foreground/80">{source}</span>
        </motion.p>
      )}
      <ol className="space-y-1.5" aria-label="步驟說明">
        {steps.map((text, i) => (
          <li key={i} data-state={states[i]} className={cn('flex items-start gap-1.5 text-xs leading-relaxed transition-opacity duration-300', states[i] === 'pending' && 'opacity-45')}>
            <span
              className={cn(
                'mt-0.5 flex size-4 shrink-0 items-center justify-center rounded-full border text-[9px] font-semibold',
                states[i] === 'done' && 'border-primary bg-primary text-primary-foreground',
                states[i] === 'active' && 'border-primary text-primary',
                states[i] === 'pending' && 'border-border text-muted-foreground',
              )}
            >
              {states[i] === 'done' ? <Check className="size-2.5" /> : states[i] === 'active' ? <Loader2 className="size-2.5 animate-spin" /> : i + 1}
            </span>
            <span className={cn(states[i] === 'active' && 'font-medium text-foreground')}>{text}</span>
          </li>
        ))}
      </ol>
    </div>
  )
}
