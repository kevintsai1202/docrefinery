import { motion } from 'framer-motion'
import { Check, Loader2, X } from 'lucide-react'
import type { ReactNode } from 'react'
import { cn } from '@/lib/utils'

/** 步驟狀態：排隊、執行中、完成、失敗、略過。 */
export type StepState = 'queued' | 'running' | 'done' | 'failed' | 'skipped'

/** 流水線的一個步驟。 */
export interface PipelineStep {
  key: string
  label: string
  state: StepState
  /** 完成後的成果摘要，例如「42 塊」。 */
  detail?: ReactNode
  /** 耗時（毫秒）。 */
  durationMs?: number
}

const STATE_LABEL: Record<StepState, string> = {
  queued: '排隊中',
  running: '執行中',
  done: '完成',
  failed: '失敗',
  skipped: '略過',
}

/** 耗時的顯示文字。 */
function duration(ms?: number): string | null {
  if (ms == null) return null
  return ms < 1000 ? `${ms} ms` : `${(ms / 1000).toFixed(1)} s`
}

/**
 * 處理流水線（解析 → 切塊 → … 或查詢的各步驟）：每步一個節點，以連線串起。
 * 執行中的節點有脈動光暈、連線有流動的光點，讓使用者看到「資料正在流過」；完成的節點顯示成果與耗時。
 *
 * @param onSelect 點選某步驟（展開明細）；不給則不可點
 */
export function Pipeline({
  steps,
  selected,
  onSelect,
  className,
}: {
  steps: PipelineStep[]
  selected?: string
  onSelect?: (key: string) => void
  className?: string
}) {
  /** 步驟多時（文件處理有 8 步）縮小節點，避免超出寬度。 */
  const compact = steps.length > 7
  return (
    <ol className={cn('flex items-start overflow-x-auto pb-1', className)} aria-label="處理流程">
      {steps.map((s, i) => (
        <li key={s.key} className={cn('flex items-start', i < steps.length - 1 && 'flex-1')} data-state={s.state}>
          <button
            type="button"
            disabled={!onSelect}
            onClick={() => onSelect?.(s.key)}
            aria-current={selected === s.key ? 'step' : undefined}
            className={cn(
              'group flex shrink-0 flex-col items-center gap-1.5 rounded-lg p-1 text-center outline-none',
              compact ? 'w-[4.5rem]' : 'w-24',
              onSelect && 'cursor-pointer hover:bg-muted/60 focus-visible:ring-2 focus-visible:ring-ring',
              selected === s.key && 'bg-muted',
            )}
          >
            <StepNode state={s.state} />
            <span className={cn('font-medium leading-tight', compact ? 'text-xs' : 'text-sm')}>{s.label}</span>
            <span className="text-xs text-muted-foreground" aria-label={STATE_LABEL[s.state]}>
              {s.state === 'done' || s.state === 'failed' ? (s.detail ?? STATE_LABEL[s.state]) : STATE_LABEL[s.state]}
            </span>
            {duration(s.durationMs) && <span className="text-[11px] text-muted-foreground/80">{duration(s.durationMs)}</span>}
          </button>
          {i < steps.length - 1 && <Connector active={s.state === 'running' || steps[i + 1].state === 'running'} done={s.state === 'done'} />}
        </li>
      ))}
    </ol>
  )
}

/** 步驟節點的圓形圖示。 */
function StepNode({ state }: { state: StepState }) {
  return (
    <span className="relative flex size-9 items-center justify-center">
      {state === 'running' && (
        <motion.span
          className="absolute inset-0 rounded-full bg-primary/30"
          animate={{ scale: [1, 1.5], opacity: [0.6, 0] }}
          transition={{ duration: 1.4, repeat: Infinity, ease: 'easeOut' }}
        />
      )}
      <span
        className={cn(
          'relative flex size-9 items-center justify-center rounded-full border-2 transition-colors',
          state === 'queued' && 'border-border bg-background text-muted-foreground',
          state === 'running' && 'border-primary bg-primary/10 text-primary',
          state === 'done' && 'border-primary bg-primary text-primary-foreground',
          state === 'failed' && 'border-destructive bg-destructive text-white',
          state === 'skipped' && 'border-dashed border-border bg-background text-muted-foreground',
        )}
      >
        {state === 'running' && <Loader2 className="size-4 animate-spin" />}
        {state === 'done' && <Check className="size-4" />}
        {state === 'failed' && <X className="size-4" />}
      </span>
    </span>
  )
}

/** 步驟之間的連線；資料流經時有光點移動。 */
function Connector({ active, done }: { active: boolean; done: boolean }) {
  return (
    <span className="relative mt-[22px] h-0.5 min-w-4 flex-1 overflow-hidden rounded bg-border" aria-hidden>
      {done && <span className="absolute inset-0 bg-primary/60" />}
      {active && (
        <motion.span
          className="absolute top-0 h-full w-3 rounded bg-primary"
          animate={{ left: ['-12px', '100%'] }}
          transition={{ duration: 0.9, repeat: Infinity, ease: 'linear' }}
        />
      )}
    </span>
  )
}
