import { AnimatePresence, motion } from 'framer-motion'
import { Database, FileText, Network, Sparkles } from 'lucide-react'
import { FlowLanes, type FlowLane } from '@/components/pipeline/FlowLanes'
import { AnalyzeScene, EnrichScene, ExpandScene, GenerateScene, ReportScene, StrategyScene } from '@/components/pipeline/queryScenes'
import { VectorSearchScene } from '@/components/pipeline/scenes'
import type { RunView } from '@/lib/query'
import { cn } from '@/lib/utils'
import { type StageKey, stages } from './flow'
import { LiveList } from '@/components/pipeline/LiveList'
import { expandFocus, type FunnelStep, LANE_CAPTION, type LaneCard, laneCards, laneDetails, laneNarration, laneSource, retrieveFunnel } from './lanes'

/**
 * 查詢的橫向關卡：每關說明 RAG 這一步在做什麼，並用實際資料做動畫——
 * 區塊依相似度排出、被篩掉的淡出；文件卡從左邊飛進；表格事實與圖譜連線亮起；
 * 來源碎片匯聚成段落（LLM 重組）；最後長條依數據長出（圖表重生）。
 *
 * @param expanding 重播的「擴展來源」格（同一個後端步驟，畫面上另給一關）
 */
export function QueryFlow({ view, selected, onSelect, expanding, collapse }: {
  view: RunView | null
  selected?: string
  onSelect?: (k: StageKey) => void
  expanding?: boolean
  /** 跑完後收成完成列（FlowLanes 的 collapsed／doneLabel／onExpand／actions）。 */
  collapse?: Pick<React.ComponentProps<typeof FlowLanes>, 'collapsed' | 'doneLabel' | 'onExpand' | 'actions'>
}) {
  const base = stages(view)
  const shown = expanding ? expandFocus(base) : base
  const lanes: FlowLane[] = shown.map((s) => {
    const key = s.key as StageKey
    const cards = laneCards(key, view)
    // 排隊、略過的關卡還沒有自己的資料：旁白只說這一關會做什麼，不顯示承接來源
    const live = s.state === 'running' || s.state === 'done' || s.state === 'failed'
    return { ...s, caption: LANE_CAPTION[key],
      content: <LaneContent stage={key} cards={cards} details={laneDetails(key, view)} funnel={key === 'retrieve' ? retrieveFunnel(view) : []} running={s.state === 'running'} />,
      scene: sceneOf(key, cards, s.state === 'running', view),
      narration: laneNarration(key, live ? view : null),
      source: live ? laneSource(shown, key, view) : undefined }
  })
  return <FlowLanes lanes={lanes} selected={selected} onSelect={onSelect as (k: string) => void} {...collapse} />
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
  if (key === 'generate') return <GenerateScene running={running} citations={Number(cards[0].title.match(/\d+/)?.[0] ?? 0)} />
  if (key === 'report') return <ReportScene running={running} ok={cards[0].title === '圖文報告'} />
  return undefined
}

/** 依關卡挑選資料動畫。 */
function LaneContent({ stage, cards, details, funnel, running }: { stage: StageKey; cards: LaneCard[]; details: LaneCard[]; funnel: FunnelStep[]; running: boolean }) {
  if (cards.length === 0) return running ? <Thinking /> : null
  return (
    <div className="space-y-2.5">
      <LaneCards stage={stage} cards={cards} funnel={funnel} />
      <LiveList label={DETAIL_LABEL[stage] ?? '明細'} items={details} />
    </div>
  )
}

/** 補充明細清單的名稱。 */
const DETAIL_LABEL: Partial<Record<StageKey, string>> = {
  analyze: '理解的結果', strategy: '策略的設定', enrich: '圖譜補到的文件', generate: '回答的依據',
}

/** 各關的資料卡動畫。 */
function LaneCards({ stage, cards, funnel }: { stage: StageKey; cards: LaneCard[]; funnel: FunnelStep[] }) {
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


