import type { PipelineStep, StepState } from '@/components/pipeline/Pipeline'
import type { ContextItem, Hit, RunView, Step, TraceStep } from '@/lib/query'

/**
 * 查詢流水線的固定階段：後端步驟（action）對應到畫面上的階段。
 * 沒執行到的階段顯示排隊；查詢已結束仍沒執行的顯示略過（例如反問就結束、或不需補資料）。
 */
export const STAGES = [
  { key: 'analyze', label: '理解問題', actions: ['analyze'] },
  { key: 'strategy', label: '選擇策略', actions: ['choose-strategy'] },
  { key: 'retrieve', label: '檢索區塊', actions: ['retrieve', 'broaden'] },
  { key: 'expand', label: '擴展來源', actions: ['retrieve'] },
  { key: 'enrich', label: '關聯資料', actions: ['facts', 'graph'] },
  { key: 'generate', label: '整理回答', actions: ['generate', 'batch'] },
  { key: 'report', label: '圖文報告', actions: ['report'] },
] as const

export type StageKey = (typeof STAGES)[number]['key']

/** 階段的狀態與成果摘要。 */
export function stages(view: RunView | null): PipelineStep[] {
  const steps = view?.steps ?? []
  const finished = view != null && view.run.status !== 'RUNNING'
  return STAGES.map((s) => {
    const own = steps.filter((x) => (s.actions as readonly string[]).includes(x.action))
    let state: StepState = 'queued'
    if (own.some((x) => x.status === 'FAILED')) state = 'failed'
    else if (own.some((x) => x.status === 'RUNNING')) state = 'running'
    else if (own.length > 0) state = 'done'
    else if (finished) state = 'skipped'
    // 「擴展來源」與檢索同一個後端步驟：檢索完成才算完成
    if (s.key === 'expand' && state === 'running') state = 'queued'
    // 前一階段完成、這一階段還沒開始時，顯示為執行中（後端還沒寫入步驟）
    return { key: s.key, label: s.label, state, detail: summary(s.key, own), durationMs: duration(own) }
  }).map((p, i, all) => {
    if (p.state === 'queued' && view?.run.status === 'RUNNING' && (i === 0 || all[i - 1].state === 'done')
      && !all.slice(i + 1).some((x) => x.state !== 'queued')) {
      return { ...p, state: 'running' as StepState }
    }
    return p
  })
}

function duration(steps: Step[]): number | undefined {
  const ms = steps
    .filter((s) => s.finishedAt)
    .reduce((sum, s) => sum + (Date.parse(s.finishedAt!) - Date.parse(s.startedAt)), 0)
  return ms > 0 ? ms : undefined
}

/** 各階段完成後的一行成果。 */
function summary(key: StageKey, steps: Step[]): string | undefined {
  const d = steps.at(-1)?.detail ?? {}
  switch (key) {
    case 'analyze':
      return typeLabel(String(d.type ?? ''))
    case 'strategy':
      return String(d.strategy ?? '')
    case 'retrieve':
      return `${hitsOf(steps).length} 個區塊`
    case 'expand':
      return `${new Set(itemsOf(steps).map((i) => i.documentId)).size} 份文件`
    case 'enrich': {
      const graph = steps.find((s) => s.action === 'graph')?.detail
      const facts = steps.find((s) => s.action === 'facts')
      return [facts ? '表格事實' : null, graph ? `圖譜 ${String(graph.contexts ?? 0)}` : null].filter(Boolean).join('＋')
    }
    case 'generate':
      return d.citations != null ? `${String(d.citations)} 處引用` : undefined
    case 'report':
      return d.ok === true ? '已排版' : d.ok === false ? '只有文字' : undefined
  }
}

/** 問題類型的中文。 */
export function typeLabel(type: string): string {
  return { FACT: '查數字', SECTION: '看說明', TREND: '看趨勢', FULL: '讀全文' }[type] ?? type
}

/** retrieve 步驟命中的區塊。 */
export function hitsOf(steps: Step[]): Hit[] {
  const s = steps.filter((x) => x.action === 'retrieve' || x.action === 'broaden').at(-1)
  return (s?.detail.hits as Hit[] | undefined) ?? []
}

/** retrieve 步驟擴展後送進回答的內容。 */
export function itemsOf(steps: Step[]): ContextItem[] {
  const s = steps.filter((x) => x.action === 'retrieve' || x.action === 'broaden').at(-1)
  return (s?.detail.items as ContextItem[] | undefined) ?? []
}

/** 檢索流程各軌（關鍵字、向量、摘要…）。 */
export function traceOf(steps: Step[]): TraceStep[] {
  const s = steps.filter((x) => x.action === 'retrieve').at(-1)
  return (s?.detail.trace as TraceStep[] | undefined) ?? []
}

/** 檢索軌道的中文名稱。 */
export const TRACE_LABEL: Record<string, string> = {
  keywords: '抽關鍵詞',
  vector: '向量相似',
  digest: '摘要命中',
  keyword: '關鍵字命中',
  merge: '合併去重',
  filter: '相關性篩選',
  jev: '相關性判斷',
  rerank: '重新排序',
  expand: '擴展',
  'table-values': '補表格數值',
  'chart-values': '補圖表數值',
  budget: 'token 預算',
}

/** 內容種類的中文。 */
export const KIND_LABEL: Record<string, string> = {
  CHUNK: '區塊',
  SECTION: '章節',
  SECTION_DIGEST: '章節摘要',
  DOCUMENT_DIGEST: '文件摘要',
  TOPIC_SUMMARY: '議題摘要',
  TABLE_SUMMARY: '表格重點',
  DOCUMENT: '全文',
  FACTS: '表格事實',
}
