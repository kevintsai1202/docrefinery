import { AnimatePresence, motion, useReducedMotion } from 'framer-motion'
import { Check, ChevronDown, Loader2, X } from 'lucide-react'
import { type ReactNode, useEffect, useRef } from 'react'
import { cn } from '@/lib/utils'
import { Narration } from './Narration'
import type { StepState } from './Pipeline'

/** 一個關卡（流程的一步）。 */
export interface FlowLane {
  key: string
  label: string
  state: StepState
  /** 完成後的一行成果，例如「42 塊」。 */
  detail?: ReactNode
  durationMs?: number
  /** 白話說明這一步在做什麼。 */
  caption?: string
  /** 關卡展開時呈現的資料（卡片、方塊、圖表）。 */
  content?: ReactNode
  /** 具象場景動畫：焦點關卡的場景放大顯示在關卡列下方的舞台。 */
  scene?: ReactNode
  /** 步驟旁白：這一關實際做的幾件事（帶真實數量），在舞台中間一句句講。 */
  narration?: string[]
  /** 承接來源：這一關的輸入來自哪一關的什麼成果，例如「解析：12/12 頁」。 */
  source?: string
}

const STATE_LABEL: Record<StepState, string> = { queued: '排隊中', running: '執行中', done: '完成', failed: '失敗', skipped: '略過' }

/** 耗時文字。 */
function duration(ms?: number): string | null {
  if (ms == null) return null
  return ms < 1000 ? `${ms} ms` : `${(ms / 1000).toFixed(1)} s`
}

/**
 * 橫向關卡流程：每一步是一欄、由左往右排。焦點關卡（選取的，否則執行中的）放寬並展開說明與資料，
 * 其他關卡收窄只留名稱與成果。關卡列與下方舞台都是固定高度（切換時版面不跳）：
 * 舞台左邊放焦點關卡的具象場景、右邊放它的實際資料。背景是向資料流方向漂移的向量粒子，有關卡執行中時才流動。
 * 結構維持 aria-label「處理流程」、li data-state、按鈕 aria-current，給 e2e 腳本使用。
 *
 * 收起（collapsed）：跑完後關卡列縮成一行小標籤、舞台收掉，顯示完成列（doneLabel、展開、actions），
 * 讓使用者知道已經完成、結果在下方。結構（ol／li／button）不變，點小標籤＝選該關（呼叫端據此展開）。
 */
export function FlowLanes({
  lanes,
  selected,
  onSelect,
  className,
  collapsed = false,
  doneLabel,
  onExpand,
  actions,
}: {
  lanes: FlowLane[]
  selected?: string
  onSelect?: (key: string) => void
  className?: string
  /** 收成完成列。 */
  collapsed?: boolean
  /** 完成列文字，例如「已完成，報告在下方」。 */
  doneLabel?: ReactNode
  /** 按「展開」。 */
  onExpand?: () => void
  /** 完成列右側的其他按鈕（例如重播）。 */
  actions?: ReactNode
}) {
  const running = lanes.some((l) => l.state === 'running')
  const focus = selected ?? lanes.find((l) => l.state === 'running')?.key
  const focusLane = lanes.find((l) => l.key === focus)
  const hasNarration = Boolean(focusLane?.narration?.length)
  return (
    <div className={cn('relative overflow-hidden rounded-xl', className)}>
      {!collapsed && <FlowParticles active={running} />}
      {collapsed && (
        <motion.div
          initial={{ opacity: 0, y: -6 }}
          animate={{ opacity: 1, y: 0 }}
          className="mb-1 flex flex-wrap items-center gap-2 rounded-xl border border-primary/30 bg-primary/5 px-3 py-2"
          role="status"
        >
          <span className="flex size-6 items-center justify-center rounded-full bg-primary text-primary-foreground">
            <Check className="size-4" />
          </span>
          <span className="text-sm font-medium">{doneLabel ?? '已完成'}</span>
          <span className="ml-auto flex items-center gap-2">
            {actions}
            {onExpand && (
              <button type="button" onClick={onExpand} className="inline-flex items-center gap-1 rounded-lg border px-2.5 py-1 text-xs hover:bg-muted">
                <ChevronDown className="size-3.5" />
                展開
              </button>
            )}
          </span>
        </motion.div>
      )}
      {/* 高度用 CSS 漸變；framer 的 layout 動畫是用縮放做過渡，文字會被拉大變形（2026-11-10 錄影發現） */}
      <ol
        className={cn('relative flex gap-2 overflow-x-auto p-1 transition-[height] duration-400 ease-in-out', collapsed ? 'h-11' : 'h-36')}
        aria-label="處理流程"
      >
        {lanes.map((l, i) => {
          const open = !collapsed && l.key === focus
          return (
            <li
              key={l.key}
              data-state={l.state}
              className={cn('flex transition-[flex-grow] duration-500 ease-out', collapsed ? 'min-w-0' : 'min-w-[5.5rem]', open ? 'grow-[3] basis-0' : 'grow basis-0')}
            >
              <button
                type="button"
                disabled={!onSelect}
                onClick={() => onSelect?.(l.key)}
                aria-current={selected === l.key ? 'step' : undefined}
                className={cn(
                  'relative flex w-full overflow-hidden rounded-xl border bg-card/80 text-left backdrop-blur-sm transition-colors outline-none',
                  collapsed ? 'items-center px-2 py-1' : 'flex-col gap-1.5 p-2.5',
                  onSelect && 'cursor-pointer hover:border-primary/50 focus-visible:ring-2 focus-visible:ring-ring',
                  l.state === 'running' && 'border-primary/60 shadow-[0_0_24px_-6px] shadow-primary/50',
                  l.state === 'skipped' && 'border-dashed opacity-60',
                  l.state === 'queued' && 'opacity-70',
                  open && 'bg-card',
                )}
              >
                {l.state === 'running' && <ScanLine />}
                <span className="flex items-center gap-1.5">
                  <StateDot state={l.state} index={i + 1} />
                  <span className="truncate text-sm font-medium" title={l.label}>{l.label}</span>
                </span>
                <span className={cn('text-xs text-muted-foreground', collapsed && 'sr-only')} aria-label={STATE_LABEL[l.state]}>
                  {l.state === 'done' || l.state === 'failed' ? (l.detail ?? STATE_LABEL[l.state]) : STATE_LABEL[l.state]}
                  {duration(l.durationMs) && <span className="ml-1 text-muted-foreground/70">{duration(l.durationMs)}</span>}
                </span>
                {open && l.caption && (
                  <motion.span initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ delay: 0.15 }} className="line-clamp-3 text-xs leading-relaxed text-foreground/80">
                    {l.caption}
                  </motion.span>
                )}
              </button>
            </li>
          )
        })}
      </ol>
      {/* 舞台：固定高度，切換關卡時版面不跳動。左邊具象場景、右邊這一關的實際資料（多時框內捲動）；都沒有時顯示說明 */}
      <AnimatePresence initial={false}>
      {!collapsed && (
      <motion.div
        key="stage"
        initial={{ height: 0, opacity: 0 }}
        animate={{ height: 288, opacity: 1 }}
        exit={{ height: 0, opacity: 0 }}
        transition={{ duration: 0.4, ease: 'easeInOut' }}
        className="relative mx-1 mt-2 overflow-hidden rounded-xl border bg-card/80 backdrop-blur-sm"
        aria-label="處理動畫"
      >
        <AnimatePresence mode="wait">
          <motion.div
            key={focus ?? 'none'}
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -10 }}
            transition={{ duration: 0.25 }}
            className={cn('grid h-full gap-3 p-3', stageColumns(Boolean(focusLane?.scene), hasNarration, Boolean(focusLane?.content)))}
          >
            {focusLane?.scene && <div className="flex min-h-0 items-center justify-center">{focusLane.scene}</div>}
            {hasNarration && <Narration steps={focusLane!.narration!} state={focusLane!.state} source={focusLane!.source} />}
            {focusLane?.content ? (
              <div className="min-h-0 overflow-y-auto pr-1">{focusLane.content}</div>
            ) : (
              !focusLane?.scene && !hasNarration && (
                <div className="flex items-center justify-center text-center text-sm text-muted-foreground">
                  {focusLane ? `${focusLane.label}：${focusLane.caption ?? ''}` : '點上方任一關，看這一步在做什麼'}
                </div>
              )
            )}
          </motion.div>
        </AnimatePresence>
      </motion.div>
      )}
      </AnimatePresence>
    </div>
  )
}

/**
 * 舞台的欄位配置（中寬以上才分欄）：場景（看見在做什麼）→ 旁白（怎麼做的）→ 實際資料（做出什麼），由左到右就是資料流向。
 * 三者不一定都有（排隊中的關卡沒有場景與資料），有幾欄分幾欄。
 */
function stageColumns(scene: boolean, narration: boolean, content: boolean): string {
  const n = [scene, narration, content].filter(Boolean).length
  if (n === 3) return 'md:grid-cols-[5fr_3fr_4fr]'
  if (n === 2) return scene ? 'md:grid-cols-[3fr_2fr]' : 'md:grid-cols-2'
  return 'grid-cols-1'
}

/** 關卡左上的狀態圓點（執行中有脈動光暈）。 */
function StateDot({ state, index }: { state: StepState; index: number }) {
  return (
    <span className="relative flex size-5 shrink-0 items-center justify-center">
      {state === 'running' && (
        <motion.span className="absolute inset-0 rounded-full bg-primary/40" animate={{ scale: [1, 1.8], opacity: [0.7, 0] }} transition={{ duration: 1.3, repeat: Infinity }} />
      )}
      <span
        className={cn(
          'relative flex size-5 items-center justify-center rounded-full border text-[10px] font-semibold',
          state === 'queued' && 'border-border text-muted-foreground',
          state === 'skipped' && 'border-dashed border-border text-muted-foreground',
          state === 'running' && 'border-primary bg-primary/15 text-primary',
          state === 'done' && 'border-primary bg-primary text-primary-foreground',
          state === 'failed' && 'border-destructive bg-destructive text-white',
        )}
      >
        {state === 'running' ? <Loader2 className="size-3 animate-spin" /> : state === 'done' ? <Check className="size-3" /> : state === 'failed' ? <X className="size-3" /> : index}
      </span>
    </span>
  )
}

/** 執行中關卡的掃描光：一道光由左掃到右，表示正在處理。 */
function ScanLine() {
  const reduce = useReducedMotion()
  if (reduce) return null
  return (
    <motion.span
      aria-hidden
      className="pointer-events-none absolute inset-y-0 w-16 bg-gradient-to-r from-transparent via-primary/15 to-transparent"
      animate={{ left: ['-4rem', '100%'] }}
      transition={{ duration: 1.8, repeat: Infinity, ease: 'linear' }}
    />
  )
}

/**
 * 背景向量粒子：小點緩慢漂浮，有關卡執行中時往右（資料流向）加速流動。
 * 用 2D canvas 自己畫（比 three.js 輕），顏色取主題的 --primary；減少動態效果時不畫。
 */
function FlowParticles({ active }: { active: boolean }) {
  const ref = useRef<HTMLCanvasElement>(null)
  const activeRef = useRef(active)
  activeRef.current = active
  const reduce = useReducedMotion()
  useEffect(() => {
    const canvas = ref.current
    const ctx = canvas?.getContext('2d')
    if (!canvas || !ctx || reduce) return
    // 粒子：位置 0～1 比例、大小、各自的速度
    const pts = Array.from({ length: 70 }, () => ({ x: Math.random(), y: Math.random(), r: 0.6 + Math.random() * 1.6, v: 0.3 + Math.random() }))
    let raf = 0
    let speed = 0
    const draw = () => {
      // 尺寸有變才重設畫布（每幀重設會重新配置記憶體）
      const w = canvas.clientWidth * devicePixelRatio
      const h = canvas.clientHeight * devicePixelRatio
      if (canvas.width !== w || canvas.height !== h) {
        canvas.width = w
        canvas.height = h
      }
      const color = getComputedStyle(canvas).color
      const target = activeRef.current ? 1 : 0.08
      speed += (target - speed) * 0.04
      // 閒置且已減速到底：畫完這幀後改為每 500ms 檢查一次，不再每幀重繪
      const idle = !activeRef.current && Math.abs(speed - target) < 0.005
      ctx.clearRect(0, 0, w, h)
      ctx.fillStyle = color
      for (const p of pts) {
        p.x += 0.0012 * p.v * speed
        p.y += Math.sin((p.x + p.v) * 12) * 0.0004
        if (p.x > 1) {
          p.x = 0
          p.y = Math.random()
        }
        ctx.globalAlpha = 0.15 + 0.35 * speed * p.v * 0.5
        ctx.beginPath()
        ctx.arc(p.x * w, p.y * h, p.r * devicePixelRatio, 0, Math.PI * 2)
        ctx.fill()
      }
      if (idle) timer = setTimeout(() => (raf = requestAnimationFrame(draw)), 500)
      else raf = requestAnimationFrame(draw)
    }
    let timer: ReturnType<typeof setTimeout> | undefined
    raf = requestAnimationFrame(draw)
    return () => {
      cancelAnimationFrame(raf)
      clearTimeout(timer)
    }
  }, [reduce])
  return <canvas ref={ref} aria-hidden className="pointer-events-none absolute inset-0 size-full text-primary" />
}
