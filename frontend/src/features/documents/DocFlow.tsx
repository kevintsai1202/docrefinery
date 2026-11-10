import { motion } from 'framer-motion'
import { FileText, Table2, Tag } from 'lucide-react'
import { FlowLanes, type FlowLane } from '@/components/pipeline/FlowLanes'
import { LiveList } from '@/components/pipeline/LiveList'
import type { StageSample, TimelineStage } from '@/lib/admin'
import { AlignScene, ChunkScene, ClassifyScene, DigestScene, ParseScene, SummaryScene, TableScene, UploadScene } from '@/components/pipeline/scenes'
import { cn } from '@/lib/utils'
import { DOC_CAPTION, DOC_LIST_LABEL, docItems, docNarration, docSource, docTokens, docTotal } from './docLanes'
import { stageDetail, stepState } from './stages'

/** 各階段小方塊的造型：頁面、區塊→向量點、檢驗打勾、表格列。 */
const SHAPE: Record<string, 'page' | 'vector' | 'check' | 'row'> = {
  parse: 'page', index: 'vector', classify: 'vector', digest: 'check', summary: 'check', table: 'row', align: 'row',
}

/**
 * 文件處理的橫向關卡（完整版）：每關說明這一步做什麼，並依實際數量畫方塊動畫——
 * 解析時頁面一格格亮起、切塊時區塊縮成向量點並飄起、摘要與檢驗逐一打勾、表格拆成一列列事實。
 */
export function DocFlow({ stages, samples, selected, onSelect, collapse }: {
  stages: TimelineStage[]
  /** 各階段最近產出的實際資料（後端樣本）；還沒載入或舊版後端沒有這支 API 時為 undefined，只畫數量方塊。 */
  samples?: Record<string, StageSample[]>
  selected?: string
  onSelect?: (k: string) => void
  /** 處理完收成完成列（FlowLanes 的 collapsed／doneLabel／onExpand／actions）。 */
  collapse?: Pick<React.ComponentProps<typeof FlowLanes>, 'collapsed' | 'doneLabel' | 'onExpand' | 'actions'>
}) {
  const lanes: FlowLane[] = stages.map((s) => ({
    key: s.stage,
    label: s.label,
    state: stepState(s.status),
    detail: stageDetail(s),
    caption: DOC_CAPTION[s.stage],
    content: <StageData stage={s} samples={samples} />,
    scene: <Scene stage={s} />,
    narration: docNarration(s),
    source: docSource(stages, s.stage),
  }))
  return <FlowLanes lanes={lanes} selected={selected} onSelect={onSelect} {...collapse} />
}

/** 舞台右欄：上面是依數量畫的方塊（進度感），下面是這一關實際處理到的項目清單。 */
function StageData({ stage, samples }: { stage: TimelineStage; samples?: Record<string, StageSample[]> }) {
  const items = docItems(stage, samples)
  return (
    <div className="space-y-2.5">
      <Tokens stage={stage} />
      <LiveList
        label={DOC_LIST_LABEL[stage.stage] ?? '實際資料'}
        items={items}
        total={docTotal(stage)}
        icon={stage.stage === 'table' || stage.stage === 'align' ? <Table2 className="size-3.5" /> : stage.stage === 'classify' || stage.stage === 'summary' ? <Tag className="size-3.5" /> : <FileText className="size-3.5" />}
      />
    </div>
  )
}

/** 各階段的具象場景（執行中循環播放、完成播一次）；排隊與略過不畫。 */
function Scene({ stage }: { stage: TimelineStage }) {
  if (stage.status !== 'RUNNING' && stage.status !== 'DONE') return null
  const running = stage.status === 'RUNNING'
  const n = (k: string) => Number(stage.counts?.[k] ?? 0)
  switch (stage.stage) {
    case 'upload':
      return <UploadScene running={running} />
    case 'parse':
      return <ParseScene running={running} pages={`${n('pagesDone')}/${n('totalPages')} 頁`} />
    case 'index':
      return <ChunkScene running={running} chunks={n('chunks')} />
    case 'digest':
      return <DigestScene running={running} sections={n('sections')} />
    case 'classify':
      return <ClassifyScene running={running} chunks={n('chunks')} />
    case 'summary':
      return <SummaryScene running={running} summaries={n('summaries')} />
    case 'table':
      return <TableScene running={running} tables={n('tables')} facts={n('facts')} />
    case 'align':
      return <AlignScene running={running} categorized={n('categorized')} />
    default:
      return null
  }
}

/** 依數量畫方塊；已處理的亮起，形狀依階段不同。 */
function Tokens({ stage }: { stage: TimelineStage }) {
  const { total, filled, more } = docTokens(stage)
  if (total === 0) return null
  const shape = SHAPE[stage.stage] ?? 'page'
  const running = stage.status === 'RUNNING'
  return (
    <div className="flex flex-wrap items-center gap-1" aria-hidden>
      {Array.from({ length: total }, (_, i) => {
        const on = i < filled
        return (
          <motion.span
            key={i}
            initial={{ opacity: 0, scale: 0.4, y: shape === 'vector' ? 8 : 0 }}
            animate={{
              opacity: on ? 1 : 0.3,
              scale: 1,
              y: 0,
              borderRadius: shape === 'vector' && on ? '50%' : '3px',
              ...(running && i === filled ? { opacity: [0.3, 1, 0.3] } : {}),
            }}
            transition={{ delay: i * 0.04, duration: 0.4, ...(running && i === filled ? { opacity: { repeat: Infinity, duration: 1 } } : {}) }}
            className={cn(
              'flex items-center justify-center text-[8px] text-primary-foreground',
              shape === 'row' ? 'h-1.5 w-8' : shape === 'page' ? 'h-4 w-3' : 'size-3',
              on ? 'bg-primary' : 'bg-muted-foreground/40',
            )}
          >
            {shape === 'check' && on ? '✓' : null}
          </motion.span>
        )
      })}
      {more > 0 && <span className="text-[11px] text-muted-foreground">+{more}</span>}
    </div>
  )
}

/**
 * 文件卡上的迷你流程：每階段一小段，完成的實心、執行中的有流光、失敗紅色、略過虛線。
 * 滑過顯示階段名稱。
 */
export function MiniFlow({ stages }: { stages?: TimelineStage[] }) {
  if (!stages?.length) return <div className="h-1.5 rounded-full bg-muted" />
  return (
    <div className="flex gap-0.5" aria-label="處理進度">
      {stages.map((s) => {
        const st = stepState(s.status)
        return (
          <span
            key={s.stage}
            title={`${s.label}：${s.status}`}
            className={cn(
              'relative h-1.5 flex-1 overflow-hidden rounded-full',
              st === 'done' && 'bg-primary',
              st === 'running' && 'bg-primary/30',
              st === 'failed' && 'bg-destructive',
              st === 'queued' && 'bg-muted',
              st === 'skipped' && 'border border-dashed border-muted-foreground/40',
            )}
          >
            {st === 'running' && (
              <motion.span className="absolute inset-y-0 w-1/2 rounded-full bg-primary" animate={{ left: ['-50%', '100%'] }} transition={{ duration: 1.1, repeat: Infinity, ease: 'linear' }} />
            )}
          </span>
        )
      })}
    </div>
  )
}
