/**
 * 圖譜（輕量 GraphRAG）與稽核（表內加總一致性）的 API、型別與純函式。
 * 後端回應混用 camelCase 與 snake_case（稽核執行資訊、跨表差異直接來自 SQL 欄位），型別照原樣。
 */
import { forceCenter, forceLink, forceManyBody, forceSimulation, forceX, forceY, forceZ, type SimNode } from 'd3-force-3d'
import { ApiError, getJson } from '@/lib/api'

// ───────────── 圖譜 ─────────────

/** 圖譜節點。 */
export interface GraphNode {
  id: string
  /** DOCUMENT／CATEGORY／TOPIC／INDICATOR／REGION／PERIOD／TABLE */
  kind: string
  key: string
  label: string
  props: Record<string, unknown> | null
}

/** 圖譜連線。 */
export interface GraphEdge {
  src: string
  dst: string
  kind: string
  weight: number
}

/** 圖譜資料：節點、連線與建圖資訊（尚未建圖時 build 為空物件）。 */
export interface GraphView {
  build: { builtAt?: string; nodes?: number; edges?: number }
  nodes: GraphNode[]
  edges: GraphEdge[]
}

/** 節點明細：內容（文件摘要、表格重點 JSON 字串、事實）與相連節點。 */
export interface NodeDetail {
  node: GraphNode
  neighbors: { node: GraphNode; edgeKind: string; weight: number; outgoing: boolean }[]
  content: { digest?: string; summary?: string; facts?: FactRow[] }
}

/** 表格事實（節點內容與查數值共用）。 */
export interface FactRow {
  indicator: string | null
  period: string | null
  region: string | null
  label: string
  value: string
  unit: string | null
  sourceName: string
  pageNo: number
  documentId: string
}

/** 節點種類：名稱、顏色、預設是否顯示（表格節點多，預設不顯示）。 */
export const KINDS: Record<string, { label: string; color: string; on: boolean }> = {
  DOCUMENT: { label: '文件', color: '#2563eb', on: true },
  CATEGORY: { label: '表格種類', color: '#7c3aed', on: true },
  TOPIC: { label: '議題', color: '#db2777', on: true },
  INDICATOR: { label: '指標', color: '#059669', on: true },
  REGION: { label: '地區', color: '#d97706', on: true },
  PERIOD: { label: '年度', color: '#0891b2', on: true },
  TABLE: { label: '表格', color: '#6b7280', on: false },
}

/** 可勾選查數值的種類 → 選取欄位。 */
export const PICKABLE: Record<string, keyof Selection> = { REGION: 'regions', INDICATOR: 'indicators', PERIOD: 'years' }

/** 查數值的選取（地區、指標、年度的節點 key）。 */
export interface Selection {
  regions: Set<string>
  indicators: Set<string>
  years: Set<string>
}

/** 圖譜 API 網址：種類、上限 300、搜尋後加入的節點。 */
export function graphUrl(projectId: string, kinds: string[], include: string[]): string {
  const inc = include.map((id) => `&include=${encodeURIComponent(id)}`).join('')
  return `/api/v1/projects/${encodeURIComponent(projectId)}/graph?kinds=${kinds.join(',')}&limit=300${inc}`
}

export const graph = (projectId: string, kinds: string[], include: string[]) => getJson<GraphView>(graphUrl(projectId, kinds, include))
export const nodeDetail = (id: string) => getJson<NodeDetail>(`/api/v1/graph/nodes/${encodeURIComponent(id)}`)
export const searchNodes = (projectId: string, q: string) =>
  getJson<GraphNode[]>(`/api/v1/projects/${encodeURIComponent(projectId)}/graph/search?q=${encodeURIComponent(q)}`)

/** 依選取的地區、指標、年度查表格事實。 */
export const graphFacts = (projectId: string, s: Selection) =>
  postJson<FactRow[]>(`/api/v1/projects/${encodeURIComponent(projectId)}/graph/facts`, {
    regions: [...s.regions],
    indicators: [...s.indicators],
    years: [...s.years],
  })

/** 重建圖譜。 */
export const rebuildGraph = (projectId: string) => postJson<unknown>(`/api/v1/projects/${encodeURIComponent(projectId)}/graph/rebuild`)

/** 3D 座標。 */
export type Vec3 = [number, number, number]

/**
 * 3D 力導向版面：連線拉近、節點互斥、微弱向心力（沒有連線的節點不會被推到遠處），跑完固定步數後取靜態座標。
 * 亂數來源固定，同一份圖每次排出相同位置（截圖、錄影穩定）。
 * pinned：已排過的節點座標，固定不動（切換種類、加入搜尋結果時只排新節點，圖不會重新散開）。
 */
export function layoutGraph(nodes: GraphNode[], edges: GraphEdge[], pinned?: Map<string, Vec3>): Map<string, Vec3> {
  const sim: SimNode[] = nodes.map((n) => {
    const p = pinned?.get(n.id)
    return p ? { id: n.id, x: p[0], y: p[1], z: p[2], fx: p[0], fy: p[1], fz: p[2] } : { id: n.id }
  })
  const ids = new Set(nodes.map((n) => n.id))
  const links = edges.filter((e) => ids.has(e.src) && ids.has(e.dst)).map((e) => ({ source: e.src, target: e.dst }))
  let seed = 42
  /** 線性同餘亂數：固定種子。 */
  const random = () => ((seed = (seed * 1664525 + 1013904223) % 4294967296) / 4294967296)
  forceSimulation(sim, 3)
    .randomSource(random)
    .force('link', forceLink<SimNode>(links).id((n) => n.id).distance(30))
    .force('charge', forceManyBody().strength(-60))
    .force('center', forceCenter())
    .force('x', forceX(0).strength(0.06))
    .force('y', forceY(0).strength(0.06))
    .force('z', forceZ(0).strength(0.06))
    .stop()
    .tick(300)
  return new Map(sim.map((n) => [n.id, [n.x ?? 0, n.y ?? 0, n.z ?? 0] as Vec3]))
}

/** 連線的頂點座標（每條兩點，給 lineSegments）；兩端不在圖中的略過。 */
export function edgePositions(edges: GraphEdge[], pos: Map<string, Vec3>): Float32Array {
  const out: number[] = []
  for (const e of edges) {
    const a = pos.get(e.src)
    const b = pos.get(e.dst)
    if (a && b) out.push(...a, ...b)
  }
  return new Float32Array(out)
}

/** 節點說明列：種類＋屬性（略過 *Id 的內部參照）。 */
export function nodeMeta(n: GraphNode): string {
  const props = Object.entries(n.props ?? {})
    .filter(([k]) => !/Id$/.test(k))
    .map(([k, v]) => `${k}：${String(v)}`)
  return [KINDS[n.kind]?.label ?? n.kind, ...props].join('　')
}

/** 表格重點（summary 是 JSON 字串）；壞掉或沒有重點時回提示。 */
export function parseHighlights(summary: string): string[] {
  try {
    const h = (JSON.parse(summary) as { highlights?: string[] }).highlights
    if (h?.length) return h
  } catch {
    // 不是 JSON
  }
  return ['（沒有表格重點）']
}

/** 選取摘要文字。 */
export function selectionText(s: Selection): string {
  const parts = (
    [
      ['地區', s.regions],
      ['指標', s.indicators],
      ['年度', s.years],
    ] as const
  )
    .filter(([, set]) => set.size)
    .map(([label, set]) => `${label}：${[...set].join('、')}`)
  return parts.length ? parts.join('　') : '（尚未選取）'
}

/**
 * 畫面上要顯示的部分：種類有勾選、且不是被取消勾選的議題；連線只留兩端都顯示的。
 * 只在前端過濾（不重新抓資料、不重新排版）。
 */
export function visibleGraph(nodes: GraphNode[], edges: GraphEdge[], kinds: Set<string>, hiddenTopics: Set<string>) {
  const shown = nodes.filter((n) => kinds.has(n.kind) && !(n.kind === 'TOPIC' && hiddenTopics.has(n.key)))
  const ids = new Set(shown.map((n) => n.id))
  return { nodes: shown, edges: edges.filter((e) => ids.has(e.src) && ids.has(e.dst)) }
}

/** 議題聚焦時列出的子項種類（依顯示順序）。 */
export const FOCUS_KINDS = ['REGION', 'INDICATOR', 'PERIOD', 'CATEGORY'] as const

/**
 * 議題聚焦：議題 → 連到它的文件 → 這些文件連到的地區、指標、年度、表格種類（去重，依種類分組）。
 * ids 是聚焦範圍（議題＋文件＋子項），圖上其他節點變淡；找不到議題回 null。
 */
export function topicFocus(nodes: GraphNode[], edges: GraphEdge[], topic: string) {
  const t = nodes.find((n) => n.kind === 'TOPIC' && (n.key === topic || n.label === topic))
  if (!t) return null
  const byId = new Map(nodes.map((n) => [n.id, n]))
  const other = (e: GraphEdge, id: string) => (e.src === id ? e.dst : e.dst === id ? e.src : null)
  const docs = new Set<string>()
  for (const e of edges) {
    const o = other(e, t.id)
    if (o && byId.get(o)?.kind === 'DOCUMENT') docs.add(o)
  }
  const children: Record<(typeof FOCUS_KINDS)[number], GraphNode[]> = { REGION: [], INDICATOR: [], PERIOD: [], CATEGORY: [] }
  const seen = new Set<string>()
  for (const e of edges) {
    for (const d of docs) {
      const o = other(e, d)
      const n = o ? byId.get(o) : undefined
      if (n && !seen.has(n.id) && (FOCUS_KINDS as readonly string[]).includes(n.kind)) {
        seen.add(n.id)
        children[n.kind as (typeof FOCUS_KINDS)[number]].push(n)
      }
    }
  }
  return { topic: t, docs, children, ids: new Set([t.id, ...docs, ...seen]) }
}

/** 數值接單位。 */
export function factValue(r: { value: string; unit: string | null }): string {
  return r.unit ? `${r.value} ${r.unit}` : r.value
}

// ───────────── 稽核 ─────────────

/** 稽核狀態（順序即篩選選單的順序；全部＝空字串）。 */
export const STATUSES: Record<string, string> = {
  OPEN: '待覆核',
  CONFIRMED: '已確認錯誤',
  AUTO_CLEARED: '自動排除',
  DISMISSED: '人工排除',
}

/** 原因代碼的中文。 */
export const CAUSES: Record<string, string> = {
  ROUNDING: '四捨五入',
  SOURCE_AS_IS: '原表如此',
  NOT_A_SUM: '不是加總',
  PARSE_ERROR: '解析錯誤',
  INCOMPLETE: '細項不全：需跨頁合併或補擷取',
}

/** 一筆稽核發現（detail 是 JSON 字串，用 parseDetail 取出）。 */
export interface Finding {
  id: string
  documentId: string
  tableId: string
  sourceName: string
  title: string | null
  pageNo: number
  kind: string
  /** ROW＝往下加、COL＝往右加 */
  axis: string
  row: number
  col: number
  detail: string
  cause: string | null
  confidence: number | null
  status: string
  note: string | null
  /** LLM 看原表確認：PARSE_ERROR／SOURCE_AS_IS／UNSURE；null＝還沒確認 */
  llmVerdict?: string | null
  llmReason?: string | null
  /** 建議修正 JSON：[{label, value, row, col}] */
  llmSuggest?: string | null
}

/** LLM 看原表的結論文字。 */
export const LLM_VERDICTS: Record<string, string> = { PARSE_ERROR: '解析錯誤', SOURCE_AS_IS: '原表如此', UNSURE: '看不清楚' }

/** 解析建議修正；壞掉或沒有回空陣列。 */
export function parseSuggest(s: string | null | undefined): { label: string; value: string }[] {
  if (!s) return []
  try {
    const v = JSON.parse(s) as { label: string; value: string | number }[]
    return Array.isArray(v) ? v.map((c) => ({ label: c.label, value: String(c.value) })) : []
  } catch {
    return []
  }
}

/** 採用 LLM 的建議修正（寫回表格事實，發現標為已確認）。 */
export const adoptFinding = (id: string) => postJson<{ updated: number }>(`/api/v1/audit/${encodeURIComponent(id)}/adopt`)

/** 發現明細：合計格、細項、加總與差距。 */
export interface FindingDetail {
  totalLabel: string
  parts: { label: string; value: number | string }[]
  total: number | string
  sum: number | string
  diff: number | string
}

/** 稽核列表回應：上次執行（ran_at、tables）、各狀態筆數、發現。 */
export interface AuditView {
  run: { ran_at?: string; tables?: number }
  counts: Record<string, number>
  findings: Finding[]
}

/** 跨表數值差異（參考用）。 */
export interface CrossRow {
  indicator: string
  period: string
  dimensions: string
  std_unit: string | null
  values: string
  documents: number
}

export const audit = (projectId: string, status: string) =>
  getJson<AuditView>(`/api/v1/projects/${encodeURIComponent(projectId)}/audit?status=${encodeURIComponent(status)}`)
export const crossTable = (projectId: string) => getJson<CrossRow[]>(`/api/v1/projects/${encodeURIComponent(projectId)}/audit/cross-table`)
export const runAudit = (projectId: string) =>
  postJson<{ tables: number; findings: number; judged: number }>(`/api/v1/projects/${encodeURIComponent(projectId)}/audit/run`)
export const reviewFinding = (id: string, status: string) => postJson<unknown>(`/api/v1/audit/${encodeURIComponent(id)}/review`, { status })

/** 解析發現明細；壞掉時回 null。 */
export function parseDetail(detail: string): FindingDetail | null {
  try {
    const d = JSON.parse(detail) as FindingDetail
    return Array.isArray(d.parts) ? d : null
  } catch {
    return null
  }
}

/** 原因文字：未判斷、細項不全（不送 Jev，沒有信心）、其他附信心百分比。 */
export function causeLabel(cause: string | null, confidence: number | null): string {
  if (!cause) return '未判斷'
  if (cause === 'INCOMPLETE') return CAUSES.INCOMPLETE
  return `${CAUSES[cause] ?? cause}（${Math.round((confidence ?? 0) * 100)}%）`
}

/** 摘要列：上次稽核時間與表數，以及各狀態筆數。 */
export function auditSummary(run: AuditView['run'], counts: Record<string, number>): string {
  const ran = run.ran_at ? `上次稽核 ${new Date(run.ran_at).toLocaleString()}，${run.tables ?? 0} 張表；` : '尚未稽核；'
  const c = Object.entries(counts)
    .map(([k, v]) => `${STATUSES[k] ?? k} ${v}`)
    .join('、')
  return ran + (c || '沒有發現')
}

// ───────────── 共用 ─────────────

/** POST JSON；非 2xx 時讀出後端錯誤說明丟 ApiError；沒有內容時回 null。 */
async function postJson<T>(path: string, body?: unknown): Promise<T> {
  const res = await fetch(path, {
    method: 'POST',
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!res.ok) {
    let message = `HTTP ${res.status}`
    try {
      const b = (await res.json()) as { detail?: string; message?: string }
      message = b.detail ?? b.message ?? message
    } catch {
      // 不是 JSON
    }
    throw new ApiError(res.status, message)
  }
  const text = await res.text()
  return (text ? JSON.parse(text) : null) as T
}
