/** 查詢 agent 的 API 與型別（對應 api 的 QueryController、mcp 的 QueryModels）。 */
import type { Spec } from '@json-render/core'
import { ApiError, getJson } from '@/lib/api'

/** 反問。 */
export interface Clarification {
  key: string
  question: string
  options: string[]
  allowOther: boolean
}

/** 送進回答的一段資料（編號 n 與回答中的〔n〕一致）。 */
export interface Source {
  n: number
  kind: string
  chunkKind: string | null
  documentId: string | null
  sourceName: string | null
  pageFrom: number
  pageTo: number
  label: string | null
  chunkId: string | null
  blockIds: string[]
  tokens: number
  /** 送進回答的內容（截斷到 6000 字；舊查詢紀錄沒有） */
  text?: string | null
}

/** 引用。 */
export interface Citation {
  n: number
  kind: string
  sourceName: string
  pageFrom: number
  pageTo: number
  label: string | null
}

/** 查詢結果：回答或反問。 */
export interface Outcome {
  kind: 'ANSWER' | 'CLARIFY'
  answer: string | null
  support: number | null
  strategy: string | null
  citations: Citation[]
  clarification: Clarification | null
  contextTokens: number
  sources?: Source[]
  report?: Spec | null
}

/** 執行紀錄。 */
export interface Run {
  id: string
  projectId: string
  question: string
  answersJson: string | null
  status: 'RUNNING' | 'ANSWERED' | 'CLARIFY' | 'FAILED' | string
  questionType: string | null
  strategy: string | null
  error: string | null
  createdAt: string
  finishedAt: string | null
}

/** 一個步驟。 */
export interface Step {
  ordinal: number
  action: string
  label: string
  status: 'RUNNING' | 'DONE' | 'FAILED' | string
  detail: Record<string, unknown>
  startedAt: string
  finishedAt: string | null
}

/** 查詢紀錄的完整內容（SSE 的 run 事件也是這個格式）。 */
export interface RunView {
  run: Run
  outcome: Outcome | null
  steps: Step[]
}

/** 檢索命中的切塊（retrieve 步驟 detail.hits）。 */
export interface Hit {
  chunkId: string
  documentId: string
  sourceName: string
  kind: string
  pageFrom: number
  pageTo: number
  heading: string | null
  snippet: string
  tracks: string[]
  score: number | null
}

/** 送進回答的內容摘要（retrieve、graph 步驟 detail.items）。 */
export interface ContextItem {
  kind: string
  chunkKind: string | null
  documentId: string | null
  sourceName: string | null
  pageFrom: number
  pageTo: number
  label: string | null
  tokens: number
}

/** 檢索流程的一步（retrieve 步驟 detail.trace）。 */
export interface TraceStep {
  step: string
  in: number
  out: number
  tokens: number
  millis: number
  note: string
}

/** 提問；回傳 run id。answers 是對反問的回答（例如 {period: '最新一期'}）。 */
export async function ask(projectId: string, question: string, answers?: Record<string, string>): Promise<string> {
  const res = await fetch(`/api/v1/projects/${encodeURIComponent(projectId)}/query`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ question, answers: answers ?? null, strategy: null }),
  })
  if (!res.ok) {
    let message = `HTTP ${res.status}`
    try {
      message = ((await res.json()) as { detail?: string; message?: string }).detail ?? message
    } catch {
      // 回應不是 JSON
    }
    throw new ApiError(res.status, message)
  }
  return ((await res.json()) as { runId: string }).runId
}

/** 專案最近的查詢。 */
export function recentRuns(projectId: string): Promise<Run[]> {
  return getJson<Run[]>(`/api/v1/projects/${encodeURIComponent(projectId)}/query-runs`)
}

/** 一筆查詢紀錄。 */
export function getRun(runId: string): Promise<RunView> {
  return getJson<RunView>(`/api/v1/query-runs/${encodeURIComponent(runId)}`)
}

/** 圖片清單（依區塊 id 找原圖）。 */
export interface FigureInfo {
  documentId: string
  pageNo: number
  blockId: string
  imageUrl: string
  caption: string | null
}

export function figures(documentId: string, blocks: string[]): Promise<FigureInfo[]> {
  const q = blocks.length ? `?blocks=${blocks.map(encodeURIComponent).join(',')}` : ''
  return getJson<FigureInfo[]>(`/api/v1/documents/${encodeURIComponent(documentId)}/figures${q}`)
}

/** 檢視器網址（開到文件，指定頁）。 */
export function viewerUrl(documentId: string, page?: number): string {
  return `/viewer/index.html?doc=${encodeURIComponent(documentId)}${page ? `#page=${page}` : ''}`
}
