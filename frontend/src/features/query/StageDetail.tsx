import { AnimatePresence, motion } from 'framer-motion'
import { ArrowRight, FileText, Image as ImageIcon, Network, Sparkles, Table2 } from 'lucide-react'
import type { ReactNode } from 'react'
import { cn } from '@/lib/utils'
import type { ContextItem, Hit, RunView } from '@/lib/query'
import { hitsOf, itemsOf, KIND_LABEL, type StageKey, TRACE_LABEL, traceOf, typeLabel } from './flow'

/** 內容種類的圖示。 */
export function KindIcon({ kind, className }: { kind: string | null | undefined; className?: string }) {
  const c = cn('size-4 shrink-0', className)
  if (kind === 'TABLE' || kind === 'FACTS' || kind === 'TABLE_SUMMARY') return <Table2 className={cn(c, 'text-emerald-600 dark:text-emerald-400')} />
  if (kind === 'IMAGE') return <ImageIcon className={cn(c, 'text-amber-600 dark:text-amber-400')} />
  if (kind === 'DOCUMENT_DIGEST' || kind === 'SECTION_DIGEST' || kind === 'TOPIC_SUMMARY') return <Sparkles className={cn(c, 'text-violet-600 dark:text-violet-400')} />
  return <FileText className={cn(c, 'text-sky-600 dark:text-sky-400')} />
}

/** 依選取的階段顯示明細；資料隨 SSE 更新逐步出現。 */
export function StageDetail({ stage, view }: { stage: StageKey; view: RunView }) {
  const steps = view.steps
  return (
    <AnimatePresence mode="wait">
      <motion.div
        key={stage}
        initial={{ opacity: 0, y: 6 }}
        animate={{ opacity: 1, y: 0 }}
        exit={{ opacity: 0, y: -6 }}
        transition={{ duration: 0.18 }}
        className="min-h-24"
      >
        {stage === 'analyze' && <Analyze view={view} />}
        {stage === 'strategy' && <Strategy view={view} />}
        {stage === 'retrieve' && <Retrieve view={view} />}
        {stage === 'expand' && <Expand hits={hitsOf(steps)} items={itemsOf(steps)} />}
        {stage === 'enrich' && <Enrich view={view} />}
        {stage === 'generate' && <Generate view={view} />}
        {stage === 'report' && <Note text={detailOf(view, 'report')?.note as string | undefined} empty="等待回答完成後排版" />}
      </motion.div>
    </AnimatePresence>
  )
}

function detailOf(view: RunView, action: string): Record<string, unknown> | undefined {
  return view.steps.filter((s) => s.action === action).at(-1)?.detail
}

function Note({ text, empty }: { text?: string; empty: string }) {
  return <p className="text-sm text-muted-foreground">{text || empty}</p>
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex gap-3 text-sm">
      <span className="w-20 shrink-0 text-muted-foreground">{label}</span>
      <span className="min-w-0">{children}</span>
    </div>
  )
}

function Analyze({ view }: { view: RunView }) {
  const d = detailOf(view, 'analyze')
  if (!d) return <Note empty="正在理解問題…" />
  return (
    <div className="space-y-1.5">
      <Row label="問題類型">{typeLabel(String(d.type))}</Row>
      <Row label="實際查詢">{String(d.question ?? '')}</Row>
      <Row label="缺的條件">{String(d.missing ?? '無')}</Row>
    </div>
  )
}

function Strategy({ view }: { view: RunView }) {
  const d = detailOf(view, 'choose-strategy')
  if (!d) return <Note empty="依問題類型選擇檢索策略…" />
  return (
    <div className="space-y-1.5">
      <Row label="策略">{String(d.strategy)}</Row>
      <Row label="理由">{String(d.reason ?? '')}</Row>
      <Row label="篩選">{String(d.filter ?? '')}</Row>
      <Row label="擴展層級">{String(d.expansion ?? '')}</Row>
    </div>
  )
}

/** 檢索：各軌的漏斗（進→出）與命中的區塊卡片（依序飛入）。 */
function Retrieve({ view }: { view: RunView }) {
  const trace = traceOf(view.steps)
  const hits = hitsOf(view.steps)
  if (!trace.length && !hits.length) return <Note empty="同時以關鍵字、向量、摘要三軌搜尋…" />
  const max = Math.max(1, ...trace.map((t) => Math.max(t.in, t.out)))
  return (
    <div className="grid gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
      <ol className="space-y-2" aria-label="檢索流程">
        {trace.map((t, i) => (
          <li key={`${t.step}-${i}`} className="text-xs">
            <div className="mb-0.5 flex justify-between gap-2">
              <span className="font-medium">{TRACE_LABEL[t.step] ?? t.step}</span>
              <span className="tabular-nums text-muted-foreground">
                {t.in} → {t.out}
                {t.millis > 0 && `　${t.millis} ms`}
              </span>
            </div>
            <div className="h-1.5 overflow-hidden rounded-full bg-muted">
              <motion.div
                className="h-full rounded-full bg-primary"
                initial={{ width: 0 }}
                animate={{ width: `${(t.out / max) * 100}%` }}
                transition={{ delay: i * 0.08, duration: 0.5, ease: 'easeOut' }}
              />
            </div>
            <p className="mt-0.5 truncate text-muted-foreground" title={t.note}>
              {t.note}
            </p>
          </li>
        ))}
      </ol>
      <ul className="grid max-h-96 gap-2 overflow-y-auto pr-1 sm:grid-cols-2" aria-label="命中的區塊">
        {hits.map((h, i) => (
          <HitCard key={h.chunkId} hit={h} index={i} />
        ))}
      </ul>
    </div>
  )
}

function HitCard({ hit, index }: { hit: Hit; index: number }) {
  return (
    <motion.li
      initial={{ opacity: 0, x: 24, scale: 0.96 }}
      animate={{ opacity: 1, x: 0, scale: 1 }}
      transition={{ delay: Math.min(index, 20) * 0.04, type: 'spring', stiffness: 260, damping: 24 }}
      className="rounded-lg border bg-card p-2.5 text-xs shadow-xs"
    >
      <div className="flex items-center gap-1.5">
        <KindIcon kind={hit.kind} className="size-3.5" />
        <span className="truncate font-medium" title={hit.sourceName}>
          {hit.sourceName}
        </span>
        <span className="ml-auto shrink-0 text-muted-foreground">p.{hit.pageFrom}</span>
      </div>
      {hit.heading && <p className="mt-1 truncate text-muted-foreground">{hit.heading}</p>}
      <p className="mt-1 line-clamp-2">{hit.snippet}</p>
      <div className="mt-1.5 flex items-center gap-1">
        {hit.tracks.map((t) => (
          <span key={t} className="rounded bg-muted px-1.5 py-0.5 text-[10px] text-muted-foreground">
            {TRACE_LABEL[t] ?? t}
          </span>
        ))}
        {hit.score != null && (
          <span className="ml-auto h-1 w-12 overflow-hidden rounded-full bg-muted" title={`分數 ${hit.score.toFixed(2)}`}>
            <span className="block h-full bg-primary" style={{ width: `${Math.max(0, Math.min(1, hit.score)) * 100}%` }} />
          </span>
        )}
      </div>
    </motion.li>
  )
}

/** 擴展：命中的區塊往上歸到文件；每份文件列出送進回答的內容（區塊、章節、摘要）。 */
function Expand({ hits, items }: { hits: Hit[]; items: ContextItem[] }) {
  if (!items.length) return <Note empty="把命中的區塊往上擴展到章節或文件…" />
  const docs = new Map<string, { name: string; hits: number; items: ContextItem[] }>()
  for (const it of items) {
    const k = it.documentId ?? it.sourceName ?? '?'
    const d = docs.get(k) ?? { name: it.sourceName ?? '（未命名）', hits: 0, items: [] }
    d.items.push(it)
    docs.set(k, d)
  }
  hits.forEach((h) => {
    const d = docs.get(h.documentId)
    if (d) d.hits++
  })
  return (
    <div className="flex flex-col gap-3 lg:flex-row lg:items-center">
      <motion.div
        initial={{ opacity: 0 }}
        animate={{ opacity: 1 }}
        className="flex shrink-0 items-center gap-2 text-sm text-muted-foreground"
      >
        <span className="rounded-lg border bg-muted/50 px-3 py-2 tabular-nums">{hits.length} 個區塊</span>
        <motion.span animate={{ x: [0, 6, 0] }} transition={{ repeat: Infinity, duration: 1.2 }}>
          <ArrowRight className="size-4" />
        </motion.span>
      </motion.div>
      <ul className="grid flex-1 gap-2 sm:grid-cols-2 xl:grid-cols-3">
        {[...docs.values()].map((d, i) => (
          <motion.li
            key={d.name + i}
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ delay: i * 0.08 }}
            className="rounded-lg border bg-card p-3 text-sm shadow-xs"
          >
            <div className="flex items-center gap-2">
              <FileText className="size-4 text-primary" />
              <span className="truncate font-medium" title={d.name}>
                {d.name}
              </span>
            </div>
            <p className="mt-1 text-xs text-muted-foreground">
              命中 {d.hits} 個區塊 → 取用 {d.items.length} 段、約 {d.items.reduce((s, x) => s + x.tokens, 0).toLocaleString()} tokens
            </p>
            <div className="mt-2 flex flex-wrap gap-1">
              {d.items.slice(0, 8).map((it, j) => (
                <span key={j} className="inline-flex items-center gap-1 rounded bg-muted px-1.5 py-0.5 text-[11px]" title={it.label ?? ''}>
                  <KindIcon kind={it.chunkKind ?? it.kind} className="size-3" />
                  {KIND_LABEL[it.kind] ?? it.kind} p.{it.pageFrom}
                </span>
              ))}
              {d.items.length > 8 && <span className="text-[11px] text-muted-foreground">＋{d.items.length - 8}</span>}
            </div>
          </motion.li>
        ))}
      </ul>
    </div>
  )
}

/** 關聯資料：表格事實與圖譜補到的代表文件。 */
function Enrich({ view }: { view: RunView }) {
  const facts = detailOf(view, 'facts')
  const graph = detailOf(view, 'graph')
  if (!facts && !graph) return <Note empty="依問題查表格事實、依圖譜補代表文件…" />
  const graphItems = (graph?.items as ContextItem[] | undefined) ?? []
  return (
    <div className="grid gap-3 md:grid-cols-2">
      <div className="rounded-lg border p-3 text-sm">
        <div className="mb-1 flex items-center gap-2 font-medium">
          <Table2 className="size-4 text-emerald-600" /> 表格事實
        </div>
        <p className="text-muted-foreground">{facts ? String(facts.note ?? '') : '這類問題不查表格事實'}</p>
      </div>
      <div className="rounded-lg border p-3 text-sm">
        <div className="mb-1 flex items-center gap-2 font-medium">
          <Network className="size-4 text-violet-600" /> 圖譜
        </div>
        <p className="text-muted-foreground">{graph ? String(graph.note ?? '') : '未啟用'}</p>
        {graphItems.length > 0 && (
          <ul className="mt-2 space-y-1">
            {graphItems.map((g, i) => (
              <motion.li key={i} initial={{ opacity: 0, x: -8 }} animate={{ opacity: 1, x: 0 }} transition={{ delay: i * 0.06 }} className="flex items-center gap-1.5 text-xs">
                <Sparkles className="size-3 text-violet-500" />
                <span className="truncate">{g.sourceName}</span>
              </motion.li>
            ))}
          </ul>
        )}
      </div>
    </div>
  )
}

/** 整理回答：分批彙整與依據檢查。 */
function Generate({ view }: { view: RunView }) {
  const d = detailOf(view, 'generate')
  const batches = view.steps.filter((s) => s.action === 'batch')
  if (!d && !batches.length) return <Note empty="把資料彙整成回答，並檢查每句的依據…" />
  const support = typeof d?.support === 'number' ? d.support : null
  return (
    <div className="space-y-2 text-sm">
      {batches.length > 0 && <Row label="分批彙整">{batches.length} 批（資料量大時先各批抽重點再合併）</Row>}
      {d && <Row label="資料量">約 {Number(d.contextTokens ?? 0).toLocaleString()} tokens</Row>}
      {d && <Row label="引用">{String(d.citations ?? 0)} 處</Row>}
      {support != null && (
        <Row label="依據程度">
          <span className="inline-flex items-center gap-2">
            <span className="h-2 w-32 overflow-hidden rounded-full bg-muted">
              <motion.span
                className={cn('block h-full', support >= 0.5 ? 'bg-emerald-500' : 'bg-amber-500')}
                initial={{ width: 0 }}
                animate={{ width: `${support * 100}%` }}
              />
            </span>
            {Math.round(support * 100)}%
          </span>
        </Row>
      )}
    </div>
  )
}
