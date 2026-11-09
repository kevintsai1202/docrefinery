import { AnimatePresence, motion } from 'framer-motion'
import { Database, FileText, Network, Sparkles } from 'lucide-react'
import { FlowLanes, type FlowLane } from '@/components/pipeline/FlowLanes'
import { AnalyzeScene, EnrichScene, ExpandScene, StrategyScene } from '@/components/pipeline/queryScenes'
import { VectorSearchScene } from '@/components/pipeline/scenes'
import type { RunView } from '@/lib/query'
import { cn } from '@/lib/utils'
import { type StageKey, stages } from './flow'
import { expandFocus, type FunnelStep, LANE_CAPTION, type LaneCard, laneCards, retrieveFunnel } from './lanes'

/**
 * 查詢的橫向關卡：每關說明 RAG 這一步在做什麼，並用實際資料做動畫——
 * 區塊依相似度排出、被篩掉的淡出；文件卡從左邊飛進；表格事實與圖譜連線亮起；
 * 來源碎片匯聚成段落（LLM 重組）；最後長條依數據長出（圖表重生）。
 *
 * @param expanding 重播的「擴展來源」格（同一個後端步驟，畫面上另給一關）
 */
export function QueryFlow({ view, selected, onSelect, expanding }: { view: RunView | null; selected?: string; onSelect?: (k: StageKey) => void; expanding?: boolean }) {
  const base = stages(view)
  const lanes: FlowLane[] = (expanding ? expandFocus(base) : base).map((s) => {
    const key = s.key as StageKey
    const cards = laneCards(key, view)
    return { ...s, caption: LANE_CAPTION[key], content: <LaneContent stage={key} cards={cards} funnel={key === 'retrieve' ? retrieveFunnel(view) : []} running={s.state === 'running'} />,
      scene: sceneOf(key, cards, s.state === 'running', view) }
  })
  return <FlowLanes lanes={lanes} selected={selected} onSelect={onSelect as (k: string) => void} />
}

/** 每一關的具象場景：理解（拆詞＋類型章）、策略（路線分岔）、檢索（向量點雲）、擴展（區塊長成文件）、關聯（資料庫＋圖譜匯入）、整理（LLM 重組）、報告（圖表重生）。 */
function sceneOf(key: StageKey, cards: LaneCard[], running: boolean, view: RunView | null) {
  if (cards.length === 0) return undefined
  if (key === 'analyze') return <AnalyzeScene running={running} question={view?.run.question ?? ''} type={cards[0].title} />
  if (key === 'strategy') return <StrategyScene running={running} strategy={cards[0].title} />
  if (key === 'expand') return <ExpandScene running={running} docs={cards.map((c) => c.title)} />
  if (key === 'enrich') {
    const g = cards.find((c) => c.id === 'graph')?.sub?.match(/\d+/)?.[0]
    return <EnrichScene running={running} facts={cards.some((c) => c.id === 'facts')} graph={Number(g ?? 0)} />
  }
  if (key === 'retrieve') return <VectorSearchScene running={running} hits={cards.filter((c) => c.score != null).length} />
  if (key === 'generate') return <div className="w-full max-w-md"><Reassemble cards={cards} /></div>
  if (key === 'report') return <div className="w-full max-w-md"><ChartRebirth card={cards[0]} /></div>
  return undefined
}

/** 依關卡挑選資料動畫。 */
function LaneContent({ stage, cards, funnel, running }: { stage: StageKey; cards: LaneCard[]; funnel: FunnelStep[]; running: boolean }) {
  if (cards.length === 0) return running ? <Thinking /> : null
  switch (stage) {
    case 'retrieve':
      return (
        <>
          {funnel.length > 0 && <Funnel steps={funnel} />}
          <RetrieveCards cards={cards} delay={funnel.length * 0.35} />
        </>
      )
    case 'enrich':
      return <EnrichLinks cards={cards} />
    case 'generate':
    case 'report':
      return <FlyInCards cards={cards} icon={<Sparkles className="size-3.5" />} />
    default:
      return <FlyInCards cards={cards} icon={stage === 'expand' ? <FileText className="size-3.5" /> : <Sparkles className="size-3.5" />} />
  }
}

/** 執行中但資料還沒回來：三個跳動的點。 */
function Thinking() {
  return (
    <span className="flex gap-1 py-2" aria-label="處理中">
      {[0, 1, 2].map((i) => (
        <motion.span key={i} className="size-1.5 rounded-full bg-primary" animate={{ y: [0, -5, 0] }} transition={{ duration: 0.8, repeat: Infinity, delay: i * 0.15 }} />
      ))}
    </span>
  )
}

/** 資料卡從左邊（前一關）飛進來、依序落位。 */
function FlyInCards({ cards, icon }: { cards: LaneCard[]; icon: React.ReactNode }) {
  return (
    <ul className="space-y-1.5">
      {cards.map((c, i) => (
        <motion.li
          key={c.id}
          initial={{ opacity: 0, x: -60, scale: 0.9 }}
          animate={{ opacity: 1, x: 0, scale: 1 }}
          transition={{ delay: i * 0.12, type: 'spring', stiffness: 220, damping: 22 }}
          className="flex items-center gap-2 rounded-lg border bg-background/80 px-2 py-1.5 text-xs"
        >
          <span className="text-primary">{icon}</span>
          <span className="min-w-0 flex-1 truncate font-medium">{c.title}</span>
          {c.sub && <span className="shrink-0 text-muted-foreground">{c.sub}</span>}
        </motion.li>
      ))}
    </ul>
  )
}

/** 檢索漏斗：每層一條，寬度依留下的比例收窄，由上往下依序出現，看得出候選怎麼一層層變少。 */
function Funnel({ steps }: { steps: FunnelStep[] }) {
  const max = Math.max(...steps.map((s) => s.in), 1)
  return (
    <ol className="space-y-1" aria-label="檢索漏斗">
      {steps.map((s, i) => (
        <motion.li key={s.step} initial={{ opacity: 0, x: -20 }} animate={{ opacity: 1, x: 0 }} transition={{ delay: i * 0.35 }} className="flex items-center gap-2 text-[11px]">
          <span className="w-16 shrink-0 text-muted-foreground">{s.label}</span>
          <span className="relative h-3 flex-1">
            <span className="absolute inset-y-0 left-0 rounded-sm bg-muted" style={{ width: `${(s.in / max) * 100}%` }} />
            <motion.span className="absolute inset-y-0 left-0 rounded-sm bg-primary/70" initial={{ width: `${(s.in / max) * 100}%` }} animate={{ width: `${Math.max(2, (s.out / max) * 100)}%` }} transition={{ delay: i * 0.35 + 0.2, duration: 0.5 }} />
          </span>
          <span className="w-16 shrink-0 text-right font-mono">{s.in}→{s.out}</span>
        </motion.li>
      ))}
    </ol>
  )
}

/** 檢索：漏斗最後留下的區塊依分數飛入、分數條長出；沒直接送進回答的（改用摘要）稍後變淡並劃線。 */
function RetrieveCards({ cards, delay = 0 }: { cards: LaneCard[]; delay?: number }) {
  return (
    <ul className="space-y-1.5">
      <AnimatePresence>
        {cards.map((c, i) => (
          <motion.li
            key={c.id}
            layout
            initial={{ opacity: 0, x: -50 }}
            animate={{ opacity: c.dropped ? 0.35 : 1, x: 0 }}
            transition={{ delay: delay + i * 0.1, opacity: { delay: delay + (c.dropped ? 0.9 : 0) + i * 0.1 } }}
            className="rounded-lg border bg-background/80 px-2 py-1.5 text-xs"
          >
            <div className={cn('flex items-center gap-2', c.dropped && 'line-through decoration-muted-foreground')}>
              <span className="min-w-0 flex-1 truncate">{c.title}</span>
              {c.score != null && <span className="shrink-0 font-mono text-muted-foreground">{c.score.toFixed(2)}</span>}
            </div>
            {c.sub && <div className="truncate text-[11px] text-muted-foreground">{c.sub}</div>}
            {c.score != null && (
              <div className="mt-1 h-1 overflow-hidden rounded-full bg-muted">
                <motion.div className={cn('h-full rounded-full', c.dropped ? 'bg-muted-foreground' : 'bg-primary')} initial={{ width: 0 }} animate={{ width: `${Math.max(4, c.score * 100)}%` }} transition={{ delay: delay + 0.2 + i * 0.1, duration: 0.6 }} />
              </div>
            )}
          </motion.li>
        ))}
      </AnimatePresence>
      {cards.some((c) => c.dropped) && (
        <motion.li initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ delay: delay + 1.4 }} className="text-[11px] text-muted-foreground">
          劃線的區塊因 token 預算，改用所屬章節摘要送進回答
        </motion.li>
      )}
    </ul>
  )
}

/** 關聯：資料庫（表格事實）與圖譜兩張卡，中間連線由左往右描出。 */
function EnrichLinks({ cards }: { cards: LaneCard[] }) {
  return (
    <div className="flex items-stretch gap-1">
      {cards.map((c, i) => (
        <div key={c.id} className="flex flex-1 items-center gap-1">
          {i > 0 && (
            <svg viewBox="0 0 40 10" className="h-3 w-8 shrink-0 text-primary" aria-hidden>
              <motion.path d="M0 5 H40" stroke="currentColor" strokeWidth="2" strokeDasharray="4 3" fill="none" initial={{ pathLength: 0 }} animate={{ pathLength: 1 }} transition={{ delay: 0.5, duration: 0.6 }} />
            </svg>
          )}
          <motion.div
            initial={{ opacity: 0, scale: 0.6 }}
            animate={{ opacity: 1, scale: 1 }}
            transition={{ delay: i * 0.5, type: 'spring' }}
            className="flex-1 rounded-lg border bg-background/80 p-2 text-xs"
          >
            <div className="flex items-center gap-1.5 font-medium">
              {c.id === 'facts' ? <Database className="size-3.5 text-primary" /> : <Network className="size-3.5 text-primary" />}
              {c.title}
            </div>
            {c.sub && <div className="mt-0.5 text-[11px] text-muted-foreground">{c.sub}</div>}
          </motion.div>
        </div>
      ))}
    </div>
  )
}

/** LLM 重組：四散的資料碎片往中間匯聚，融合成段落（閃動的文字列），再浮現引用數。 */
function Reassemble({ cards }: { cards: LaneCard[] }) {
  const shards = Array.from({ length: 8 }, (_, i) => i)
  return (
    <div className="relative h-24 overflow-hidden rounded-lg border bg-background/80 p-2">
      {shards.map((i) => (
        <motion.span
          key={i}
          className="absolute h-1.5 w-6 rounded-full bg-primary/60"
          initial={{ left: `${(i * 37) % 90}%`, top: `${(i * 53) % 80}%`, opacity: 0.9 }}
          animate={{ left: '40%', top: '35%', opacity: 0 }}
          transition={{ duration: 0.9, delay: i * 0.06, ease: 'easeIn' }}
        />
      ))}
      <motion.div initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ delay: 1 }} className="space-y-1.5">
        {[92, 78, 85, 50].map((w, i) => (
          <motion.div key={i} className="h-1.5 rounded-full bg-gradient-to-r from-primary/50 via-primary/20 to-primary/50 bg-[length:200%_100%]" style={{ width: `${w}%` }} animate={{ backgroundPositionX: ['0%', '200%'] }} transition={{ duration: 2, repeat: Infinity, ease: 'linear' }} />
        ))}
        <div className="flex items-center gap-1 pt-1 text-xs font-medium">
          <Sparkles className="size-3.5 text-primary" /> {cards[0].title}
        </div>
      </motion.div>
    </div>
  )
}

/** 圖表重生：數字從上方（資料庫）落下，長條依序長出。 */
function ChartRebirth({ card }: { card: LaneCard }) {
  const bars = [0.45, 0.7, 0.55, 0.9, 0.65]
  return (
    <div className="rounded-lg border bg-background/80 p-2">
      <div className="flex h-16 items-end gap-1.5">
        {bars.map((h, i) => (
          <div key={i} className="relative flex h-full flex-1 items-end">
            <motion.span className="absolute left-1/2 size-1.5 -translate-x-1/2 rounded-full bg-primary" initial={{ top: '-10%', opacity: 1 }} animate={{ top: `${(1 - h) * 100}%`, opacity: 0 }} transition={{ delay: i * 0.15, duration: 0.5, ease: 'easeIn' }} />
            <motion.div className="w-full rounded-t bg-primary/70" initial={{ height: 0 }} animate={{ height: `${h * 100}%` }} transition={{ delay: 0.45 + i * 0.15, type: 'spring', stiffness: 120, damping: 14 }} />
          </div>
        ))}
      </div>
      <div className="mt-1.5 text-xs font-medium">{card.title}</div>
      {card.sub && <div className="text-[11px] text-muted-foreground">{card.sub}</div>}
    </div>
  )
}
