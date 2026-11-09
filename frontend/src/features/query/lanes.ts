import type { PipelineStep } from '@/components/pipeline/Pipeline'
import type { RunView } from '@/lib/query'
import { hitsOf, itemsOf, type StageKey, TRACE_LABEL, traceOf, typeLabel } from './flow'

/** 每一關的白話說明：讓使用者看懂 RAG 在這一步做什麼。 */
export const LANE_CAPTION: Record<StageKey, string> = {
  analyze: 'LLM 先讀懂問題：要查數字、看說明，還是比較趨勢',
  strategy: '依問題類型決定要從哪些資料源、用什麼方式找',
  retrieve: '把問題轉成向量，和關鍵字一起到資料庫找候選區塊，再經重新排序與 Jev 判斷一層層篩掉不相關的',
  expand: '留下的區塊往上擴展到所屬章節與文件，補足前後文',
  enrich: '從資料庫補上表格的實際數值，並沿知識圖譜找相關的指標與年度',
  generate: 'LLM 把蒐集到的資料重新整理成回答，每句標上引用來源',
  report: '依資料庫的數值重新畫出圖表，排成圖文報告',
}

/**
 * 關卡裡的一張資料卡。
 * id 在不同關卡間相同時，畫面會讓卡片從前一關飛到這一關（例如區塊 → 所屬文件不同 id，就是淡出淡入）。
 */
export interface LaneCard {
  id: string
  title: string
  sub?: string
  /** 相似度分數 0～1（檢索關才有）。 */
  score?: number | null
  /** 沒直接送進回答（token 預算不足時改用所屬章節／文件摘要）。相關性篩選見 retrieveFunnel。 */
  dropped?: boolean
}

/** 檢索漏斗的一層：這一關收進幾筆、留下幾筆。 */
export interface FunnelStep {
  step: string
  label: string
  in: number
  out: number
}

/** 會出現在漏斗的檢索步驟（真正逐步篩掉候選的）；抽關鍵詞、token 預算等不是區塊數，不列。 */
const FUNNEL_STEPS = new Set(['vector', 'digest', 'merge', 'filter', 'rerank', 'jev'])

/**
 * 檢索漏斗：向量相似 → 合併去重 → 重新排序 → 相關性判斷，每層進幾筆、留幾筆（取自 retrieve 步驟的 trace）。
 * 這是「篩掉不相關」的真正數字；命中卡片則是漏斗最後留下的。
 */
export function retrieveFunnel(view: RunView | null): FunnelStep[] {
  return traceOf(view?.steps ?? [])
    .filter((t) => FUNNEL_STEPS.has(t.step))
    .map((t) => ({ step: t.step, label: TRACE_LABEL[t.step] ?? t.step, in: t.in, out: t.out }))
}

/** 檢索關最多顯示幾塊，其餘合成一張「還有 N 塊」。 */
const MAX_HITS = 6

/** 各關卡要呈現的資料卡，只用查詢紀錄 steps 裡已有的資料。 */
export function laneCards(key: StageKey, view: RunView | null): LaneCard[] {
  const steps = view?.steps ?? []
  const detail = (action: string) => steps.filter((s) => s.action === action).at(-1)?.detail
  switch (key) {
    case 'analyze': {
      const d = detail('analyze')
      return d ? [{ id: 'type', title: typeLabel(String(d.type ?? '')), sub: '問題類型' }] : []
    }
    case 'strategy': {
      const d = detail('choose-strategy')
      return d ? [{ id: 'strategy', title: String(d.strategy ?? ''), sub: '檢索策略' }] : []
    }
    case 'retrieve': {
      const items = itemsOf(steps)
      // 擴展結果沒有區塊 id：同文件、頁碼範圍涵蓋這個區塊的，視為有被留下
      const kept = (h: { documentId: string; pageFrom: number; pageTo: number }) =>
        items.some((i) => i.documentId === h.documentId && i.pageFrom <= h.pageTo && i.pageTo >= h.pageFrom)
      const hits = [...hitsOf(steps)].sort((a, b) => (b.score ?? 0) - (a.score ?? 0))
      const cards: LaneCard[] = hits.slice(0, MAX_HITS).map((h) => ({
        id: h.chunkId,
        title: h.heading ?? h.snippet.slice(0, 24),
        sub: `${h.sourceName}・p.${h.pageFrom}`,
        score: h.score,
        dropped: items.length > 0 && !kept(h),
      }))
      if (hits.length > MAX_HITS) cards.push({ id: 'more', title: `還有 ${hits.length - MAX_HITS} 塊` })
      return cards
    }
    case 'expand': {
      const byDoc = new Map<string, { name: string; n: number; tokens: number }>()
      for (const i of itemsOf(steps)) {
        const k = i.documentId ?? i.sourceName ?? '?'
        const e = byDoc.get(k) ?? { name: i.sourceName ?? '資料', n: 0, tokens: 0 }
        byDoc.set(k, { ...e, n: e.n + 1, tokens: e.tokens + i.tokens })
      }
      return [...byDoc].map(([k, e]) => ({ id: `doc:${k}`, title: e.name, sub: `${e.n} 段・${e.tokens} tokens` }))
    }
    case 'enrich': {
      const out: LaneCard[] = []
      const facts = detail('facts')
      const graph = detail('graph')
      if (facts) out.push({ id: 'facts', title: '表格事實', sub: '從資料庫取出數值' })
      if (graph) out.push({ id: 'graph', title: '圖譜關聯', sub: `${String(graph.contexts ?? 0)} 筆相關內容` })
      return out
    }
    case 'generate': {
      const d = detail('generate') ?? detail('batch')
      return d ? [{ id: 'answer', title: `${String(d.citations ?? 0)} 處引用`, sub: 'LLM 重組回答' }] : []
    }
    case 'report': {
      const d = detail('report')
      return d ? [{ id: 'report', title: d.ok === true ? '圖文報告' : '純文字回答', sub: d.ok === true ? '圖表依數據重繪' : undefined }] : []
    }
  }
}

/** 重播的一格：顯示到第 upto 步（0 起算），該步是執行中或已完成。 */
interface Frame {
  upto: number
  running: boolean
}

/**
 * 重播的格子：每個步驟一格（執行中）；檢索步驟後多一格「檢索完成、還沒下一步」，
 * 讓同一個後端步驟裡的「擴展來源」也有自己的一關。
 */
function frames(view: RunView): Frame[] {
  const sorted = [...view.steps].sort((a, b) => a.ordinal - b.ordinal)
  return sorted.flatMap((s, i) => (s.action === 'retrieve' || s.action === 'broaden' ? [{ upto: i, running: true }, { upto: i, running: false }] : [{ upto: i, running: true }]))
}

/** 第 k 格是否為「檢索剛完成、輪到擴展來源」的那一格。 */
export function replayExpanding(view: RunView, k: number): boolean {
  const f = frames(view)[k - 1]
  return f != null && !f.running
}

/** 把畫面調成「擴展來源執行中」：擴展之後的關卡回到排隊（重播的擴展格用）。 */
export function expandFocus(steps: PipelineStep[]): PipelineStep[] {
  const at = steps.findIndex((s) => s.key === 'expand')
  return steps.map((s, i) => (i === at ? { ...s, state: 'running', durationMs: undefined } : i > at ? { ...s, state: 'queued' } : s))
}

/** 重播總格數（給計時器用）。 */
export function replayFrames(view: RunView): number {
  return frames(view).length
}

/**
 * 重播：把已完成的查詢還原成第 k 格（1 起算）的樣子——之前的步驟完成、這一步執行中（或剛完成）、之後尚未出現，結果先隱藏。
 * 畫面沿用即時查詢同一套邏輯（stages、laneCards），所以重播與真實進行看起來一致。k 超過格數時回傳原紀錄。
 */
export function replayView(view: RunView, k: number): RunView {
  const all = frames(view)
  if (k > all.length) return view
  const f = all[k - 1]
  const sorted = [...view.steps].sort((a, b) => a.ordinal - b.ordinal)
  return {
    ...view,
    run: { ...view.run, status: 'RUNNING' },
    outcome: null,
    steps: sorted.slice(0, f.upto + 1).map((s, i) => (i === f.upto && f.running ? { ...s, status: 'RUNNING', finishedAt: null } : s)),
  }
}

/**
 * 處理動畫是否收成完成列：查詢已結束、沒在重播、使用者也沒點某一關時收起，
 * 讓使用者一眼看出已經跑完、結果在下方。點任一關或按重播會再展開。
 */
export function shouldCollapse(s: { finished: boolean; replaying: boolean; picked: string | null; holding?: boolean }): boolean {
  // holding：剛跑完的停留期（useHold，至少 2 秒），讓最後一關的動畫播得到再收
  return s.finished && !s.replaying && s.picked == null && !s.holding
}
