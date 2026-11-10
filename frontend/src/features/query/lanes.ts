import type { PipelineStep } from '@/components/pipeline/Pipeline'
import type { ContextItem, RunView } from '@/lib/query'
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

/** 資料還沒回來時的旁白：先說這一關會做哪些事。 */
const PENDING_NARRATION: Record<StageKey, string[]> = {
  analyze: ['讀問題，判斷是查數字、看說明還是看趨勢', '檢查條件夠不夠明確，不夠就反問'],
  strategy: ['依問題類型挑選檢索策略', '決定篩選範圍與來源要擴展到哪一層'],
  retrieve: ['把問題轉成向量，同時抽出關鍵詞', '向量、關鍵字、摘要三路各自找候選區塊', '合併去重後重新排序', 'Jev 逐一判斷與問題是否相關'],
  expand: ['命中的區塊往上找所屬章節與文件', '在 token 預算內決定哪些段落送進回答'],
  enrich: ['依問題到資料庫查表格的實際數值', '沿知識圖譜找相關的指標與文件'],
  generate: ['把蒐集到的資料交給 LLM 彙整', '每句標上引用來源', '檢查回答有沒有原文依據'],
  report: ['挑選版型，把回答排成章節、圖表與表格', '圖表依資料庫的數值重新繪製'],
}

/** 沒有值的寫法（null、空字串、「無」）都視為沒有。 */
function text(v: unknown): string {
  const s = v == null ? '' : String(v).trim()
  return s === '無' ? '' : s
}

/**
 * 步驟旁白：把一關拆成幾句白話，句子裡帶這次查詢的實際資料（問題、類型、策略理由、檢索各層進出筆數、引用數、依據程度）。
 * 只用查詢紀錄 steps 裡已有的欄位；這一關的資料還沒回來時，改說這一關會做哪些事。
 */
export function laneNarration(key: StageKey, view: RunView | null): string[] {
  const steps = view?.steps ?? []
  const detail = (action: string) => steps.filter((s) => s.action === action).at(-1)?.detail
  const lines: (string | false)[] = (() => {
    switch (key) {
      case 'analyze': {
        const d = detail('analyze')
        if (!d) return []
        const q = text(d.question)
        const missing = text(d.missing)
        return [
          `讀問題：「${view!.run.question}」`,
          `判斷類型：${typeLabel(String(d.type ?? ''))}`,
          q !== '' && q !== view!.run.question && `改寫成實際查詢：${q}`,
          missing ? `缺少條件：${missing}` : '條件足夠，不必反問',
        ]
      }
      case 'strategy': {
        const d = detail('choose-strategy')
        if (!d) return []
        return [
          `採用策略：${text(d.strategy)}`,
          text(d.reason) !== '' && `理由：${text(d.reason)}`,
          text(d.filter) !== '' && `篩選範圍：${text(d.filter)}`,
          text(d.expansion) !== '' && `來源擴展到：${text(d.expansion)}`,
        ]
      }
      case 'retrieve':
        // 真正逐層篩選的步驟講「幾筆進、留幾筆」；其餘步驟的進出數不是區塊數，只講名稱與備註
        return traceOf(steps).map((t) => {
          const label = TRACE_LABEL[t.step] ?? t.step
          const note = text(t.note)
          return FUNNEL_STEPS.has(t.step) ? `${label}：${t.in} 筆 → 留 ${t.out} 筆${note ? `（${note}）` : ''}` : `${label}${note ? `：${note}` : ''}`
        })
      case 'expand': {
        const items = itemsOf(steps)
        if (items.length === 0) return []
        const docs = new Set(items.map((i) => i.documentId ?? i.sourceName)).size
        const tokens = items.reduce((sum, i) => sum + i.tokens, 0)
        const dropped = laneCards('retrieve', view).filter((c) => c.dropped).length
        return [
          `${hitsOf(steps).length} 個命中區塊往上找所屬章節與文件`,
          `歸到 ${docs} 份文件`,
          `共 ${items.length} 段、約 ${tokens.toLocaleString()} tokens 送進回答`,
          dropped > 0 && `${dropped} 個區塊超出 token 預算，改用所屬章節摘要`,
        ]
      }
      case 'enrich': {
        const facts = detail('facts')
        const graph = detail('graph')
        if (!facts && !graph) return []
        const note = (d: Record<string, unknown>) => (text(d.note) ? `：${text(d.note)}` : '')
        return [
          facts ? `查表格事實${note(facts)}` : '這類問題不查表格事實',
          graph ? `沿知識圖譜找關聯${note(graph)}` : '沒有用到知識圖譜',
        ]
      }
      case 'generate': {
        const d = detail('generate')
        const batches = steps.filter((s) => s.action === 'batch').length
        if (!d && batches === 0) return []
        return [
          batches > 0 && `資料量大，先分 ${batches} 批各自抽重點再合併`,
          d?.contextTokens != null && `LLM 彙整約 ${Number(d.contextTokens).toLocaleString()} tokens 的資料`,
          d?.citations != null && `每句標上來源，共 ${String(d.citations)} 處引用`,
          typeof d?.support === 'number' && `檢查原文依據：依據程度 ${Math.round(d.support * 100)}%`,
          !d && 'LLM 正在把各批重點合併成回答',
        ]
      }
      case 'report': {
        const d = detail('report')
        if (!d) return []
        return d.ok === true
          ? ['挑選版型，把回答排成章節、圖表與表格', '圖表依資料庫的數值重新繪製', text(d.note) !== '' && text(d.note)]
          : ['排版沒有成功，改用純文字回答', text(d.note) !== '' && text(d.note)]
      }
    }
  })()
  const out = lines.filter((x): x is string => Boolean(x))
  return out.length > 0 ? out : PENDING_NARRATION[key]
}

/**
 * 補充明細：資料卡以外，查詢紀錄裡還有的欄位（實際查詢、缺的條件、策略理由、圖譜補到的文件、資料量、依據程度）。
 * 沒有的欄位不列；檢索、擴展、報告關的資料卡已經是完整清單，回傳空陣列。
 */
export function laneDetails(key: StageKey, view: RunView | null): LaneCard[] {
  const steps = view?.steps ?? []
  const detail = (action: string) => steps.filter((s) => s.action === action).at(-1)?.detail
  const rows = (pairs: [string, string, unknown][]): LaneCard[] =>
    pairs.filter(([, , v]) => text(v) !== '').map(([id, sub, v]) => ({ id, title: text(v), sub }))
  switch (key) {
    case 'analyze': {
      const d = detail('analyze')
      return d ? rows([['query', '實際查詢', d.question], ['missing', '缺的條件', d.missing]]) : []
    }
    case 'strategy': {
      const d = detail('choose-strategy')
      return d ? rows([['reason', '理由', d.reason], ['filter', '篩選範圍', d.filter], ['expansion', '擴展層級', d.expansion]]) : []
    }
    case 'enrich':
      return ((detail('graph')?.items as ContextItem[] | undefined) ?? []).map((g, i) => ({
        id: `g${i}`, title: g.sourceName ?? g.label ?? '資料', sub: `圖譜補充・p.${g.pageFrom}`,
      }))
    case 'generate': {
      const d = detail('generate')
      if (!d) return []
      return rows([
        ['tokens', '送進 LLM 的資料量', d.contextTokens != null ? `約 ${Number(d.contextTokens).toLocaleString()} tokens` : ''],
        ['support', '依據程度', typeof d.support === 'number' ? `${Math.round(d.support * 100)}%` : ''],
      ])
    }
    default:
      return []
  }
}

/**
 * 承接來源的一行字：這一關的輸入來自哪一關的什麼成果（往前找最近一個完成且有成果的關卡，略過的跳過），
 * 例如「檢索區塊：12 個區塊」。第一關承接的是使用者的問題。
 */
export function laneSource(pipeline: PipelineStep[], key: StageKey, view: RunView | null): string | undefined {
  const at = pipeline.findIndex((p) => p.key === key)
  if (at === 0) return view ? `問題：${view.run.question}` : undefined
  const src = pipeline.slice(0, at).reverse().find((p) => p.state === 'done' && typeof p.detail === 'string' && p.detail !== '')
  return src ? `${src.label}：${String(src.detail)}` : undefined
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
